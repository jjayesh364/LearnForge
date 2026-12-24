package com.assessment.platform.repository;

import com.assessment.platform.dto.AiCourseStudioDtos;
import com.assessment.platform.exception.ResourceConflictException;
import com.assessment.platform.exception.ResourceNotFoundException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** Admin-only persistence for immutable repair proposals and revision snapshots. */
@Repository
public class CodingAssessmentRepairJdbcRepository {
    private final JdbcTemplate jdbc;
    private final ObjectMapper mapper;

    public CodingAssessmentRepairJdbcRepository(JdbcTemplate jdbc, ObjectMapper mapper) { this.jdbc = jdbc; this.mapper = mapper; }

    public void assertCurrent(UUID problemId, Instant expectedUpdatedAt) {
        Instant actual = jdbc.query("SELECT updated_at FROM public.coding_problems WHERE id = ? FOR UPDATE",
                rs -> rs.next() ? rs.getTimestamp(1).toInstant() : null, problemId);
        if (actual == null) throw new ResourceNotFoundException("Coding problem not found.");
        if (!actual.equals(expectedUpdatedAt)) throw new ResourceConflictException("Coding assessment changed by another editor; refresh and review the latest version.");
    }

    public long findContentRevision(UUID problemId) {
        Long rev = jdbc.queryForObject("SELECT content_revision FROM public.coding_problems WHERE id = ?", Long.class, problemId);
        return rev == null ? 1L : rev;
    }

    public void insertProposal(UUID id, UUID problemId, Instant baseUpdatedAt, String scope, String source,
            AiCourseStudioDtos.SaveFullCodingProblemRequest assessment, List<String> changed, UUID actor) {
        insertProposal(id, problemId, baseUpdatedAt, null, null, scope, source, assessment, changed, actor);
    }

    public void insertProposal(UUID id, UUID problemId, Instant baseUpdatedAt, Long baseRevisionNumber,
            AiCourseStudioDtos.SaveFullCodingProblemRequest baseSnapshot, String scope, String source,
            AiCourseStudioDtos.SaveFullCodingProblemRequest assessment, List<String> changed, UUID actor) {
        jdbc.update("""
                INSERT INTO public.coding_assessment_repair_proposals
                (id, problem_id, base_updated_at, base_revision_number, base_snapshot, correction_scope, source, status, proposed_snapshot, changed_fields, created_by_user_id, created_at)
                VALUES (?, ?, ?, ?, ?::jsonb, ?, ?, 'PENDING', ?::jsonb, ?::jsonb, ?, NOW())""",
                id, problemId, Timestamp.from(baseUpdatedAt), baseRevisionNumber,
                baseSnapshot == null ? null : json(baseSnapshot),
                scope, source, json(assessment), json(changed), actor);
    }

    public Optional<AiCourseStudioDtos.CodingRepairProposalDto> findProposal(UUID id) {
        List<AiCourseStudioDtos.CodingRepairProposalDto> rows = jdbc.query("""
                SELECT p.id, p.problem_id, p.correction_scope, p.source, p.status, p.base_updated_at,
                       p.base_revision_number, cp.content_revision AS current_revision_number,
                       p.base_snapshot::text, p.proposed_snapshot::text, p.changed_fields::text,
                       p.conflict_report::text, p.created_by_user_id, p.created_at, p.resolved_by_user_id, p.resolved_at
                FROM public.coding_assessment_repair_proposals p
                JOIN public.coding_problems cp ON cp.id = p.problem_id
                WHERE p.id = ?""", (rs, n) -> mapProposalRow(rs), id);
        return rows.stream().findFirst();
    }

    public Optional<AiCourseStudioDtos.CodingRepairProposalDto> findPendingProposalByProblemId(UUID problemId) {
        List<AiCourseStudioDtos.CodingRepairProposalDto> rows = jdbc.query("""
                SELECT p.id, p.problem_id, p.correction_scope, p.source, p.status, p.base_updated_at,
                       p.base_revision_number, cp.content_revision AS current_revision_number,
                       p.base_snapshot::text, p.proposed_snapshot::text, p.changed_fields::text,
                       p.conflict_report::text, p.created_by_user_id, p.created_at, p.resolved_by_user_id, p.resolved_at
                FROM public.coding_assessment_repair_proposals p
                JOIN public.coding_problems cp ON cp.id = p.problem_id
                WHERE p.problem_id = ? AND p.status IN ('PENDING', 'STALE', 'REBASE_AVAILABLE', 'CONFLICT_REVIEW_REQUIRED')
                LIMIT 1""", (rs, n) -> mapProposalRow(rs), problemId);
        return rows.stream().findFirst();
    }

    private AiCourseStudioDtos.CodingRepairProposalDto mapProposalRow(java.sql.ResultSet rs) throws java.sql.SQLException {
        String baseSnapRaw = rs.getString("base_snapshot");
        String conflictRaw = rs.getString("conflict_report");
        Long baseRev = rs.getObject("base_revision_number") == null ? null : rs.getLong("base_revision_number");
        Long currRev = rs.getObject("current_revision_number") == null ? null : rs.getLong("current_revision_number");
        return new AiCourseStudioDtos.CodingRepairProposalDto(
                (UUID) rs.getObject("id"),
                (UUID) rs.getObject("problem_id"),
                rs.getString("correction_scope"),
                rs.getString("source"),
                rs.getString("status"),
                rs.getTimestamp("base_updated_at").toInstant(),
                fromJson(rs.getString("proposed_snapshot"), AiCourseStudioDtos.SaveFullCodingProblemRequest.class),
                fromJson(rs.getString("changed_fields"), new TypeReference<List<String>>() {}),
                (UUID) rs.getObject("created_by_user_id"),
                rs.getTimestamp("created_at").toInstant(),
                (UUID) rs.getObject("resolved_by_user_id"),
                rs.getTimestamp("resolved_at") == null ? null : rs.getTimestamp("resolved_at").toInstant(),
                baseRev,
                currRev,
                baseSnapRaw == null ? null : fromJson(baseSnapRaw, AiCourseStudioDtos.SaveFullCodingProblemRequest.class),
                conflictRaw == null ? null : fromJson(conflictRaw, com.assessment.platform.service.AssessmentThreeWayMerge.ConflictReport.class));
    }

    public void updateProposalState(UUID id, String status, com.assessment.platform.service.AssessmentThreeWayMerge.ConflictReport report) {
        jdbc.update("""
                UPDATE public.coding_assessment_repair_proposals
                SET status = ?, conflict_report = ?::jsonb
                WHERE id = ? AND status IN ('PENDING', 'STALE', 'REBASE_AVAILABLE', 'CONFLICT_REVIEW_REQUIRED')
                """, status, report == null ? null : json(report), id);
    }

    public record RepairAiContext(String courseCode, List<String> chapterObjectives) { }

    public Optional<RepairAiContext> findRepairAiContext(UUID problemId) {
        List<RepairAiContext> rows = jdbc.query("""
                SELECT co.code, ch.learning_objectives::text
                FROM public.coding_problems cp
                JOIN public.chapters ch ON ch.id = cp.chapter_id
                JOIN public.course_versions cv ON cv.id = ch.course_version_id
                JOIN public.courses co ON co.id = cv.course_id
                WHERE cp.id = ?""", (rs, n) -> new RepairAiContext(
                        rs.getString("code"),
                        fromJson(rs.getString("learning_objectives"), new TypeReference<List<String>>() {})),
                problemId);
        return rows.stream().findFirst();
    }

    public boolean approveActiveRevisionIfValid(UUID problemId) {
        int updated = jdbc.update("""
                UPDATE public.coding_assessment_revisions r
                SET approval_status = 'APPROVED'
                FROM public.coding_problems cp
                WHERE cp.id = ?
                  AND cp.active_repair_revision_id = r.id
                  AND r.validation_status = 'VALID'
                  AND r.approval_status <> 'APPROVED'
                """, problemId);
        return updated > 0;
    }

    public boolean hasIdenticalProposalForProblem(UUID problemId, AiCourseStudioDtos.SaveFullCodingProblemRequest proposed) {
        Integer count = jdbc.queryForObject(
                "SELECT COUNT(*) FROM public.coding_assessment_repair_proposals WHERE problem_id = ? AND proposed_snapshot = ?::jsonb",
                Integer.class, problemId, json(proposed));
        return count != null && count > 0;
    }

    public int countAiRepairProposals(UUID problemId) {
        Integer count = jdbc.queryForObject(
                "SELECT COUNT(*) FROM public.coding_assessment_repair_proposals WHERE problem_id = ? AND source IN ('AI', 'REGENERATION')",
                Integer.class, problemId);
        return count == null ? 0 : count;
    }

    public boolean isLatestValidationCurrent(UUID problemId) {
        Boolean valid = jdbc.queryForObject("""
                SELECT CASE
                    WHEN cp.validation_status = 'NOT_REQUIRED' THEN TRUE
                    WHEN cp.validation_status <> 'VALID' THEN FALSE
                    WHEN cp.active_repair_revision_id IS NULL THEN TRUE
                    WHEN cp.last_validation_submission_id IS NULL THEN FALSE
                    ELSE EXISTS (
                        SELECT 1
                        FROM public.coding_assessment_revision_validation_runs vr
                        JOIN public.coding_assessment_revisions r ON r.id = vr.revision_id
                        WHERE vr.problem_id = cp.id
                          AND vr.submission_id = cp.last_validation_submission_id
                          AND vr.revision_id = cp.active_repair_revision_id
                          AND r.validation_status = 'VALID'
                    )
                END
                FROM public.coding_problems cp
                WHERE cp.id = ?
                """, Boolean.class, problemId);
        return Boolean.TRUE.equals(valid);
    }

    public boolean hasPendingProposal(UUID problemId) {
        return Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT EXISTS (SELECT 1 FROM public.coding_assessment_repair_proposals WHERE problem_id = ? AND status IN ('PENDING', 'STALE', 'REBASE_AVAILABLE', 'CONFLICT_REVIEW_REQUIRED'))",
                Boolean.class, problemId));
    }

    public void resolveProposal(UUID id, String status, UUID actor) {
        int updated = jdbc.update(
                "UPDATE public.coding_assessment_repair_proposals SET status = ?, resolved_by_user_id = ?, resolved_at = NOW() WHERE id = ? AND status IN ('PENDING', 'STALE', 'REBASE_AVAILABLE', 'CONFLICT_REVIEW_REQUIRED')",
                status, actor, id);
        if (updated != 1) {
            throw new ResourceConflictException("Repair proposal has already been resolved by another editor.");
        }
    }

    public AiCourseStudioDtos.CodingAssessmentRevisionDto insertRevision(UUID problemId, UUID versionId, String source,
            List<String> changed, String validationStatus, UUID actor, AiCourseStudioDtos.SaveFullCodingProblemRequest assessment) {
        Integer number = jdbc.queryForObject("SELECT COALESCE(MAX(revision_number), 0) + 1 FROM public.coding_assessment_revisions WHERE problem_id = ?", Integer.class, problemId);
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO public.coding_assessment_revisions
                (id, problem_id, course_version_id, revision_number, source, changed_fields, validation_status, approval_status, snapshot, actor_user_id, created_at)
                VALUES (?, ?, ?, ?, ?, ?::jsonb, ?, 'PENDING', ?::jsonb, ?, NOW())""",
                id, problemId, versionId, number, source, json(changed), validationStatus, json(assessment), actor);
        return findRevision(id).orElseThrow();
    }

    public void makeActive(UUID problemId, UUID revisionId) {
        jdbc.update("UPDATE public.coding_problems SET active_repair_revision_id = ? WHERE id = ?", revisionId, problemId);
    }

    /** Binds every worker submission to the revision active when it was queued. */
    public void bindValidationSubmission(UUID problemId, UUID submissionId) {
        jdbc.update("""
                INSERT INTO public.coding_assessment_revision_validation_runs (submission_id, revision_id, problem_id)
                SELECT ?, cp.active_repair_revision_id, cp.id FROM public.coding_problems cp
                WHERE cp.id = ? AND cp.active_repair_revision_id IS NOT NULL
                ON CONFLICT (submission_id) DO NOTHING
                """, submissionId, problemId);
        updateBoundRevision(submissionId, "QUEUED");
    }

    /** A stale submission is deliberately ignored unless it still owns the active revision pointer. */
    public boolean updateBoundRevision(UUID submissionId, String validationStatus) {
        int updated = jdbc.update("""
                UPDATE public.coding_assessment_revisions r
                SET validation_status = ?
                FROM public.coding_assessment_revision_validation_runs vr
                JOIN public.coding_problems cp ON cp.id = vr.problem_id
                WHERE vr.submission_id = ? AND r.id = vr.revision_id AND cp.active_repair_revision_id = r.id
                """, validationStatus, submissionId);
        return updated > 0;
    }

    /**
     * Returns true when a validation submission may update {@code coding_problems.validation_status}.
     * Submissions bound to a superseded revision return false. Legacy problems with no active revision
     * pointer still return true.
     */
    public boolean isSubmissionCurrentForProblem(UUID problemId, UUID submissionId) {
        Boolean current = jdbc.queryForObject("""
                SELECT CASE
                    WHEN cp.active_repair_revision_id IS NULL THEN TRUE
                    ELSE EXISTS (
                        SELECT 1
                        FROM public.coding_assessment_revision_validation_runs vr
                        WHERE vr.problem_id = cp.id
                          AND vr.submission_id = ?
                          AND vr.revision_id = cp.active_repair_revision_id
                    )
                END
                FROM public.coding_problems cp
                WHERE cp.id = ?
                """, Boolean.class, submissionId, problemId);
        return Boolean.TRUE.equals(current);
    }

    public List<AiCourseStudioDtos.CodingAssessmentRevisionDto> listRevisions(UUID problemId) {
        return jdbc.query("SELECT id FROM public.coding_assessment_revisions WHERE problem_id = ? ORDER BY revision_number DESC", (rs, n) -> (UUID) rs.getObject(1), problemId).stream().map(id -> findRevision(id).orElseThrow()).toList();
    }

    public Optional<AiCourseStudioDtos.CodingAssessmentRevisionDto> findRevision(UUID id) {
        List<AiCourseStudioDtos.CodingAssessmentRevisionDto> rows = jdbc.query("""
                SELECT id, problem_id, revision_number, source, changed_fields::text, validation_status, approval_status,
                       actor_user_id, created_at, snapshot::text FROM public.coding_assessment_revisions WHERE id = ?""", (rs, n) ->
                new AiCourseStudioDtos.CodingAssessmentRevisionDto((UUID) rs.getObject("id"), (UUID) rs.getObject("problem_id"), rs.getInt("revision_number"),
                        rs.getString("source"), fromJson(rs.getString("changed_fields"), new TypeReference<List<String>>() {}), rs.getString("validation_status"),
                        rs.getString("approval_status"), (UUID) rs.getObject("actor_user_id"), rs.getTimestamp("created_at").toInstant(),
                        fromJson(rs.getString("snapshot"), AiCourseStudioDtos.SaveFullCodingProblemRequest.class)), id);
        return rows.stream().findFirst();
    }

    private String json(Object value) { try { return mapper.writeValueAsString(value); } catch (Exception e) { throw new IllegalStateException("Unable to serialize repair snapshot", e); } }
    private <T> T fromJson(String raw, Class<T> type) { try { return mapper.readValue(raw, type); } catch (Exception e) { throw new IllegalStateException("Stored repair snapshot is invalid", e); } }
    private <T> T fromJson(String raw, TypeReference<T> type) { try { return mapper.readValue(raw, type); } catch (Exception e) { throw new IllegalStateException("Stored repair metadata is invalid", e); } }
}
