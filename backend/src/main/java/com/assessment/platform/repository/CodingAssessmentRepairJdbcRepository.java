package com.assessment.platform.repository;

import com.assessment.platform.dto.AiCourseStudioDtos;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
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
        if (actual == null) throw new IllegalArgumentException("Coding problem not found.");
        if (!actual.equals(expectedUpdatedAt)) throw new IllegalStateException("Coding assessment changed by another editor; refresh and review the latest version.");
    }

    public void insertProposal(UUID id, UUID problemId, Instant baseUpdatedAt, String scope, String source,
            AiCourseStudioDtos.SaveFullCodingProblemRequest assessment, List<String> changed, UUID actor) {
        jdbc.update("""
                INSERT INTO public.coding_assessment_repair_proposals
                (id, problem_id, base_updated_at, correction_scope, source, status, proposed_snapshot, changed_fields, created_by_user_id, created_at)
                VALUES (?, ?, ?, ?, ?, 'PENDING', ?::jsonb, ?::jsonb, ?, NOW())""",
                id, problemId, baseUpdatedAt, scope, source, json(assessment), json(changed), actor);
    }

    public Optional<AiCourseStudioDtos.CodingRepairProposalDto> findProposal(UUID id) {
        List<AiCourseStudioDtos.CodingRepairProposalDto> rows = jdbc.query("""
                SELECT id, problem_id, correction_scope, source, status, base_updated_at, proposed_snapshot::text,
                       changed_fields::text, created_by_user_id, created_at, resolved_by_user_id, resolved_at
                FROM public.coding_assessment_repair_proposals WHERE id = ?""", (rs, n) ->
                new AiCourseStudioDtos.CodingRepairProposalDto((UUID) rs.getObject("id"), (UUID) rs.getObject("problem_id"),
                        rs.getString("correction_scope"), rs.getString("source"), rs.getString("status"), rs.getTimestamp("base_updated_at").toInstant(),
                        fromJson(rs.getString("proposed_snapshot"), AiCourseStudioDtos.SaveFullCodingProblemRequest.class),
                        fromJson(rs.getString("changed_fields"), new TypeReference<List<String>>() {}), (UUID) rs.getObject("created_by_user_id"),
                        rs.getTimestamp("created_at").toInstant(), (UUID) rs.getObject("resolved_by_user_id"),
                        rs.getTimestamp("resolved_at") == null ? null : rs.getTimestamp("resolved_at").toInstant()), id);
        return rows.stream().findFirst();
    }

    public boolean hasPendingProposal(UUID problemId) {
        return Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS (SELECT 1 FROM public.coding_assessment_repair_proposals WHERE problem_id = ? AND status = 'PENDING')", Boolean.class, problemId));
    }

    public void resolveProposal(UUID id, String status, UUID actor) {
        jdbc.update("UPDATE public.coding_assessment_repair_proposals SET status = ?, resolved_by_user_id = ?, resolved_at = NOW() WHERE id = ? AND status = 'PENDING'", status, actor, id);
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
    public void updateBoundRevision(UUID submissionId, String validationStatus) {
        jdbc.update("""
                UPDATE public.coding_assessment_revisions r
                SET validation_status = ?
                FROM public.coding_assessment_revision_validation_runs vr
                JOIN public.coding_problems cp ON cp.id = vr.problem_id
                WHERE vr.submission_id = ? AND r.id = vr.revision_id AND cp.active_repair_revision_id = r.id
                """, validationStatus, submissionId);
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
