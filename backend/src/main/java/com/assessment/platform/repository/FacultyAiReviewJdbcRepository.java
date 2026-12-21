package com.assessment.platform.repository;

import com.assessment.platform.dto.CourseStudioDtos;
import com.assessment.platform.exception.ResourceConflictException;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/**
 * Pure Faculty-pool SQL repository for Stage 3.4C two-stage AI proposal review.
 * All queries strictly run against {@code assessment_faculty} inside {@code ActorDbContextExecutor}
 * so PostgreSQL V7 RLS policies and column-level privileges remain authoritative.
 */
@Repository
public class FacultyAiReviewJdbcRepository {

    private static final Set<String> UNRESOLVED_STATUSES = Set.of(
            "PENDING", "FACULTY_ACCEPTED", "FACULTY_EDITED", "FACULTY_REJECTED");

    public boolean isPermittedDraftVersion(JdbcTemplate jdbc, UUID versionId) {
        Boolean exists = jdbc.queryForObject("""
                SELECT EXISTS (
                    SELECT 1
                    FROM public.course_versions cv
                    WHERE cv.id = ?
                      AND cv.status = 'DRAFT'
                )
                """,
                Boolean.class,
                versionId);
        return Boolean.TRUE.equals(exists);
    }

    public List<CourseStudioDtos.FacultyAiJobSummaryResponse> listAiJobSummariesByVersion(
            JdbcTemplate jdbc,
            UUID versionId) {
        List<CourseStudioDtos.AiJobResponse> jobs = jdbc.query("""
                SELECT aj.id, aj.target_course_version_id, aj.requested_by_user_id, aj.provider_name,
                       aj.source_type, aj.sanitized_filename, aj.source_title,
                       CAST(NULL AS TEXT) AS source_text,
                       aj.source_file_sha256, aj.status, aj.created_at, aj.updated_at
                FROM public.ai_generation_jobs aj
                JOIN public.course_versions cv ON cv.id = aj.target_course_version_id
                WHERE aj.target_course_version_id = ?
                  AND cv.status = 'DRAFT'
                ORDER BY aj.created_at DESC
                """,
                (rs, i) -> JdbcRowMappers.mapAiJob(rs, List.of()),
                versionId);

        return jobs.stream()
                .map(job -> {
                    List<CourseStudioDtos.AiProposalResponse> proposals = listProposalsByJob(jdbc, job.id());
                    int pendingCount = (int) proposals.stream()
                            .filter(p -> UNRESOLVED_STATUSES.contains(p.reviewStatus()))
                            .count();
                    return new CourseStudioDtos.FacultyAiJobSummaryResponse(
                            job.id(),
                            job.targetCourseVersionId(),
                            job.requestedByUserId(),
                            job.providerName(),
                            job.sourceType(),
                            job.sanitizedFilename(),
                            job.sourceTitle(),
                            job.sourceFileSha256(),
                            job.status(),
                            job.createdAt(),
                            job.updatedAt(),
                            proposals.size(),
                            pendingCount,
                            proposals);
                })
                .toList();
    }

    public Optional<CourseStudioDtos.AiJobResponse> findPermittedDraftAiJob(JdbcTemplate jdbc, UUID jobId) {
        List<CourseStudioDtos.AiJobResponse> rows = jdbc.query("""
                SELECT aj.id, aj.target_course_version_id, aj.requested_by_user_id, aj.provider_name,
                       aj.source_type, aj.sanitized_filename, aj.source_title, aj.source_text,
                       aj.source_file_sha256, aj.status, aj.created_at, aj.updated_at
                FROM public.ai_generation_jobs aj
                JOIN public.course_versions cv ON cv.id = aj.target_course_version_id
                WHERE aj.id = ?
                  AND cv.status = 'DRAFT'
                """,
                (rs, i) -> JdbcRowMappers.mapAiJob(rs, listProposalsByJob(jdbc, jobId)),
                jobId);
        return rows.stream().findFirst();
    }

    public List<CourseStudioDtos.AiProposalResponse> listProposalsByJob(JdbcTemplate jdbc, UUID jobId) {
        return jdbc.query("""
                SELECT ap.id, ap.job_id, ap.proposal_type, ap.proposal_order,
                       ap.proposed_payload::text AS proposed_payload_text,
                       ap.edited_payload::text AS edited_payload_text,
                       ap.source_trace, ap.review_status, ap.applied_entity_id,
                       ap.created_at, ap.updated_at
                FROM public.ai_generation_proposals ap
                WHERE ap.job_id = ?
                ORDER BY ap.proposal_order ASC
                """,
                (rs, i) -> JdbcRowMappers.mapAiProposal(rs),
                jobId);
    }

    public Optional<CourseStudioDtos.AiProposalResponse> findPermittedDraftProposal(
            JdbcTemplate jdbc,
            UUID proposalId) {
        List<CourseStudioDtos.AiProposalResponse> rows = jdbc.query("""
                SELECT ap.id, ap.job_id, ap.proposal_type, ap.proposal_order,
                       ap.proposed_payload::text AS proposed_payload_text,
                       ap.edited_payload::text AS edited_payload_text,
                       ap.source_trace, ap.review_status, ap.applied_entity_id,
                       ap.created_at, ap.updated_at
                FROM public.ai_generation_proposals ap
                JOIN public.ai_generation_jobs aj ON aj.id = ap.job_id
                JOIN public.course_versions cv ON cv.id = aj.target_course_version_id
                WHERE ap.id = ?
                  AND cv.status = 'DRAFT'
                """,
                (rs, i) -> JdbcRowMappers.mapAiProposal(rs),
                proposalId);
        return rows.stream().findFirst();
    }

    public List<CourseStudioDtos.AiProposalReviewHistoryResponse> listProposalReviewHistory(
            JdbcTemplate jdbc,
            UUID proposalId) {
        return jdbc.query("""
                SELECT h.id, h.proposal_id, h.previous_status, h.new_status,
                       h.reviewer_user_id, h.reviewer_role, h.review_notes, h.reviewed_at
                FROM public.ai_proposal_review_history h
                WHERE h.proposal_id = ?
                ORDER BY h.reviewed_at ASC, h.id ASC
                """,
                (rs, i) -> JdbcRowMappers.mapAiProposalReviewHistory(rs),
                proposalId);
    }

    public CourseStudioDtos.AiProposalResponse applyFacultyProposalReviewAtomic(
            JdbcTemplate jdbc,
            UUID proposalId,
            UUID jobId,
            String expectedPreviousStatus,
            Instant expectedUpdatedAt,
            String newStatus,
            String editedPayloadJson,
            UUID reviewerUserId,
            String reviewNotes) {
        int updated = jdbc.update("""
                UPDATE public.ai_generation_proposals
                SET review_status = ?,
                    edited_payload = CASE WHEN CAST(? AS TEXT) IS NULL THEN edited_payload ELSE CAST(? AS JSONB) END,
                    updated_at = clock_timestamp()
                WHERE id = ?
                  AND review_status = ?
                  AND updated_at = ?
                  AND applied_entity_id IS NULL
                """,
                newStatus,
                editedPayloadJson,
                editedPayloadJson,
                proposalId,
                expectedPreviousStatus,
                JdbcRowMappers.toTimestamp(expectedUpdatedAt));
        if (updated == 0) {
            throw new ResourceConflictException("AI proposal was modified concurrently; refresh and retry.");
        }

        jdbc.update("""
                INSERT INTO public.ai_proposal_review_history (
                    id, proposal_id, previous_status, new_status,
                    reviewer_user_id, reviewer_role, review_notes, reviewed_at
                ) VALUES (?, ?, ?, ?, ?, 'FACULTY', ?, NOW())
                """,
                UUID.randomUUID(),
                proposalId,
                expectedPreviousStatus,
                newStatus,
                reviewerUserId,
                reviewNotes);

        // Faculty review is staging-only; keep job PARTIALLY_REVIEWED so Admin must perform final resolution.
        jdbc.update("""
                UPDATE public.ai_generation_jobs
                SET status = 'PARTIALLY_REVIEWED',
                    updated_at = NOW()
                WHERE id = ?
                """,
                jobId);

        return findPermittedDraftProposal(jdbc, proposalId).orElseThrow();
    }
}
