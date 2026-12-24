package com.assessment.platform.service;

import com.assessment.platform.ai.AiProposalDtos;
import com.assessment.platform.ai.AiProposalValidator;
import com.assessment.platform.ai.AiProvider;
import com.assessment.platform.ai.Java21ProposalConsistencyValidator;
import com.assessment.platform.audit.AuditAction;
import com.assessment.platform.audit.AuditService;
import com.assessment.platform.dto.AiCourseStudioDtos;
import com.assessment.platform.exception.InvalidOperationException;
import com.assessment.platform.exception.ResourceConflictException;
import com.assessment.platform.exception.ResourceNotFoundException;
import com.assessment.platform.repository.AiCourseStudioJdbcRepository;
import com.assessment.platform.repository.CodingAssessmentRepairJdbcRepository;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Proposal-first repair orchestration. It never lets AI write an active assessment. */
@Service
public class CodingAssessmentRepairService {
    private static final List<String> SCOPES = List.of("STARTER_CODE", "REFERENCE_SOLUTION", "PUBLIC_TEST_CASES", "HIDDEN_TEST_CASES", "PROBLEM_STATEMENT", "ENTIRE_ASSESSMENT");
    private final AiCourseStudioJdbcRepository studio;
    private final CodingAssessmentRepairJdbcRepository repairs;
    private final AiProvider ai;
    private final AdminReviewStudioService review;
    private final AuditService audit;

    public CodingAssessmentRepairService(AiCourseStudioJdbcRepository studio, CodingAssessmentRepairJdbcRepository repairs,
            AiProvider ai, AdminReviewStudioService review, AuditService audit) {
        this.studio = studio; this.repairs = repairs; this.ai = ai; this.review = review; this.audit = audit;
    }

    @Transactional
    public AiCourseStudioDtos.CodingRepairProposalDto generate(UUID problemId, AiCourseStudioDtos.CreateCodingRepairProposalRequest request, UUID actor, String ip) {
        requireScope(request.correctionScope());
        requireDraftProblem(problemId);
        if (repairs.hasPendingProposal(problemId)) throw new ResourceConflictException("A repair proposal is already awaiting review for this assessment.");
        AiCourseStudioDtos.ReviewStudioCodingProblemDto current = current(problemId);
        AiCourseStudioDtos.SaveFullCodingProblemRequest base = snapshot(current);
        var aiCtx = repairs.findRepairAiContext(problemId).orElse(null);
        String courseCode = aiCtx != null && aiCtx.courseCode() != null ? aiCtx.courseCode() : "";
        String chapterObjectives = aiCtx != null && aiCtx.chapterObjectives() != null
                ? String.join("\n", aiCtx.chapterObjectives()) : "";
        AiProposalDtos.RichCodingAssessmentPayload generated = ai.generateCodingRepair(new AiProposalDtos.CodingRepairContext(
                courseCode, chapterObjectives, request.correctionScope(), request.instruction(), rich(base), diagnostics(current)));
        if (generated == null) {
            throw new InvalidOperationException("AI provider returned an empty repair proposal.");
        }
        AiCourseStudioDtos.SaveFullCodingProblemRequest proposed = applyScope(base, fromRich(generated, base), request.correctionScope());
        validate(proposed);
        return persistProposal(problemId, current.updatedAt(), request.correctionScope(), "AI", proposed, base, actor, ip);
    }

    @Transactional
    public java.util.Optional<AiCourseStudioDtos.CodingRepairProposalDto> proposeOracleCorrection(UUID problemId, UUID actor, String ip) {
        requireDraftProblem(problemId);
        if (repairs.hasPendingProposal(problemId)) {
            return java.util.Optional.empty();
        }
        AiCourseStudioDtos.ReviewStudioCodingProblemDto current = current(problemId);
        AiCourseStudioDtos.SaveFullCodingProblemRequest base = snapshot(current);
        List<CodingAssessmentQualityService.TestCaseInput> allCases = new ArrayList<>();
        base.publicTestCases().forEach(c -> allCases.add(new CodingAssessmentQualityService.TestCaseInput(true, c.inputData(), c.expectedOutput(), c.weight())));
        base.hiddenTestCases().forEach(c -> allCases.add(new CodingAssessmentQualityService.TestCaseInput(false, c.inputData(), c.expectedOutput(), c.weight())));

        var spec = CodingProblemSpecification.inferAndValidate(
                base.title(), base.promptMarkdown(), base.inputFormat(), base.outputFormat(), base.constraintsText());
        var oracle = CodingProblemOracleEngine.verifyProblem(
                spec, base.title(), base.promptMarkdown(), base.outputFormat(), allCases);
        if (!oracle.oracleSupported() || oracle.passed()) {
            return java.util.Optional.empty();
        }

        List<CodingAssessmentQualityService.TestCaseInput> derived = CodingProblemOracleEngine.deriveExpectedOutputsIfSupported(
                spec, base.title(), base.promptMarkdown(), base.outputFormat(), allCases);
        List<AiCourseStudioDtos.SaveCodingTestCaseItemRequest> newPub = new ArrayList<>();
        List<AiCourseStudioDtos.SaveCodingTestCaseItemRequest> newHid = new ArrayList<>();
        for (CodingAssessmentQualityService.TestCaseInput d : derived) {
            var item = new AiCourseStudioDtos.SaveCodingTestCaseItemRequest(d.isPublic(), d.inputData(), d.expectedOutput(), d.weight());
            if (d.isPublic()) {
                newPub.add(item);
            } else {
                newHid.add(item);
            }
        }
        AiCourseStudioDtos.SaveFullCodingProblemRequest corrected = new AiCourseStudioDtos.SaveFullCodingProblemRequest(
                base.title(), base.promptMarkdown(), base.inputFormat(), base.outputFormat(), base.constraintsText(),
                base.difficulty(), base.starterCode(), base.referenceSolutionCode(), base.passingScorePercent(),
                base.timeLimitMs(), base.memoryLimitMb(), newPub, newHid);

        List<String> changedFields = changed(base, corrected);
        if (changedFields.isEmpty()) {
            return java.util.Optional.empty();
        }
        String scope = changedFields.size() == 1 && "hiddenTestCases".equals(changedFields.get(0))
                ? "HIDDEN_TEST_CASES"
                : (changedFields.size() == 1 && "publicTestCases".equals(changedFields.get(0)) ? "PUBLIC_TEST_CASES" : "ENTIRE_ASSESSMENT");
        validate(corrected);
        if (repairs.hasIdenticalProposalForProblem(problemId, corrected)) {
            return java.util.Optional.empty();
        }
        return java.util.Optional.of(persistProposal(problemId, current.updatedAt(), scope, "MANUAL", corrected, base, actor, ip));
    }

    @Transactional
    public AiCourseStudioDtos.CodingRepairProposalDto manual(UUID problemId, AiCourseStudioDtos.CreateManualCodingRepairProposalRequest request, UUID actor, String ip) {
        requireScope(request.correctionScope());
        requireDraftProblem(problemId);
        if (repairs.hasPendingProposal(problemId)) throw new ResourceConflictException("A repair proposal is already awaiting review for this assessment.");
        AiCourseStudioDtos.ReviewStudioCodingProblemDto current = current(problemId);
        AiCourseStudioDtos.SaveFullCodingProblemRequest base = snapshot(current);
        validate(request.assessment());
        return persistProposal(problemId, current.updatedAt(), request.correctionScope(), "MANUAL", request.assessment(), base, actor, ip);
    }

    @Transactional
    public AiCourseStudioDtos.ReviewStudioCodingProblemDto accept(UUID proposalId, Instant expectedUpdatedAt, UUID actor, String ip) {
        AiCourseStudioDtos.CodingRepairProposalDto proposal = proposal(proposalId);
        if (!"PENDING".equals(proposal.status())) throw new ResourceConflictException("Only pending repair proposals may be accepted.");
        if (!proposal.baseUpdatedAt().equals(expectedUpdatedAt)) throw new ResourceConflictException("The proposal was created from a different assessment revision.");
        repairs.assertCurrent(proposal.problemId(), expectedUpdatedAt);
        long currentRev = repairs.findContentRevision(proposal.problemId());
        if (proposal.baseRevisionNumber() != null && currentRev > 0 && !Objects.equals(proposal.baseRevisionNumber(), currentRev)) {
            throw new ResourceConflictException("The proposal was created from a different assessment revision.");
        }
        UUID versionId = studio.findVersionIdForCodingProblem(proposal.problemId()).orElseThrow(() -> new ResourceNotFoundException("Coding problem not found."));
        review.saveFullCodingProblem(proposal.problemId(), proposal.proposedAssessment(), actor, ip);
        AiCourseStudioDtos.CodingAssessmentRevisionDto revision = repairs.insertRevision(proposal.problemId(), versionId, proposal.source(), proposal.changedFields(), "UNVALIDATED", actor, proposal.proposedAssessment());
        repairs.makeActive(proposal.problemId(), revision.id());
        repairs.resolveProposal(proposalId, "ACCEPTED", actor);
        audit.recordEvent(actor, AuditAction.CODING_REPAIR_PROPOSAL_ACCEPTED, "CODING_REPAIR_PROPOSAL", proposalId.toString(), java.util.Map.of("problemId", proposal.problemId().toString()), ip);
        return current(proposal.problemId());
    }

    @Transactional
    public AiCourseStudioDtos.CodingRepairProposalDto refresh(UUID proposalId, UUID actor, String ip) {
        AiCourseStudioDtos.CodingRepairProposalDto proposal = proposal(proposalId);
        if (!isUnresolvedStatus(proposal.status())) {
            throw new ResourceConflictException("Only active repair proposals may be refreshed.");
        }
        AiCourseStudioDtos.ReviewStudioCodingProblemDto current = current(proposal.problemId());
        long currentRev = repairs.findContentRevision(proposal.problemId());
        long baseRev = proposal.baseRevisionNumber() != null ? proposal.baseRevisionNumber() : currentRev;
        boolean stale = !proposal.baseUpdatedAt().equals(current.updatedAt())
                || (proposal.baseRevisionNumber() != null && !Objects.equals(proposal.baseRevisionNumber(), currentRev));
        if (!stale) {
            return proposal;
        }
        AiCourseStudioDtos.SaveFullCodingProblemRequest currentSnapshot = snapshot(current);
        AssessmentThreeWayMerge.CodingMergeResult merge = AssessmentThreeWayMerge.mergeCoding(
                proposal.baseAssessment(), proposal.proposedAssessment(), currentSnapshot,
                java.util.Map.of(), baseRev, currentRev, proposal.baseUpdatedAt(), current.updatedAt());
        repairs.updateProposalState(proposalId, merge.status(), merge.report());
        return proposal(proposalId);
    }

    @Transactional
    public AiCourseStudioDtos.CodingRepairProposalDto rebase(UUID proposalId, Instant expectedUpdatedAt, UUID actor, String ip) {
        return rebase(proposalId, expectedUpdatedAt, java.util.Map.of(), actor, ip);
    }

    @Transactional
    public AiCourseStudioDtos.CodingRepairProposalDto rebase(
            UUID proposalId,
            Instant expectedUpdatedAt,
            java.util.Map<String, String> conflictResolutions,
            UUID actor,
            String ip) {
        AiCourseStudioDtos.CodingRepairProposalDto proposal = proposal(proposalId);
        if (!isUnresolvedStatus(proposal.status())) throw new ResourceConflictException("Only active repair proposals may be refreshed.");
        requireDraftProblem(proposal.problemId());
        repairs.assertCurrent(proposal.problemId(), expectedUpdatedAt);
        long currentRev = repairs.findContentRevision(proposal.problemId());
        long baseRev = proposal.baseRevisionNumber() != null ? proposal.baseRevisionNumber() : currentRev;
        if (proposal.baseUpdatedAt().equals(expectedUpdatedAt)
                && (proposal.baseRevisionNumber() == null || Objects.equals(proposal.baseRevisionNumber(), currentRev))) {
            return proposal;
        }
        AiCourseStudioDtos.ReviewStudioCodingProblemDto current = current(proposal.problemId());
        AiCourseStudioDtos.SaveFullCodingProblemRequest base = snapshot(current);
        AssessmentThreeWayMerge.CodingMergeResult merge = AssessmentThreeWayMerge.mergeCoding(
                proposal.baseAssessment(), proposal.proposedAssessment(), base,
                conflictResolutions, baseRev, currentRev, proposal.baseUpdatedAt(), expectedUpdatedAt);
        if (merge.report().hasConflicts()) {
            repairs.updateProposalState(proposalId, "CONFLICT_REVIEW_REQUIRED", merge.report());
            throw new ResourceConflictException("Conflicting changes require Admin review before rebasing.");
        }
        AiCourseStudioDtos.SaveFullCodingProblemRequest rebased = applyScope(base, merge.mergedAssessment(), proposal.correctionScope());
        if (changed(base, rebased).isEmpty() && !merge.report().sameValueFields().isEmpty()) {
            throw new InvalidOperationException("The current assessment already matches the proposed changes.");
        }
        validate(rebased);
        repairs.resolveProposal(proposalId, "SUPERSEDED", actor);
        audit.recordEvent(actor, AuditAction.CODING_REPAIR_PROPOSAL_REJECTED, "CODING_REPAIR_PROPOSAL", proposalId.toString(),
                java.util.Map.of("problemId", proposal.problemId().toString(), "reason", "SUPERSEDED_BY_REBASE"), ip);
        return persistProposal(proposal.problemId(), expectedUpdatedAt, currentRev, base, proposal.correctionScope(), proposal.source(), rebased, base, actor, ip);
    }

    @Transactional
    public void reject(UUID proposalId, UUID actor, String ip) {
        AiCourseStudioDtos.CodingRepairProposalDto proposal = proposal(proposalId);
        if (!isUnresolvedStatus(proposal.status())) throw new ResourceConflictException("Only pending repair proposals may be rejected.");
        repairs.resolveProposal(proposalId, "REJECTED", actor);
        audit.recordEvent(actor, AuditAction.CODING_REPAIR_PROPOSAL_REJECTED, "CODING_REPAIR_PROPOSAL", proposalId.toString(), java.util.Map.of("problemId", proposal.problemId().toString()), ip);
    }

    public java.util.Optional<AiCourseStudioDtos.CodingRepairProposalDto> pendingProposal(UUID problemId) {
        AiCourseStudioDtos.ReviewStudioCodingProblemDto current = current(problemId);
        java.util.Optional<AiCourseStudioDtos.CodingRepairProposalDto> found = repairs.findPendingProposalByProblemId(problemId);
        if (found.isEmpty()) {
            return found;
        }
        AiCourseStudioDtos.CodingRepairProposalDto p = found.get();
        long currentRev = repairs.findContentRevision(problemId);
        boolean stale = !p.baseUpdatedAt().equals(current.updatedAt())
                || (p.baseRevisionNumber() != null && !Objects.equals(p.baseRevisionNumber(), currentRev));
        if (stale && "PENDING".equals(p.status())) {
            long baseRev = p.baseRevisionNumber() != null ? p.baseRevisionNumber() : currentRev;
            AssessmentThreeWayMerge.CodingMergeResult merge = AssessmentThreeWayMerge.mergeCoding(
                    p.baseAssessment(), p.proposedAssessment(), snapshot(current),
                    java.util.Map.of(), baseRev, currentRev, p.baseUpdatedAt(), current.updatedAt());
            return java.util.Optional.of(new AiCourseStudioDtos.CodingRepairProposalDto(
                    p.id(), p.problemId(), p.correctionScope(), p.source(), merge.status(),
                    p.baseUpdatedAt(), p.proposedAssessment(), p.changedFields(),
                    p.createdByUserId(), p.createdAt(), p.resolvedByUserId(), p.resolvedAt(),
                    baseRev, currentRev, p.baseAssessment(), merge.report()));
        }
        return found;
    }

    private static boolean isUnresolvedStatus(String status) {
        return "PENDING".equals(status) || "STALE".equals(status)
                || "REBASE_AVAILABLE".equals(status) || "CONFLICT_REVIEW_REQUIRED".equals(status);
    }

    public List<AiCourseStudioDtos.CodingAssessmentRevisionDto> revisions(UUID problemId) { current(problemId); return repairs.listRevisions(problemId); }

    @Transactional
    public AiCourseStudioDtos.ReviewStudioCodingProblemDto restore(UUID revisionId, Instant expectedUpdatedAt, UUID actor, String ip) {
        AiCourseStudioDtos.CodingAssessmentRevisionDto revision = repairs.findRevision(revisionId).orElseThrow(() -> new ResourceNotFoundException("Repair revision not found."));
        requireDraftProblem(revision.problemId());
        repairs.assertCurrent(revision.problemId(), expectedUpdatedAt);
        UUID versionId = studio.findVersionIdForCodingProblem(revision.problemId()).orElseThrow(() -> new ResourceNotFoundException("Coding problem not found."));
        review.saveFullCodingProblem(revision.problemId(), revision.assessment(), actor, ip);
        AiCourseStudioDtos.CodingAssessmentRevisionDto restored = repairs.insertRevision(revision.problemId(), versionId, "RESTORE", revision.changedFields(), "UNVALIDATED", actor, revision.assessment());
        repairs.makeActive(revision.problemId(), restored.id());
        audit.recordEvent(actor, AuditAction.CODING_REPAIR_REVISION_RESTORED, "CODING_ASSESSMENT_REVISION", revisionId.toString(), java.util.Map.of("problemId", revision.problemId().toString()), ip);
        return current(revision.problemId());
    }

    private void requireDraftProblem(UUID problemId) {
        var snap = studio.findValidationSnapshot(problemId)
                .orElseThrow(() -> new ResourceNotFoundException("Coding problem not found."));
        if (!"DRAFT".equals(snap.versionStatus())) {
            throw new InvalidOperationException("Only DRAFT course versions allow coding assessment repairs.");
        }
    }

    private AiCourseStudioDtos.CodingRepairProposalDto persistProposal(UUID problemId, Instant baseTime, String scope, String source,
            AiCourseStudioDtos.SaveFullCodingProblemRequest proposed, AiCourseStudioDtos.SaveFullCodingProblemRequest base, UUID actor, String ip) {
        long rev = repairs.findContentRevision(problemId);
        return persistProposal(problemId, baseTime, rev, base, scope, source, proposed, base, actor, ip);
    }

    private AiCourseStudioDtos.CodingRepairProposalDto persistProposal(UUID problemId, Instant baseTime, long baseRevision,
            AiCourseStudioDtos.SaveFullCodingProblemRequest baseSnapshot, String scope, String source,
            AiCourseStudioDtos.SaveFullCodingProblemRequest proposed, AiCourseStudioDtos.SaveFullCodingProblemRequest base, UUID actor, String ip) {
        UUID id = UUID.randomUUID(); List<String> changed = changed(base, proposed);
        repairs.insertProposal(id, problemId, baseTime, baseRevision, baseSnapshot, scope, source, proposed, changed, actor);
        audit.recordEvent(actor, AuditAction.CODING_REPAIR_PROPOSAL_CREATED, "CODING_REPAIR_PROPOSAL", id.toString(), java.util.Map.of("problemId", problemId.toString(), "source", source, "scope", scope), ip);
        return proposal(id);
    }
    private AiCourseStudioDtos.CodingRepairProposalDto proposal(UUID id) { return repairs.findProposal(id).orElseThrow(() -> new ResourceNotFoundException("Repair proposal not found.")); }
    private AiCourseStudioDtos.ReviewStudioCodingProblemDto current(UUID id) { return studio.findReviewCodingProblem(id).orElseThrow(() -> new ResourceNotFoundException("Coding problem not found.")); }
    private static void requireScope(String scope) { if (scope == null || !SCOPES.contains(scope)) throw new InvalidOperationException("Unsupported correction scope."); }
    private static void validate(AiCourseStudioDtos.SaveFullCodingProblemRequest v) {
        if (v == null) throw new InvalidOperationException("Repair assessment payload is required.");
        if (isBlank(v.title()) || isBlank(v.promptMarkdown()) || isBlank(v.inputFormat()) || isBlank(v.outputFormat()) || isBlank(v.constraintsText())) {
            throw new InvalidOperationException("Repair assessment must include title, problem statement, input format, output format, and constraints.");
        }
        AiProposalValidator.validateJava21SingleFileCode(v.starterCode(), "starterCode");
        AiProposalValidator.validateJava21SingleFileCode(v.referenceSolutionCode(), "referenceSolutionCode");
        if (v.publicTestCases() == null || v.publicTestCases().isEmpty() || v.hiddenTestCases() == null || v.hiddenTestCases().isEmpty()) {
            throw new InvalidOperationException("Repairs must retain public and hidden test cases.");
        }
        Java21ProposalConsistencyValidator.validateCodingAssessmentConsistency(v.promptMarkdown(), v.starterCode(), v.referenceSolutionCode());
        List<CodingAssessmentQualityService.TestCaseInput> qualityCases = new ArrayList<>();
        v.publicTestCases().forEach(c -> qualityCases.add(new CodingAssessmentQualityService.TestCaseInput(
                true, c.inputData(), c.expectedOutput(), c.weight())));
        v.hiddenTestCases().forEach(c -> qualityCases.add(new CodingAssessmentQualityService.TestCaseInput(
                false, c.inputData(), c.expectedOutput(), c.weight())));
        var qualityReport = new CodingAssessmentQualityService().validateTestCaseQuality(
                qualityCases, v.inputFormat(), v.outputFormat(), v.constraintsText());
        if (!qualityReport.passed()) {
            throw new InvalidOperationException(String.join(" ", qualityReport.errors()));
        }
        var spec = CodingProblemSpecification.inferAndValidate(
                v.title(), v.promptMarkdown(), v.inputFormat(), v.outputFormat(), v.constraintsText());
        if (!spec.valid()) {
            throw new InvalidOperationException(String.join(" ", spec.ambiguityErrors()));
        }
        var oracle = CodingProblemOracleEngine.verifyProblem(
                spec, v.title(), v.promptMarkdown(), v.outputFormat(), qualityCases);
        if (!oracle.passed()) {
            throw new InvalidOperationException("Independent oracle verification failed: " + String.join(" ", oracle.errors()));
        }
    }
    private static boolean isBlank(String s) { return s == null || s.isBlank(); }
    private static AiCourseStudioDtos.SaveFullCodingProblemRequest snapshot(AiCourseStudioDtos.ReviewStudioCodingProblemDto p) { return new AiCourseStudioDtos.SaveFullCodingProblemRequest(p.title(), p.promptMarkdown(), p.inputFormat(), p.outputFormat(), p.constraintsText(), p.difficulty(), p.starterCode(), p.referenceSolutionCode(), p.passingScorePercent(), p.timeLimitMs(), p.memoryLimitMb(), cases(p.publicTestCases()), cases(p.hiddenTestCases())); }
    private static List<AiCourseStudioDtos.SaveCodingTestCaseItemRequest> cases(List<AiCourseStudioDtos.ReviewStudioCodingCaseDto> source) { return source.stream().map(c -> new AiCourseStudioDtos.SaveCodingTestCaseItemRequest(c.isPublic(), c.inputData(), c.expectedOutput(), c.weight())).toList(); }
    private static AiProposalDtos.RichCodingAssessmentPayload rich(AiCourseStudioDtos.SaveFullCodingProblemRequest x) { return new AiProposalDtos.RichCodingAssessmentPayload(x.title(), x.promptMarkdown(), x.inputFormat(), x.outputFormat(), x.constraintsText(), x.difficulty(), x.starterCode(), x.referenceSolutionCode(), x.passingScorePercent(), x.timeLimitMs(), x.memoryLimitMb(), aiCases(x.publicTestCases()), aiCases(x.hiddenTestCases())); }
    private static List<AiProposalDtos.CodingTestCasePayload> aiCases(List<AiCourseStudioDtos.SaveCodingTestCaseItemRequest> x) { return x.stream().map(c -> new AiProposalDtos.CodingTestCasePayload(c.inputData(), c.expectedOutput(), c.weight())).toList(); }
    private static AiCourseStudioDtos.SaveFullCodingProblemRequest fromRich(AiProposalDtos.RichCodingAssessmentPayload x, AiCourseStudioDtos.SaveFullCodingProblemRequest fallback) {
        return new AiCourseStudioDtos.SaveFullCodingProblemRequest(
                x.title() != null ? x.title() : fallback.title(),
                x.promptMarkdown() != null ? x.promptMarkdown() : fallback.promptMarkdown(),
                x.inputFormat() != null ? x.inputFormat() : fallback.inputFormat(),
                x.outputFormat() != null ? x.outputFormat() : fallback.outputFormat(),
                x.constraints() != null ? x.constraints() : fallback.constraintsText(),
                x.difficulty() != null ? x.difficulty() : fallback.difficulty(),
                x.starterCode() != null ? x.starterCode() : fallback.starterCode(),
                x.referenceSolutionCode() != null ? x.referenceSolutionCode() : fallback.referenceSolutionCode(),
                x.passingScorePercent() != null ? x.passingScorePercent() : fallback.passingScorePercent(),
                x.timeLimitMs() != null ? x.timeLimitMs() : fallback.timeLimitMs(),
                x.memoryLimitMb() != null ? x.memoryLimitMb() : fallback.memoryLimitMb(),
                x.publicTestCases() != null ? fromAi(x.publicTestCases(), true) : fallback.publicTestCases(),
                x.hiddenTestCases() != null ? fromAi(x.hiddenTestCases(), false) : fallback.hiddenTestCases());
    }
    private static List<AiCourseStudioDtos.SaveCodingTestCaseItemRequest> fromAi(List<AiProposalDtos.CodingTestCasePayload> x, boolean pub) { return x.stream().map(c -> new AiCourseStudioDtos.SaveCodingTestCaseItemRequest(pub,c.inputData(),c.expectedOutput(),c.weight())).toList(); }
    private static String diagnostics(AiCourseStudioDtos.ReviewStudioCodingProblemDto p) { return (p.lastValidationSummary() == null ? "" : p.lastValidationSummary()) + "\nworker=" + p.executionJobStatus() + "; submission=" + p.latestSubmissionStatus(); }
    private static AiCourseStudioDtos.SaveFullCodingProblemRequest applyScope(AiCourseStudioDtos.SaveFullCodingProblemRequest b, AiCourseStudioDtos.SaveFullCodingProblemRequest a, String s) { return switch(s) { case "STARTER_CODE" -> copy(b,a.starterCode(),b.referenceSolutionCode(),b.promptMarkdown(),b.inputFormat(),b.outputFormat(),b.constraintsText(),b.publicTestCases(),b.hiddenTestCases()); case "REFERENCE_SOLUTION" -> copy(b,b.starterCode(),a.referenceSolutionCode(),b.promptMarkdown(),b.inputFormat(),b.outputFormat(),b.constraintsText(),b.publicTestCases(),b.hiddenTestCases()); case "PUBLIC_TEST_CASES" -> copy(b,b.starterCode(),b.referenceSolutionCode(),b.promptMarkdown(),b.inputFormat(),b.outputFormat(),b.constraintsText(),a.publicTestCases(),b.hiddenTestCases()); case "HIDDEN_TEST_CASES" -> copy(b,b.starterCode(),b.referenceSolutionCode(),b.promptMarkdown(),b.inputFormat(),b.outputFormat(),b.constraintsText(),b.publicTestCases(),a.hiddenTestCases()); case "PROBLEM_STATEMENT" -> copy(b,b.starterCode(),b.referenceSolutionCode(),a.promptMarkdown(),a.inputFormat(),a.outputFormat(),a.constraintsText(),b.publicTestCases(),b.hiddenTestCases()); default -> a; }; }
    private static AiCourseStudioDtos.SaveFullCodingProblemRequest copy(AiCourseStudioDtos.SaveFullCodingProblemRequest b,String starter,String ref,String prompt,String input,String output,String constraints,List<AiCourseStudioDtos.SaveCodingTestCaseItemRequest> pub,List<AiCourseStudioDtos.SaveCodingTestCaseItemRequest> hid) { return new AiCourseStudioDtos.SaveFullCodingProblemRequest(b.title(),prompt,input,output,constraints,b.difficulty(),starter,ref,b.passingScorePercent(),b.timeLimitMs(),b.memoryLimitMb(),pub,hid); }
    private static List<String> changed(AiCourseStudioDtos.SaveFullCodingProblemRequest b, AiCourseStudioDtos.SaveFullCodingProblemRequest p) {
        List<String> r = new ArrayList<>();
        if (!Objects.equals(b.title(), p.title())) r.add("title");
        if (!Objects.equals(b.promptMarkdown(), p.promptMarkdown())) r.add("problemStatement");
        if (!Objects.equals(b.inputFormat(), p.inputFormat())) r.add("inputFormat");
        if (!Objects.equals(b.outputFormat(), p.outputFormat())) r.add("outputFormat");
        if (!Objects.equals(b.constraintsText(), p.constraintsText())) r.add("constraintsText");
        if (!Objects.equals(b.difficulty(), p.difficulty())) r.add("difficulty");
        if (b.passingScorePercent() != p.passingScorePercent()) r.add("passingScorePercent");
        if (b.timeLimitMs() != p.timeLimitMs()) r.add("timeLimitMs");
        if (b.memoryLimitMb() != p.memoryLimitMb()) r.add("memoryLimitMb");
        if (!Objects.equals(b.starterCode(), p.starterCode())) r.add("starterCode");
        if (!Objects.equals(b.referenceSolutionCode(), p.referenceSolutionCode())) r.add("referenceSolution");
        if (!Objects.equals(b.publicTestCases(), p.publicTestCases())) r.add("publicTestCases");
        if (!Objects.equals(b.hiddenTestCases(), p.hiddenTestCases())) r.add("hiddenTestCases");
        return r;
    }
}
