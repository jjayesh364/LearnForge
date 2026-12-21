package com.assessment.platform.service;

import com.assessment.platform.ai.AiProposalDtos;
import com.assessment.platform.ai.AiProposalValidator;
import com.assessment.platform.ai.AiProvider;
import com.assessment.platform.audit.AuditAction;
import com.assessment.platform.audit.AuditService;
import com.assessment.platform.dto.AiCourseStudioDtos;
import com.assessment.platform.exception.InvalidOperationException;
import com.assessment.platform.exception.ResourceNotFoundException;
import com.assessment.platform.repository.AiCourseStudioJdbcRepository;
import com.assessment.platform.repository.CodingAssessmentRepairJdbcRepository;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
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
        if (repairs.hasPendingProposal(problemId)) throw new InvalidOperationException("A repair proposal is already awaiting review for this assessment.");
        AiCourseStudioDtos.ReviewStudioCodingProblemDto current = current(problemId);
        AiCourseStudioDtos.SaveFullCodingProblemRequest base = snapshot(current);
        AiProposalDtos.RichCodingAssessmentPayload generated = ai.generateCodingRepair(new AiProposalDtos.CodingRepairContext(
                "", "", request.correctionScope(), request.instruction(), rich(base), diagnostics(current)));
        AiCourseStudioDtos.SaveFullCodingProblemRequest proposed = applyScope(base, fromRich(generated), request.correctionScope());
        validate(proposed);
        return persistProposal(problemId, current.updatedAt(), request.correctionScope(), "AI", proposed, base, actor, ip);
    }

    @Transactional
    public AiCourseStudioDtos.CodingRepairProposalDto manual(UUID problemId, AiCourseStudioDtos.CreateManualCodingRepairProposalRequest request, UUID actor, String ip) {
        requireScope(request.correctionScope());
        if (repairs.hasPendingProposal(problemId)) throw new InvalidOperationException("A repair proposal is already awaiting review for this assessment.");
        AiCourseStudioDtos.ReviewStudioCodingProblemDto current = current(problemId);
        AiCourseStudioDtos.SaveFullCodingProblemRequest base = snapshot(current);
        validate(request.assessment());
        return persistProposal(problemId, current.updatedAt(), request.correctionScope(), "MANUAL", request.assessment(), base, actor, ip);
    }

    @Transactional
    public AiCourseStudioDtos.ReviewStudioCodingProblemDto accept(UUID proposalId, Instant expectedUpdatedAt, UUID actor, String ip) {
        AiCourseStudioDtos.CodingRepairProposalDto proposal = proposal(proposalId);
        if (!"PENDING".equals(proposal.status())) throw new InvalidOperationException("Only pending repair proposals may be accepted.");
        if (!proposal.baseUpdatedAt().equals(expectedUpdatedAt)) throw new InvalidOperationException("The proposal was created from a different assessment revision.");
        repairs.assertCurrent(proposal.problemId(), expectedUpdatedAt);
        UUID versionId = studio.findVersionIdForCodingProblem(proposal.problemId()).orElseThrow(() -> new ResourceNotFoundException("Coding problem not found."));
        review.saveFullCodingProblem(proposal.problemId(), proposal.proposedAssessment(), actor, ip);
        AiCourseStudioDtos.CodingAssessmentRevisionDto revision = repairs.insertRevision(proposal.problemId(), versionId, proposal.source(), proposal.changedFields(), "UNVALIDATED", actor, proposal.proposedAssessment());
        repairs.makeActive(proposal.problemId(), revision.id());
        repairs.resolveProposal(proposalId, "ACCEPTED", actor);
        audit.recordEvent(actor, AuditAction.CODING_REPAIR_PROPOSAL_ACCEPTED, "CODING_REPAIR_PROPOSAL", proposalId.toString(), java.util.Map.of("problemId", proposal.problemId().toString()), ip);
        return current(proposal.problemId());
    }

    @Transactional
    public void reject(UUID proposalId, UUID actor, String ip) {
        AiCourseStudioDtos.CodingRepairProposalDto proposal = proposal(proposalId);
        if (!"PENDING".equals(proposal.status())) throw new InvalidOperationException("Only pending repair proposals may be rejected.");
        repairs.resolveProposal(proposalId, "REJECTED", actor);
        audit.recordEvent(actor, AuditAction.CODING_REPAIR_PROPOSAL_REJECTED, "CODING_REPAIR_PROPOSAL", proposalId.toString(), java.util.Map.of("problemId", proposal.problemId().toString()), ip);
    }

    public List<AiCourseStudioDtos.CodingAssessmentRevisionDto> revisions(UUID problemId) { current(problemId); return repairs.listRevisions(problemId); }

    @Transactional
    public AiCourseStudioDtos.ReviewStudioCodingProblemDto restore(UUID revisionId, Instant expectedUpdatedAt, UUID actor, String ip) {
        AiCourseStudioDtos.CodingAssessmentRevisionDto revision = repairs.findRevision(revisionId).orElseThrow(() -> new ResourceNotFoundException("Repair revision not found."));
        repairs.assertCurrent(revision.problemId(), expectedUpdatedAt);
        UUID versionId = studio.findVersionIdForCodingProblem(revision.problemId()).orElseThrow(() -> new ResourceNotFoundException("Coding problem not found."));
        review.saveFullCodingProblem(revision.problemId(), revision.assessment(), actor, ip);
        AiCourseStudioDtos.CodingAssessmentRevisionDto restored = repairs.insertRevision(revision.problemId(), versionId, "RESTORE", revision.changedFields(), "UNVALIDATED", actor, revision.assessment());
        repairs.makeActive(revision.problemId(), restored.id());
        audit.recordEvent(actor, AuditAction.CODING_REPAIR_REVISION_RESTORED, "CODING_ASSESSMENT_REVISION", revisionId.toString(), java.util.Map.of("problemId", revision.problemId().toString()), ip);
        return current(revision.problemId());
    }

    private AiCourseStudioDtos.CodingRepairProposalDto persistProposal(UUID problemId, Instant baseTime, String scope, String source,
            AiCourseStudioDtos.SaveFullCodingProblemRequest proposed, AiCourseStudioDtos.SaveFullCodingProblemRequest base, UUID actor, String ip) {
        UUID id = UUID.randomUUID(); List<String> changed = changed(base, proposed);
        repairs.insertProposal(id, problemId, baseTime, scope, source, proposed, changed, actor);
        audit.recordEvent(actor, AuditAction.CODING_REPAIR_PROPOSAL_CREATED, "CODING_REPAIR_PROPOSAL", id.toString(), java.util.Map.of("problemId", problemId.toString(), "source", source, "scope", scope), ip);
        return proposal(id);
    }
    private AiCourseStudioDtos.CodingRepairProposalDto proposal(UUID id) { return repairs.findProposal(id).orElseThrow(() -> new ResourceNotFoundException("Repair proposal not found.")); }
    private AiCourseStudioDtos.ReviewStudioCodingProblemDto current(UUID id) { return studio.findReviewCodingProblem(id).orElseThrow(() -> new ResourceNotFoundException("Coding problem not found.")); }
    private static void requireScope(String scope) { if (!SCOPES.contains(scope)) throw new InvalidOperationException("Unsupported correction scope."); }
    private static void validate(AiCourseStudioDtos.SaveFullCodingProblemRequest v) { AiProposalValidator.validateJava21SingleFileCode(v.starterCode(), "starterCode"); AiProposalValidator.validateJava21SingleFileCode(v.referenceSolutionCode(), "referenceSolutionCode"); if (v.publicTestCases().isEmpty() || v.hiddenTestCases().isEmpty()) throw new InvalidOperationException("Repairs must retain public and hidden test cases."); }
    private static AiCourseStudioDtos.SaveFullCodingProblemRequest snapshot(AiCourseStudioDtos.ReviewStudioCodingProblemDto p) { return new AiCourseStudioDtos.SaveFullCodingProblemRequest(p.title(), p.promptMarkdown(), p.inputFormat(), p.outputFormat(), p.constraintsText(), p.difficulty(), p.starterCode(), p.referenceSolutionCode(), p.passingScorePercent(), p.timeLimitMs(), p.memoryLimitMb(), cases(p.publicTestCases()), cases(p.hiddenTestCases())); }
    private static List<AiCourseStudioDtos.SaveCodingTestCaseItemRequest> cases(List<AiCourseStudioDtos.ReviewStudioCodingCaseDto> source) { return source.stream().map(c -> new AiCourseStudioDtos.SaveCodingTestCaseItemRequest(c.isPublic(), c.inputData(), c.expectedOutput(), c.weight())).toList(); }
    private static AiProposalDtos.RichCodingAssessmentPayload rich(AiCourseStudioDtos.SaveFullCodingProblemRequest x) { return new AiProposalDtos.RichCodingAssessmentPayload(x.title(), x.promptMarkdown(), x.inputFormat(), x.outputFormat(), x.constraintsText(), x.difficulty(), x.starterCode(), x.referenceSolutionCode(), x.passingScorePercent(), x.timeLimitMs(), x.memoryLimitMb(), aiCases(x.publicTestCases()), aiCases(x.hiddenTestCases())); }
    private static List<AiProposalDtos.CodingTestCasePayload> aiCases(List<AiCourseStudioDtos.SaveCodingTestCaseItemRequest> x) { return x.stream().map(c -> new AiProposalDtos.CodingTestCasePayload(c.inputData(), c.expectedOutput(), c.weight())).toList(); }
    private static AiCourseStudioDtos.SaveFullCodingProblemRequest fromRich(AiProposalDtos.RichCodingAssessmentPayload x) { return new AiCourseStudioDtos.SaveFullCodingProblemRequest(x.title(),x.promptMarkdown(),x.inputFormat(),x.outputFormat(),x.constraints(),x.difficulty(),x.starterCode(),x.referenceSolutionCode(),x.passingScorePercent(),x.timeLimitMs(),x.memoryLimitMb(), fromAi(x.publicTestCases(), true), fromAi(x.hiddenTestCases(), false)); }
    private static List<AiCourseStudioDtos.SaveCodingTestCaseItemRequest> fromAi(List<AiProposalDtos.CodingTestCasePayload> x, boolean pub) { return x.stream().map(c -> new AiCourseStudioDtos.SaveCodingTestCaseItemRequest(pub,c.inputData(),c.expectedOutput(),c.weight())).toList(); }
    private static String diagnostics(AiCourseStudioDtos.ReviewStudioCodingProblemDto p) { return (p.lastValidationSummary() == null ? "" : p.lastValidationSummary()) + "\nworker=" + p.executionJobStatus() + "; submission=" + p.latestSubmissionStatus(); }
    private static AiCourseStudioDtos.SaveFullCodingProblemRequest applyScope(AiCourseStudioDtos.SaveFullCodingProblemRequest b, AiCourseStudioDtos.SaveFullCodingProblemRequest a, String s) { return switch(s) { case "STARTER_CODE" -> copy(b,a.starterCode(),b.referenceSolutionCode(),b.promptMarkdown(),b.inputFormat(),b.outputFormat(),b.constraintsText(),b.publicTestCases(),b.hiddenTestCases()); case "REFERENCE_SOLUTION" -> copy(b,b.starterCode(),a.referenceSolutionCode(),b.promptMarkdown(),b.inputFormat(),b.outputFormat(),b.constraintsText(),b.publicTestCases(),b.hiddenTestCases()); case "PUBLIC_TEST_CASES" -> copy(b,b.starterCode(),b.referenceSolutionCode(),b.promptMarkdown(),b.inputFormat(),b.outputFormat(),b.constraintsText(),a.publicTestCases(),b.hiddenTestCases()); case "HIDDEN_TEST_CASES" -> copy(b,b.starterCode(),b.referenceSolutionCode(),b.promptMarkdown(),b.inputFormat(),b.outputFormat(),b.constraintsText(),b.publicTestCases(),a.hiddenTestCases()); case "PROBLEM_STATEMENT" -> copy(b,b.starterCode(),b.referenceSolutionCode(),a.promptMarkdown(),a.inputFormat(),a.outputFormat(),a.constraintsText(),b.publicTestCases(),b.hiddenTestCases()); default -> a; }; }
    private static AiCourseStudioDtos.SaveFullCodingProblemRequest copy(AiCourseStudioDtos.SaveFullCodingProblemRequest b,String starter,String ref,String prompt,String input,String output,String constraints,List<AiCourseStudioDtos.SaveCodingTestCaseItemRequest> pub,List<AiCourseStudioDtos.SaveCodingTestCaseItemRequest> hid) { return new AiCourseStudioDtos.SaveFullCodingProblemRequest(b.title(),prompt,input,output,constraints,b.difficulty(),starter,ref,b.passingScorePercent(),b.timeLimitMs(),b.memoryLimitMb(),pub,hid); }
    private static List<String> changed(AiCourseStudioDtos.SaveFullCodingProblemRequest b, AiCourseStudioDtos.SaveFullCodingProblemRequest p) { List<String> r=new ArrayList<>(); if(!b.title().equals(p.title()))r.add("title"); if(!b.promptMarkdown().equals(p.promptMarkdown()))r.add("problemStatement"); if(!b.starterCode().equals(p.starterCode()))r.add("starterCode"); if(!b.referenceSolutionCode().equals(p.referenceSolutionCode()))r.add("referenceSolution"); if(!b.publicTestCases().equals(p.publicTestCases()))r.add("publicTestCases"); if(!b.hiddenTestCases().equals(p.hiddenTestCases()))r.add("hiddenTestCases"); return r; }
}
