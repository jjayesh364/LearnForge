package com.assessment.platform.service;

import com.assessment.platform.audit.AuditAction;
import com.assessment.platform.audit.AuditService;
import com.assessment.platform.dto.AiCourseStudioDtos;
import com.assessment.platform.exception.InvalidOperationException;
import com.assessment.platform.exception.ResourceConflictException;
import com.assessment.platform.exception.ResourceNotFoundException;
import com.assessment.platform.repository.AssessmentRevisionJdbcRepository;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Platform-wide revision-aware proposal & 3-way conflict resolution service
 * for QUIZ (SINGLE_CHOICE / MULTIPLE_CHOICE) and all assessments in public.assessments.
 */
@Service
public class AssessmentRevisionService {

    private final AssessmentRevisionJdbcRepository repo;
    private final AuditService audit;

    public AssessmentRevisionService(AssessmentRevisionJdbcRepository repo, AuditService audit) {
        this.repo = repo;
        this.audit = audit;
    }

    public Optional<AiCourseStudioDtos.AssessmentRepairProposalDto> activeProposal(UUID assessmentId) {
        var state = repo.findAssessmentState(assessmentId)
                .orElseThrow(() -> new ResourceNotFoundException("Assessment not found."));
        Optional<AiCourseStudioDtos.AssessmentRepairProposalDto> found = repo.findActiveProposalByAssessment(assessmentId);
        if (found.isEmpty()) {
            return found;
        }
        var p = found.get();
        boolean stale = p.baseRevisionNumber() != state.contentRevision()
                || !Objects.equals(p.baseUpdatedAt(), state.updatedAt());
        if (stale && "PENDING".equals(p.status())) {
            var merge = AssessmentThreeWayMerge.mergeAssessment(
                    p.baseAssessment(), p.proposedAssessment(), state.snapshot(),
                    Map.of(), p.baseRevisionNumber(), state.contentRevision(),
                    p.baseUpdatedAt(), state.updatedAt());
            return Optional.of(new AiCourseStudioDtos.AssessmentRepairProposalDto(
                    p.id(), p.assessmentId(), p.source(), merge.status(),
                    p.baseRevisionNumber(), state.contentRevision(),
                    p.baseUpdatedAt(), state.updatedAt(),
                    p.baseAssessment(), p.proposedAssessment(), p.changedFields(),
                    merge.report(), p.createdByUserId(), p.createdAt(),
                    p.resolvedByUserId(), p.resolvedAt()));
        }
        return found;
    }

    public List<AiCourseStudioDtos.AssessmentRevisionDto> revisions(UUID assessmentId) {
        repo.findAssessmentState(assessmentId)
                .orElseThrow(() -> new ResourceNotFoundException("Assessment not found."));
        return repo.listRevisions(assessmentId);
    }

    @Transactional
    public AiCourseStudioDtos.AssessmentRepairProposalDto createManualProposal(
            UUID assessmentId,
            AiCourseStudioDtos.CreateManualAssessmentRepairProposalRequest request,
            UUID actor,
            String ip) {
        var state = repo.findAssessmentState(assessmentId)
                .orElseThrow(() -> new ResourceNotFoundException("Assessment not found."));
        if (!"DRAFT".equals(state.versionStatus())) {
            throw new InvalidOperationException("Only DRAFT course versions allow assessment repair proposals.");
        }
        if (repo.hasActiveProposal(assessmentId)) {
            throw new ResourceConflictException("An assessment repair proposal is already awaiting review.");
        }
        UUID id = UUID.randomUUID();
        List<String> changed = changedFields(state.snapshot(), request.assessment());
        repo.insertProposal(id, assessmentId, state.contentRevision(), state.updatedAt(),
                "MANUAL", state.snapshot(), request.assessment(), changed, actor);
        audit.recordEvent(actor, AuditAction.ASSESSMENT_UPDATED, "ASSESSMENT_REPAIR_PROPOSAL", id.toString(),
                Map.of("assessmentId", assessmentId.toString(), "operation", "PROPOSAL_CREATED"), ip);
        return repo.findProposal(id).orElseThrow();
    }

    @Transactional
    public AiCourseStudioDtos.AssessmentRepairProposalDto refresh(UUID proposalId, UUID actor, String ip) {
        var proposal = repo.findProposal(proposalId)
                .orElseThrow(() -> new ResourceNotFoundException("Assessment repair proposal not found."));
        if (!isUnresolved(proposal.status())) {
            throw new ResourceConflictException("Only active assessment proposals may be refreshed.");
        }
        var state = repo.findAssessmentState(proposal.assessmentId())
                .orElseThrow(() -> new ResourceNotFoundException("Assessment not found."));
        boolean stale = proposal.baseRevisionNumber() != state.contentRevision()
                || !Objects.equals(proposal.baseUpdatedAt(), state.updatedAt());
        if (!stale) {
            return proposal;
        }
        var merge = AssessmentThreeWayMerge.mergeAssessment(
                proposal.baseAssessment(), proposal.proposedAssessment(), state.snapshot(),
                Map.of(), proposal.baseRevisionNumber(), state.contentRevision(),
                proposal.baseUpdatedAt(), state.updatedAt());
        repo.updateProposalState(proposalId, merge.status(), merge.report());
        return repo.findProposal(proposalId).orElseThrow();
    }

    @Transactional
    public AiCourseStudioDtos.AssessmentRepairProposalDto rebase(
            UUID proposalId,
            Instant expectedUpdatedAt,
            Map<String, String> conflictResolutions,
            UUID actor,
            String ip) {
        var proposal = repo.findProposal(proposalId)
                .orElseThrow(() -> new ResourceNotFoundException("Assessment repair proposal not found."));
        if (!isUnresolved(proposal.status())) {
            throw new ResourceConflictException("Only active assessment proposals may be rebased.");
        }
        var state = repo.findAssessmentState(proposal.assessmentId())
                .orElseThrow(() -> new ResourceNotFoundException("Assessment not found."));
        if (!"DRAFT".equals(state.versionStatus())) {
            throw new InvalidOperationException("Only DRAFT course versions allow assessment repair proposals.");
        }
        repo.assertCurrent(proposal.assessmentId(), expectedUpdatedAt, state.contentRevision());
        if (proposal.baseRevisionNumber() == state.contentRevision()
                && Objects.equals(proposal.baseUpdatedAt(), expectedUpdatedAt)) {
            return proposal;
        }
        var merge = AssessmentThreeWayMerge.mergeAssessment(
                proposal.baseAssessment(), proposal.proposedAssessment(), state.snapshot(),
                conflictResolutions, proposal.baseRevisionNumber(), state.contentRevision(),
                proposal.baseUpdatedAt(), expectedUpdatedAt);
        if (merge.report().hasConflicts()) {
            repo.updateProposalState(proposalId, "CONFLICT_REVIEW_REQUIRED", merge.report());
            throw new ResourceConflictException("Conflicting assessment changes require Admin review before rebasing.");
        }
        repo.resolveProposal(proposalId, "SUPERSEDED", actor);
        UUID freshId = UUID.randomUUID();
        List<String> changed = changedFields(state.snapshot(), merge.mergedAssessment());
        repo.insertProposal(freshId, proposal.assessmentId(), state.contentRevision(), expectedUpdatedAt,
                proposal.source(), state.snapshot(), merge.mergedAssessment(), changed, actor);
        audit.recordEvent(actor, AuditAction.ASSESSMENT_UPDATED, "ASSESSMENT_REPAIR_PROPOSAL", freshId.toString(),
                Map.of("assessmentId", proposal.assessmentId().toString(), "supersededProposalId", proposalId.toString()), ip);
        return repo.findProposal(freshId).orElseThrow();
    }

    @Transactional
    public long accept(UUID proposalId, Instant expectedUpdatedAt, UUID actor, String ip) {
        var proposal = repo.findProposal(proposalId)
                .orElseThrow(() -> new ResourceNotFoundException("Assessment repair proposal not found."));
        if (!"PENDING".equals(proposal.status())) {
            throw new ResourceConflictException("Only pending assessment repair proposals may be accepted.");
        }
        var state = repo.findAssessmentState(proposal.assessmentId())
                .orElseThrow(() -> new ResourceNotFoundException("Assessment not found."));
        if (!Objects.equals(proposal.baseUpdatedAt(), expectedUpdatedAt)
                || proposal.baseRevisionNumber() != state.contentRevision()) {
            throw new ResourceConflictException("The proposal was created from a different assessment revision.");
        }
        repo.assertCurrent(proposal.assessmentId(), expectedUpdatedAt, proposal.baseRevisionNumber());
        long rev = repo.applySnapshotAndAdvanceRevision(
                proposal.assessmentId(), state.courseVersionId(), state.assessmentType(),
                proposal.source(), proposal.changedFields(), proposal.proposedAssessment(), actor);
        repo.resolveProposal(proposalId, "ACCEPTED", actor);
        audit.recordEvent(actor, AuditAction.ASSESSMENT_UPDATED, "ASSESSMENT_REPAIR_PROPOSAL", proposalId.toString(),
                Map.of("assessmentId", proposal.assessmentId().toString(), "revisionNumber", rev), ip);
        return rev;
    }

    @Transactional
    public void reject(UUID proposalId, UUID actor, String ip) {
        var proposal = repo.findProposal(proposalId)
                .orElseThrow(() -> new ResourceNotFoundException("Assessment repair proposal not found."));
        if (!isUnresolved(proposal.status())) {
            throw new ResourceConflictException("Only active assessment repair proposals may be rejected.");
        }
        repo.resolveProposal(proposalId, "REJECTED", actor);
        audit.recordEvent(actor, AuditAction.ASSESSMENT_UPDATED, "ASSESSMENT_REPAIR_PROPOSAL", proposalId.toString(),
                Map.of("assessmentId", proposal.assessmentId().toString(), "operation", "REJECTED"), ip);
    }

    private static boolean isUnresolved(String status) {
        return "PENDING".equals(status) || "STALE".equals(status)
                || "REBASE_AVAILABLE".equals(status) || "CONFLICT_REVIEW_REQUIRED".equals(status);
    }

    private static List<String> changedFields(
            AssessmentThreeWayMerge.AssessmentSnapshot a,
            AssessmentThreeWayMerge.AssessmentSnapshot b) {
        List<String> changed = new ArrayList<>();
        if (!Objects.equals(a.title(), b.title())) changed.add("title");
        if (!Objects.equals(a.instructionsMarkdown(), b.instructionsMarkdown())) changed.add("instructionsMarkdown");
        if (a.passingScorePercent() != b.passingScorePercent()) changed.add("passingScorePercent");
        if (!Objects.equals(a.reviewStatus(), b.reviewStatus())) changed.add("reviewStatus");
        if (!Objects.equals(a.questions(), b.questions())) changed.add("questions");
        return changed;
    }
}
