package com.assessment.platform.service;

import com.assessment.platform.ai.AiProposalValidator;
import com.assessment.platform.audit.AuditAction;
import com.assessment.platform.audit.AuditService;
import com.assessment.platform.dto.CourseStudioDtos;
import com.assessment.platform.exception.InvalidOperationException;
import com.assessment.platform.exception.ResourceConflictException;
import com.assessment.platform.repository.FacultyAiReviewJdbcRepository;
import com.assessment.platform.security.ActorDbContextExecutor;
import com.assessment.platform.security.PlatformUserDetails;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpSession;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;

/**
 * Orchestrates Stage 3.4C two-stage Faculty AI proposal review strictly inside
 * {@link ActorDbContextExecutor} ({@code assessment_faculty} pool + HMAC identity + RLS).
 * Faculty actions are staging-only and never apply curriculum entities or approve/publish versions.
 */
@Service
public class FacultyAiReviewService {

    private static final Set<String> FACULTY_DECISIONS = Set.of(
            "FACULTY_ACCEPTED", "FACULTY_EDITED", "FACULTY_REJECTED");
    private static final Set<String> ADMIN_FINAL_STATUSES = Set.of(
            "ACCEPTED", "EDITED_ACCEPTED", "REJECTED");

    private final ObjectProvider<ActorDbContextExecutor> actorDbContextExecutorProvider;
    private final FacultyAiReviewJdbcRepository repository;
    private final AuditService auditService;
    private final ObjectMapper objectMapper;

    public FacultyAiReviewService(
            ObjectProvider<ActorDbContextExecutor> actorDbContextExecutorProvider,
            FacultyAiReviewJdbcRepository repository,
            AuditService auditService,
            ObjectMapper objectMapper) {
        this.actorDbContextExecutorProvider = actorDbContextExecutorProvider;
        this.repository = repository;
        this.auditService = auditService;
        this.objectMapper = objectMapper;
    }

    private ActorDbContextExecutor requireExecutor() {
        ActorDbContextExecutor executor = actorDbContextExecutorProvider.getIfAvailable();
        if (executor == null) {
            throw new IllegalStateException("Faculty database pool is not enabled in current profile.");
        }
        return executor;
    }

    public List<CourseStudioDtos.FacultyAiJobSummaryResponse> listAiJobsByVersion(
            PlatformUserDetails principal,
            HttpSession session,
            UUID versionId) {
        return requireExecutor().inFacultyReadTx(principal, session, jdbc -> {
            if (!repository.isPermittedDraftVersion(jdbc, versionId)) {
                throw new AccessDeniedException("You do not have permission to perform this action.");
            }
            return repository.listAiJobSummariesByVersion(jdbc, versionId);
        });
    }

    public CourseStudioDtos.AiJobResponse getAiJob(
            PlatformUserDetails principal,
            HttpSession session,
            UUID jobId) {
        return requireExecutor().inFacultyReadTx(principal, session, jdbc ->
                repository.findPermittedDraftAiJob(jdbc, jobId)
                        .orElseThrow(() -> new AccessDeniedException(
                                "You do not have permission to perform this action.")));
    }

    public List<CourseStudioDtos.AiProposalReviewHistoryResponse> listProposalHistory(
            PlatformUserDetails principal,
            HttpSession session,
            UUID proposalId) {
        return requireExecutor().inFacultyReadTx(principal, session, jdbc -> {
            repository.findPermittedDraftProposal(jdbc, proposalId)
                    .orElseThrow(() -> new AccessDeniedException(
                            "You do not have permission to perform this action."));
            return repository.listProposalReviewHistory(jdbc, proposalId);
        });
    }

    public CourseStudioDtos.AiProposalResponse reviewProposal(
            PlatformUserDetails principal,
            HttpSession session,
            UUID proposalId,
            CourseStudioDtos.FacultyAiReviewRequest request,
            String ipAddress) {
        String decision = request.decision();
        if (decision == null || !FACULTY_DECISIONS.contains(decision)) {
            throw new InvalidOperationException(
                    "Faculty review decision must be FACULTY_ACCEPTED, FACULTY_EDITED, or FACULTY_REJECTED.");
        }
        if ("FACULTY_EDITED".equals(decision)
                && (request.editedPayloadJson() == null || request.editedPayloadJson().isBlank())) {
            throw new InvalidOperationException("FACULTY_EDITED requires editedPayloadJson.");
        }

        record ReviewOutcome(CourseStudioDtos.AiProposalResponse updated, String previousStatus) {
        }

        ReviewOutcome outcome = requireExecutor().inFacultyWriteTx(principal, session, jdbc -> {
            CourseStudioDtos.AiProposalResponse existing = repository.findPermittedDraftProposal(jdbc, proposalId)
                    .orElseThrow(() -> new AccessDeniedException(
                            "You do not have permission to perform this action."));

            if (ADMIN_FINAL_STATUSES.contains(existing.reviewStatus()) || existing.appliedEntityId() != null) {
                throw new ResourceConflictException(
                        "AI proposal has already been resolved by an Admin.");
            }
            if (!request.expectedUpdatedAt().equals(existing.updatedAt())) {
                throw new ResourceConflictException(
                        "AI proposal was modified concurrently; refresh and retry.");
            }

            String editedJson = null;
            if ("FACULTY_EDITED".equals(decision)) {
                String trimmed = request.editedPayloadJson().trim();
                AiProposalValidator.validateForProposalReview(existing.proposalType(), trimmed, objectMapper);
                editedJson = trimmed;
            }

            String cleanNotes = request.reviewNotes() != null && !request.reviewNotes().isBlank()
                    ? request.reviewNotes().trim()
                    : null;

            CourseStudioDtos.AiProposalResponse updated = repository.applyFacultyProposalReviewAtomic(
                    jdbc,
                    proposalId,
                    existing.jobId(),
                    existing.reviewStatus(),
                    request.expectedUpdatedAt(),
                    decision,
                    editedJson,
                    principal.getUserId(),
                    cleanNotes);
            return new ReviewOutcome(updated, existing.reviewStatus());
        });

        Map<String, Object> auditDetails = new LinkedHashMap<>();
        auditDetails.put("actorRole", "FACULTY");
        auditDetails.put("jobId", outcome.updated().jobId().toString());
        auditDetails.put("previousStatus", outcome.previousStatus());
        auditDetails.put("newStatus", decision);
        if (request.reviewNotes() != null && !request.reviewNotes().isBlank()) {
            auditDetails.put("hasReviewNotes", true);
        }
        auditService.recordEvent(
                principal.getUserId(),
                AuditAction.AI_PROPOSAL_FACULTY_REVIEWED,
                "AI_GENERATION_PROPOSAL",
                proposalId.toString(),
                auditDetails,
                ipAddress);

        return outcome.updated();
    }

    public CourseStudioDtos.RequestAiRegenerationResponse requestRegeneration(
            PlatformUserDetails principal,
            HttpSession session,
            UUID jobId,
            CourseStudioDtos.RequestAiRegenerationRequest request,
            String ipAddress) {
        CourseStudioDtos.AiJobResponse job = requireExecutor().inFacultyReadTx(principal, session, jdbc -> {
            CourseStudioDtos.AiJobResponse permitted = repository.findPermittedDraftAiJob(jdbc, jobId)
                    .orElseThrow(() -> new AccessDeniedException(
                            "You do not have permission to perform this action."));
            if (request.targetProposalId() != null
                    && permitted.proposals().stream().noneMatch(p -> p.id().equals(request.targetProposalId()))) {
                throw new InvalidOperationException(
                        "Target proposal does not belong to this AI generation job.");
            }
            return permitted;
        });

        String cleanReason = request.reason().trim();
        Map<String, Object> auditDetails = new LinkedHashMap<>();
        auditDetails.put("requestedByRole", "FACULTY");
        auditDetails.put("courseVersionId", job.targetCourseVersionId().toString());
        auditDetails.put("jobId", jobId.toString());
        auditDetails.put("reason", cleanReason);
        if (request.targetProposalId() != null) {
            auditDetails.put("targetProposalId", request.targetProposalId().toString());
        }

        auditService.recordEvent(
                principal.getUserId(),
                AuditAction.AI_REGENERATION_REQUESTED,
                "AI_GENERATION_JOB",
                jobId.toString(),
                auditDetails,
                ipAddress);

        return new CourseStudioDtos.RequestAiRegenerationResponse(
                jobId,
                job.targetCourseVersionId(),
                request.targetProposalId(),
                principal.getUserId(),
                "FACULTY",
                cleanReason,
                Instant.now());
    }
}
