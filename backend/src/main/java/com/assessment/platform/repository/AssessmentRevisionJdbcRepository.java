package com.assessment.platform.repository;

import com.assessment.platform.dto.AiCourseStudioDtos;
import com.assessment.platform.exception.ResourceConflictException;
import com.assessment.platform.exception.ResourceNotFoundException;
import com.assessment.platform.service.AssessmentThreeWayMerge;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/**
 * Admin-only persistence for platform-wide assessment revisions and repair proposals
 * covering QUIZ (SINGLE_CHOICE / MULTIPLE_CHOICE) and general assessments.
 */
@Repository
public class AssessmentRevisionJdbcRepository {

    private final JdbcTemplate jdbc;
    private final ObjectMapper mapper;

    public AssessmentRevisionJdbcRepository(JdbcTemplate jdbc, ObjectMapper mapper) {
        this.jdbc = jdbc;
        this.mapper = mapper;
    }

    public record AssessmentStateRow(
            UUID id,
            UUID courseVersionId,
            String versionStatus,
            String assessmentType,
            long contentRevision,
            Instant updatedAt,
            AssessmentThreeWayMerge.AssessmentSnapshot snapshot) {
    }

    public Optional<AssessmentStateRow> findAssessmentState(UUID assessmentId) {
        List<AssessmentStateRow> rows = jdbc.query("""
                SELECT a.id, a.course_version_id, cv.status AS version_status, a.assessment_type,
                       a.content_revision, a.updated_at, a.title, a.instructions_markdown,
                       a.passing_score_percent, a.review_status
                FROM public.assessments a
                JOIN public.course_versions cv ON cv.id = a.course_version_id
                WHERE a.id = ?
                """, (rs, n) -> {
            UUID id = (UUID) rs.getObject("id");
            List<AssessmentThreeWayMerge.AssessmentQuestionSnapshot> questions = loadQuestions(id);
            AssessmentThreeWayMerge.AssessmentSnapshot snap = new AssessmentThreeWayMerge.AssessmentSnapshot(
                    rs.getString("title"),
                    rs.getString("instructions_markdown"),
                    rs.getInt("passing_score_percent"),
                    rs.getString("review_status"),
                    questions);
            return new AssessmentStateRow(
                    id,
                    (UUID) rs.getObject("course_version_id"),
                    rs.getString("version_status"),
                    rs.getString("assessment_type"),
                    rs.getLong("content_revision"),
                    rs.getTimestamp("updated_at").toInstant(),
                    snap);
        }, assessmentId);
        return rows.stream().findFirst();
    }

    public void assertCurrent(UUID assessmentId, Instant expectedUpdatedAt, long expectedRevision) {
        List<Instant> rows = jdbc.query(
                "SELECT updated_at, content_revision FROM public.assessments WHERE id = ? FOR UPDATE",
                (rs, n) -> {
                    long actualRev = rs.getLong("content_revision");
                    Instant actualUpdated = rs.getTimestamp("updated_at").toInstant();
                    if (!actualUpdated.equals(expectedUpdatedAt) || actualRev != expectedRevision) {
                        throw new ResourceConflictException("Assessment was modified by another editor; refresh and review the latest revision.");
                    }
                    return actualUpdated;
                }, assessmentId);
        if (rows.isEmpty()) {
            throw new ResourceNotFoundException("Assessment not found.");
        }
    }

    public boolean hasActiveProposal(UUID assessmentId) {
        return Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT EXISTS (SELECT 1 FROM public.assessment_repair_proposals WHERE assessment_id = ? AND status IN ('PENDING', 'STALE', 'REBASE_AVAILABLE', 'CONFLICT_REVIEW_REQUIRED'))",
                Boolean.class, assessmentId));
    }

    public void insertProposal(
            UUID id,
            UUID assessmentId,
            long baseRevisionNumber,
            Instant baseUpdatedAt,
            String source,
            AssessmentThreeWayMerge.AssessmentSnapshot baseSnapshot,
            AssessmentThreeWayMerge.AssessmentSnapshot proposedSnapshot,
            List<String> changedFields,
            UUID actor) {
        jdbc.update("""
                INSERT INTO public.assessment_repair_proposals (
                    id, assessment_id, base_revision_number, base_updated_at, source, status,
                    base_snapshot, proposed_snapshot, changed_fields, created_by_user_id, created_at
                ) VALUES (?, ?, ?, ?, ?, 'PENDING', ?::jsonb, ?::jsonb, ?::jsonb, ?, NOW())
                """,
                id, assessmentId, baseRevisionNumber, Timestamp.from(baseUpdatedAt), source,
                json(baseSnapshot), json(proposedSnapshot), json(changedFields), actor);
    }

    public Optional<AiCourseStudioDtos.AssessmentRepairProposalDto> findProposal(UUID proposalId) {
        List<AiCourseStudioDtos.AssessmentRepairProposalDto> rows = jdbc.query("""
                SELECT p.id, p.assessment_id, p.source, p.status, p.base_revision_number,
                       a.content_revision AS current_revision_number,
                       p.base_updated_at, a.updated_at AS current_updated_at,
                       p.base_snapshot::text, p.proposed_snapshot::text, p.changed_fields::text,
                       p.conflict_report::text, p.created_by_user_id, p.created_at,
                       p.resolved_by_user_id, p.resolved_at
                FROM public.assessment_repair_proposals p
                JOIN public.assessments a ON a.id = p.assessment_id
                WHERE p.id = ?
                """, (rs, n) -> mapProposal(rs), proposalId);
        return rows.stream().findFirst();
    }

    public Optional<AiCourseStudioDtos.AssessmentRepairProposalDto> findActiveProposalByAssessment(UUID assessmentId) {
        List<AiCourseStudioDtos.AssessmentRepairProposalDto> rows = jdbc.query("""
                SELECT p.id, p.assessment_id, p.source, p.status, p.base_revision_number,
                       a.content_revision AS current_revision_number,
                       p.base_updated_at, a.updated_at AS current_updated_at,
                       p.base_snapshot::text, p.proposed_snapshot::text, p.changed_fields::text,
                       p.conflict_report::text, p.created_by_user_id, p.created_at,
                       p.resolved_by_user_id, p.resolved_at
                FROM public.assessment_repair_proposals p
                JOIN public.assessments a ON a.id = p.assessment_id
                WHERE p.assessment_id = ?
                  AND p.status IN ('PENDING', 'STALE', 'REBASE_AVAILABLE', 'CONFLICT_REVIEW_REQUIRED')
                LIMIT 1
                """, (rs, n) -> mapProposal(rs), assessmentId);
        return rows.stream().findFirst();
    }

    public void updateProposalState(UUID proposalId, String status, AssessmentThreeWayMerge.ConflictReport report) {
        jdbc.update("""
                UPDATE public.assessment_repair_proposals
                SET status = ?, conflict_report = ?::jsonb
                WHERE id = ? AND status IN ('PENDING', 'STALE', 'REBASE_AVAILABLE', 'CONFLICT_REVIEW_REQUIRED')
                """, status, report == null ? null : json(report), proposalId);
    }

    public void resolveProposal(UUID proposalId, String status, UUID actor) {
        int updated = jdbc.update("""
                UPDATE public.assessment_repair_proposals
                SET status = ?, resolved_by_user_id = ?, resolved_at = NOW()
                WHERE id = ? AND status IN ('PENDING', 'STALE', 'REBASE_AVAILABLE', 'CONFLICT_REVIEW_REQUIRED')
                """, status, actor, proposalId);
        if (updated != 1) {
            throw new ResourceConflictException("Assessment repair proposal has already been resolved by another editor.");
        }
    }

    public long applySnapshotAndAdvanceRevision(
            UUID assessmentId,
            UUID courseVersionId,
            String assessmentType,
            String source,
            List<String> changedFields,
            AssessmentThreeWayMerge.AssessmentSnapshot snap,
            UUID actor) {
        jdbc.update("""
                UPDATE public.assessments
                SET title = ?, instructions_markdown = ?, passing_score_percent = ?,
                    review_status = ?, content_revision = content_revision + 1, updated_at = NOW()
                WHERE id = ?
                """,
                snap.title(), snap.instructionsMarkdown(), snap.passingScorePercent(),
                snap.reviewStatus() != null ? snap.reviewStatus() : "PENDING_REVIEW", assessmentId);

        if (snap.questions() != null && "QUIZ".equals(assessmentType)) {
            jdbc.update("DELETE FROM public.question_options WHERE question_id IN (SELECT id FROM public.assessment_questions WHERE assessment_id = ?)", assessmentId);
            jdbc.update("DELETE FROM public.assessment_questions WHERE assessment_id = ?", assessmentId);
            for (int i = 0; i < snap.questions().size(); i++) {
                var q = snap.questions().get(i);
                UUID qId = UUID.randomUUID();
                String qType = q.questionType() != null ? q.questionType() : "SINGLE_CHOICE";
                jdbc.update("""
                        INSERT INTO public.assessment_questions (
                            id, assessment_id, question_order, question_type, prompt_markdown,
                            points, explanation_markdown, is_active, created_at, updated_at
                        ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, NOW(), NOW())
                        """,
                        qId, assessmentId, i + 1, qType, q.promptMarkdown(),
                        BigDecimal.valueOf(q.points()), q.explanationMarkdown(), q.isActive());
                if (q.options() != null) {
                    for (int j = 0; j < q.options().size(); j++) {
                        var opt = q.options().get(j);
                        jdbc.update("""
                                INSERT INTO public.question_options (
                                    id, question_id, option_order, option_text, is_correct, is_active, created_at
                                ) VALUES (?, ?, ?, ?, ?, TRUE, NOW())
                                """,
                                UUID.randomUUID(), qId, j + 1, opt.optionText(), opt.isCorrect());
                    }
                }
            }
        }

        Long revNumber = jdbc.queryForObject("SELECT content_revision FROM public.assessments WHERE id = ?", Long.class, assessmentId);
        long rev = revNumber == null ? 1L : revNumber;
        jdbc.update("""
                INSERT INTO public.assessment_revisions (
                    id, assessment_id, course_version_id, assessment_type, revision_number,
                    source, changed_fields, snapshot, actor_user_id, created_at
                ) VALUES (?, ?, ?, ?, ?, ?, ?::jsonb, ?::jsonb, ?, NOW())
                """,
                UUID.randomUUID(), assessmentId, courseVersionId, assessmentType, rev,
                source, json(changedFields), json(snap), actor);
        return rev;
    }

    public List<AiCourseStudioDtos.AssessmentRevisionDto> listRevisions(UUID assessmentId) {
        return jdbc.query("""
                SELECT id, assessment_id, assessment_type, revision_number, source,
                       changed_fields::text, actor_user_id, created_at, snapshot::text
                FROM public.assessment_revisions
                WHERE assessment_id = ?
                ORDER BY revision_number DESC
                """, (rs, n) -> new AiCourseStudioDtos.AssessmentRevisionDto(
                (UUID) rs.getObject("id"),
                (UUID) rs.getObject("assessment_id"),
                rs.getString("assessment_type"),
                rs.getLong("revision_number"),
                rs.getString("source"),
                fromJson(rs.getString("changed_fields"), new TypeReference<List<String>>() {}),
                (UUID) rs.getObject("actor_user_id"),
                rs.getTimestamp("created_at").toInstant(),
                fromJson(rs.getString("snapshot"), AssessmentThreeWayMerge.AssessmentSnapshot.class)), assessmentId);
    }

    private List<AssessmentThreeWayMerge.AssessmentQuestionSnapshot> loadQuestions(UUID assessmentId) {
        return jdbc.query("""
                SELECT id, question_type, prompt_markdown, explanation_markdown, points, is_active
                FROM public.assessment_questions
                WHERE assessment_id = ?
                ORDER BY question_order ASC
                """, (rs, n) -> {
            UUID qId = (UUID) rs.getObject("id");
            List<AiCourseStudioDtos.FullMcqQuestionOptionSafe> opts = jdbc.query("""
                    SELECT option_text, is_correct
                    FROM public.question_options
                    WHERE question_id = ?
                    ORDER BY option_order ASC
                    """, (ors, m) -> new AiCourseStudioDtos.FullMcqQuestionOptionSafe(
                    ors.getString("option_text"),
                    ors.getBoolean("is_correct")), qId);
            return new AssessmentThreeWayMerge.AssessmentQuestionSnapshot(
                    rs.getString("question_type"),
                    rs.getString("prompt_markdown"),
                    rs.getString("explanation_markdown"),
                    "MEDIUM",
                    rs.getBigDecimal("points").intValue(),
                    rs.getBoolean("is_active"),
                    opts);
        }, assessmentId);
    }

    private AiCourseStudioDtos.AssessmentRepairProposalDto mapProposal(ResultSet rs) throws SQLException {
        String conflictRaw = rs.getString("conflict_report");
        return new AiCourseStudioDtos.AssessmentRepairProposalDto(
                (UUID) rs.getObject("id"),
                (UUID) rs.getObject("assessment_id"),
                rs.getString("source"),
                rs.getString("status"),
                rs.getLong("base_revision_number"),
                rs.getLong("current_revision_number"),
                rs.getTimestamp("base_updated_at").toInstant(),
                rs.getTimestamp("current_updated_at").toInstant(),
                fromJson(rs.getString("base_snapshot"), AssessmentThreeWayMerge.AssessmentSnapshot.class),
                fromJson(rs.getString("proposed_snapshot"), AssessmentThreeWayMerge.AssessmentSnapshot.class),
                fromJson(rs.getString("changed_fields"), new TypeReference<List<String>>() {}),
                conflictRaw == null ? null : fromJson(conflictRaw, AssessmentThreeWayMerge.ConflictReport.class),
                (UUID) rs.getObject("created_by_user_id"),
                rs.getTimestamp("created_at").toInstant(),
                (UUID) rs.getObject("resolved_by_user_id"),
                rs.getTimestamp("resolved_at") == null ? null : rs.getTimestamp("resolved_at").toInstant());
    }

    private String json(Object value) {
        try {
            return mapper.writeValueAsString(value);
        } catch (Exception e) {
            throw new IllegalStateException("Unable to serialize assessment repair snapshot", e);
        }
    }

    private <T> T fromJson(String raw, Class<T> type) {
        try {
            return mapper.readValue(raw, type);
        } catch (Exception e) {
            throw new IllegalStateException("Stored assessment repair snapshot is invalid", e);
        }
    }

    private <T> T fromJson(String raw, TypeReference<T> type) {
        try {
            return mapper.readValue(raw, type);
        } catch (Exception e) {
            throw new IllegalStateException("Stored assessment repair metadata is invalid", e);
        }
    }
}
