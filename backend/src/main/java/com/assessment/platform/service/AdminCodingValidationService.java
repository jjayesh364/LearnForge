package com.assessment.platform.service;

import com.assessment.platform.ai.AiProposalValidator;
import com.assessment.platform.audit.AuditAction;
import com.assessment.platform.audit.AuditService;
import com.assessment.platform.dto.AiCourseStudioDtos;
import com.assessment.platform.execution.CodeExecutionException;
import com.assessment.platform.execution.CodeExecutionModels;
import com.assessment.platform.execution.CodeExecutionProvider;
import com.assessment.platform.exception.InvalidOperationException;
import com.assessment.platform.exception.ResourceNotFoundException;
import com.assessment.platform.repository.AiCourseStudioJdbcRepository;
import com.assessment.platform.repository.CodingAssessmentRepairJdbcRepository;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Coordinates isolated Java 21 execution-worker validation for Admin draft coding problems.
 * Never compiles or runs Java code inside Spring Boot; all compilation and test execution
 * happens inside hardened execution-worker Docker sandboxes via coding_submissions + execution_jobs.
 */
@Service
public class AdminCodingValidationService {

    private static final Logger log = LoggerFactory.getLogger(AdminCodingValidationService.class);
    public static final int DEFAULT_QUEUE_TIMEOUT_SECONDS = 45;
    public static final int DEFAULT_STALE_LEASE_GRACE_SECONDS = 15;
    public static final int MAX_AUTO_REPAIR_ATTEMPTS = 2;

    private final AiCourseStudioJdbcRepository repository;
    private final AuditService auditService;
    private final int queueTimeoutSeconds;
    private final int staleLeaseGraceSeconds;
    private final CodingAssessmentRepairJdbcRepository repairRepository;
    private CodingAssessmentRepairService repairService;
    private CodeExecutionProvider codeExecutionProvider;

    public AdminCodingValidationService(
            AiCourseStudioJdbcRepository repository,
            AuditService auditService) {
        this(repository, auditService, DEFAULT_QUEUE_TIMEOUT_SECONDS, DEFAULT_STALE_LEASE_GRACE_SECONDS, null);
    }

    public AdminCodingValidationService(
            AiCourseStudioJdbcRepository repository,
            AuditService auditService,
            @Value("${app.coding.validation-queue-timeout-seconds:" + DEFAULT_QUEUE_TIMEOUT_SECONDS + "}") int queueTimeoutSeconds,
            @Value("${app.coding.validation-stale-lease-grace-seconds:" + DEFAULT_STALE_LEASE_GRACE_SECONDS + "}") int staleLeaseGraceSeconds) {
        this(repository, auditService, queueTimeoutSeconds, staleLeaseGraceSeconds, null);
    }

    @Autowired
    public AdminCodingValidationService(AiCourseStudioJdbcRepository repository, AuditService auditService,
            @Value("${app.coding.validation-queue-timeout-seconds:" + DEFAULT_QUEUE_TIMEOUT_SECONDS + "}") int queueTimeoutSeconds,
            @Value("${app.coding.validation-stale-lease-grace-seconds:" + DEFAULT_STALE_LEASE_GRACE_SECONDS + "}") int staleLeaseGraceSeconds,
            CodingAssessmentRepairJdbcRepository repairRepository) {
        this.repository = repository;
        this.auditService = auditService;
        this.queueTimeoutSeconds = Math.max(1, queueTimeoutSeconds);
        this.staleLeaseGraceSeconds = Math.max(1, staleLeaseGraceSeconds);
        this.repairRepository = repairRepository;
    }

    @Autowired(required = false)
    public void setRepairService(@org.springframework.context.annotation.Lazy CodingAssessmentRepairService repairService) {
        this.repairService = repairService;
    }

    @Autowired(required = false)
    public void setCodeExecutionProvider(CodeExecutionProvider codeExecutionProvider) {
        this.codeExecutionProvider = codeExecutionProvider;
    }

    @Transactional
    public AiCourseStudioDtos.CodingValidationStatusResponse enqueueValidation(
            UUID problemId,
            UUID adminUserId,
            String ipAddress) {
        AiCourseStudioJdbcRepository.ValidationProblemSnapshot snap = repository.findValidationSnapshot(problemId)
                .orElseThrow(() -> new ResourceNotFoundException("Coding problem not found."));
        if (!"DRAFT".equals(snap.versionStatus())) {
            throw new InvalidOperationException("Only DRAFT course versions can run coding problem validation.");
        }

        String configError = validateProblemInputsForWorker(snap);
        if (configError != null) {
            repository.updateCodingProblemValidationOutcome(problemId, "INVALID", configError);
            return buildStatusResponse(problemId);
        }

        if (codeExecutionProvider != null && codeExecutionProvider.isEnabled()) {
            return validateWithOnlineCompiler(problemId, adminUserId, ipAddress, snap);
        }

        if (repository.findInflightAdminValidationSubmission(problemId).isPresent()) {
            AiCourseStudioDtos.CodingValidationStatusResponse current = syncAndGetValidationStatus(problemId, adminUserId);
            // Fresh in-flight job: return current status without creating duplicate jobs.
            if ("QUEUED".equals(current.validationStatus()) && !current.workerUnavailable()) {
                return current;
            }
            // Stale / timed-out / worker-unavailable job: cancel it atomically before enqueueing one replacement run.
            if (repository.findInflightAdminValidationSubmission(problemId).isPresent()) {
                repository.supersedeStaleInflightValidation(problemId);
            }
        }

        UUID starterSubId = repository.enqueueAdminValidationRun(
                problemId, adminUserId, snap.starterCode(), "STARTER_COMPILE");
        bindRevision(problemId, starterSubId);
        auditService.recordEvent(
                adminUserId,
                AuditAction.CODING_VALIDATION_QUEUED,
                "CODING_PROBLEM",
                problemId.toString(),
                Map.of("stage", "STARTER_COMPILE", "submissionId", starterSubId.toString()),
                ipAddress);
        return buildStatusResponse(problemId);
    }

    @Transactional
    public AiCourseStudioDtos.CodingValidationStatusResponse syncAndGetValidationStatus(
            UUID problemId,
            UUID adminUserId) {
        AiCourseStudioJdbcRepository.ValidationProblemSnapshot snap = repository.findValidationSnapshot(problemId)
                .orElseThrow(() -> new ResourceNotFoundException("Coding problem not found."));

        boolean recoveringTimedOutWorker = AiCourseStudioJdbcRepository.isWorkerUnavailableSummary(
                snap.validationStatus(), snap.lastValidationSummary());

        if ("QUEUED".equals(snap.validationStatus()) || recoveringTimedOutWorker) {
            if ("STARTER_COMPILE".equals(snap.validationStage()) && snap.starterValidationSubmissionId() != null) {
                syncStarterStage(problemId, adminUserId, snap, recoveringTimedOutWorker);
            } else if ("REFERENCE_SOLUTION".equals(snap.validationStage()) && snap.lastValidationSubmissionId() != null) {
                syncReferenceStage(problemId, adminUserId, snap, recoveringTimedOutWorker);
            }
        }
        return buildStatusResponse(problemId);
    }

    private void syncStarterStage(
            UUID problemId,
            UUID adminUserId,
            AiCourseStudioJdbcRepository.ValidationProblemSnapshot snap,
            boolean recoveringTimedOutWorker) {
        repository.findValidationSubmissionStatus(snap.starterValidationSubmissionId()).ifPresent(sub -> {
            if (!isSubmissionCurrent(problemId, sub.id())) {
                log.debug("Ignoring stale starter validation submission {} for problem {}", sub.id(), problemId);
                return;
            }
            if (isTerminalSubmissionStatus(sub.status())) {
                if (isStarterCompileFailure(sub.status())) {
                    String reason = "Starter code failed Java 21 compilation in worker (" + sub.status() + ")"
                            + (sub.compilerOutput() != null && !sub.compilerOutput().isBlank()
                                    ? ": " + truncate(sub.compilerOutput(), 400)
                                    : ".");
                    repository.updateCodingProblemValidationOutcome(problemId, "INVALID", reason);
                    updateRevision(sub.id(), "INVALID");
                } else if (snap.referenceSolutionCode() == null || snap.referenceSolutionCode().isBlank()) {
                    repository.updateCodingProblemValidationOutcome(
                            problemId, "INVALID", "Reference solution code is required for full validation.");
                    updateRevision(sub.id(), "INVALID");
                } else if (repository.findInflightAdminValidationSubmission(problemId).isEmpty()) {
                    UUID referenceSubmissionId = repository.enqueueAdminValidationRun(
                            problemId, adminUserId, snap.referenceSolutionCode(), "REFERENCE_SOLUTION");
                    bindRevision(problemId, referenceSubmissionId);
                }
                return;
            }
            handleInflightProgressOrStaleTimeout(problemId, sub, "starter code compilation check", recoveringTimedOutWorker);
        });
    }

    private void syncReferenceStage(
            UUID problemId,
            UUID adminUserId,
            AiCourseStudioJdbcRepository.ValidationProblemSnapshot snap,
            boolean recoveringTimedOutWorker) {
        repository.findValidationSubmissionStatus(snap.lastValidationSubmissionId()).ifPresent(sub -> {
            if (!isSubmissionCurrent(problemId, sub.id())) {
                log.debug("Ignoring stale reference validation submission {} for problem {}", sub.id(), problemId);
                return;
            }
            if (isTerminalSubmissionStatus(sub.status())) {
                if ("PASSED".equals(sub.status()) && sub.totalCount() > 0 && sub.passedCount() == sub.totalCount()) {
                    String msg = "Starter compiled cleanly and reference solution passed "
                            + sub.passedCount() + "/" + sub.totalCount()
                            + " public and hidden test cases in isolated Java 21 worker.";
                    repository.updateCodingProblemValidationOutcome(problemId, "VALID", msg);
                    updateRevision(sub.id(), "VALID");
                    auditService.recordEvent(
                            adminUserId,
                            AuditAction.CODING_VALIDATION_COMPLETED,
                            "CODING_PROBLEM",
                            problemId.toString(),
                            Map.of("validationStatus", "VALID", "passedCount", sub.passedCount(), "totalCount", sub.totalCount()),
                            null);
                } else {
                    String msg = "Reference solution failed Java 21 worker validation ("
                            + sub.status() + ", passed " + sub.passedCount() + "/" + sub.totalCount() + ")"
                            + (sub.compilerOutput() != null && !sub.compilerOutput().isBlank()
                                    ? ": " + truncate(sub.compilerOutput(), 400)
                                    : ".");
                    repository.updateCodingProblemValidationOutcome(problemId, "INVALID", msg);
                    updateRevision(sub.id(), "INVALID");
                    auditService.recordEvent(
                            adminUserId,
                            AuditAction.CODING_VALIDATION_COMPLETED,
                            "CODING_PROBLEM",
                            problemId.toString(),
                            Map.of("validationStatus", "INVALID", "submissionStatus", sub.status()),
                            null);
                    triggerBoundedAutoRepairIfEligible(problemId, adminUserId, msg);
                }
                return;
            }
            handleInflightProgressOrStaleTimeout(
                    problemId, sub, "reference solution against public and hidden test cases", recoveringTimedOutWorker);
        });
    }

    private void triggerBoundedAutoRepairIfEligible(UUID problemId, UUID adminUserId, String failureSummary) {
        if (repairService == null || repairRepository == null || adminUserId == null) {
            return;
        }
        try {
            if (repairRepository.hasPendingProposal(problemId)) {
                return;
            }
            // Prefer deterministic independent-oracle correction first (does not consume AI retries)
            var oracleProposal = repairService.proposeOracleCorrection(problemId, adminUserId, null);
            if (oracleProposal.isPresent()) {
                return;
            }
            if (repairRepository.countAiRepairProposals(problemId) >= MAX_AUTO_REPAIR_ATTEMPTS) {
                repository.updateCodingProblemValidationOutcome(
                        problemId,
                        "INVALID",
                        truncate(failureSummary + " Automatic AI repair limit reached (" + MAX_AUTO_REPAIR_ATTEMPTS + " attempts); manual review required.", 1000));
                return;
            }
            String oracleDiag = "";
            var detailOpt = repository.findReviewCodingProblem(problemId);
            if (detailOpt.isPresent()) {
                var d = detailOpt.get();
                List<CodingAssessmentQualityService.TestCaseInput> cases = new java.util.ArrayList<>();
                d.publicTestCases().forEach(c -> cases.add(new CodingAssessmentQualityService.TestCaseInput(true, c.inputData(), c.expectedOutput(), c.weight())));
                d.hiddenTestCases().forEach(c -> cases.add(new CodingAssessmentQualityService.TestCaseInput(false, c.inputData(), c.expectedOutput(), c.weight())));
                var spec = CodingProblemSpecification.inferAndValidate(d.title(), d.promptMarkdown(), d.inputFormat(), d.outputFormat(), d.constraintsText());
                var oracle = CodingProblemOracleEngine.verifyProblem(spec, d.title(), d.promptMarkdown(), d.outputFormat(), cases);
                if (!oracle.passed()) {
                    oracleDiag = " Independent oracle errors: " + truncate(String.join("; ", oracle.errors()), 260);
                }
            }
            repairService.generate(
                    problemId,
                    new AiCourseStudioDtos.CreateCodingRepairProposalRequest(
                            "ENTIRE_ASSESSMENT",
                            "Automated post-validation repair: " + truncate(failureSummary, 240)
                                    + oracleDiag
                                    + ". Trace referenceSolutionCode against all public/hidden inputs and fix any incorrect expected outputs or reference solution logic."),
                    adminUserId,
                    null);
        } catch (RuntimeException ex) {
            log.warn("Bounded auto-repair proposal generation skipped for problemId={}: {}", problemId, ex.getMessage());
        }
    }

    private void handleInflightProgressOrStaleTimeout(
            UUID problemId,
            AiCourseStudioJdbcRepository.SubmissionStatusSnapshot sub,
            String stageLabel,
            boolean recoveringTimedOutWorker) {
        AiCourseStudioJdbcRepository.ValidationJobSnapshot job =
                repository.findValidationExecutionJob(sub.id()).orElse(null);

        if ("COMPILING".equals(sub.status()) || "RUNNING".equals(sub.status())) {
            updateRevision(sub.id(), "RUNNING");
            if (isLeaseExpiredPastGrace(job)) {
                repository.updateCodingProblemValidationOutcome(
                        problemId,
                        "INVALID",
                        "Java 21 worker lease expired without completion while running " + stageLabel
                                + ". Verify execution-worker is healthy and retry validation.");
                updateRevision(sub.id(), "INVALID");
                return;
            }
            String activeMsg = "Running " + stageLabel + " in isolated Java 21 worker (" + sub.status() + ")...";
            repository.updateCodingProblemValidationProgress(problemId, activeMsg);
            return;
        }

        // Still QUEUED in coding_submissions
        if (job != null && "DEAD_LETTER".equals(job.status())) {
            repository.updateCodingProblemValidationOutcome(
                    problemId,
                    "INVALID",
                    "Java 21 execution worker dead-lettered validation job ("
                            + (job.lastErrorCode() != null ? job.lastErrorCode() : "DEAD_LETTER")
                            + "). Retry validation.");
            updateRevision(sub.id(), "INVALID");
            return;
        }
        if (job != null && "CANCELLED".equals(job.status())) {
            repository.updateCodingProblemValidationOutcome(
                    problemId,
                    "INVALID",
                    "Java 21 validation job was cancelled before execution. Retry validation.");
            updateRevision(sub.id(), "INVALID");
            return;
        }
        if (!recoveringTimedOutWorker && isPendingQueueTimedOut(job)) {
            long waitedSec = Math.max(queueTimeoutSeconds, Duration.between(job.createdAt(), nowOrCreated(job)).getSeconds());
            repository.updateCodingProblemValidationOutcome(
                    problemId,
                    "INVALID",
                    "Java 21 execution worker unavailable: job waited " + waitedSec
                            + "s in queue without being claimed. Verify execution-worker is running and retry validation.");
            updateRevision(sub.id(), "INVALID");
        }
    }

    private boolean isPendingQueueTimedOut(AiCourseStudioJdbcRepository.ValidationJobSnapshot job) {
        if (job == null || !"PENDING".equals(job.status()) || job.createdAt() == null) {
            return false;
        }
        Instant now = nowOrCreated(job);
        return !job.createdAt().plusSeconds(queueTimeoutSeconds).isAfter(now);
    }

    private boolean isLeaseExpiredPastGrace(AiCourseStudioJdbcRepository.ValidationJobSnapshot job) {
        if (job == null || !"LEASED".equals(job.status()) || job.lockedUntil() == null) {
            return false;
        }
        Instant now = nowOrCreated(job);
        return job.lockedUntil().plusSeconds(staleLeaseGraceSeconds).isBefore(now);
    }

    private static Instant nowOrCreated(AiCourseStudioJdbcRepository.ValidationJobSnapshot job) {
        return job.dbNow() != null ? job.dbNow() : Instant.now();
    }

    private AiCourseStudioDtos.CodingValidationStatusResponse validateWithOnlineCompiler(
            UUID problemId,
            UUID adminUserId,
            String ipAddress,
            AiCourseStudioJdbcRepository.ValidationProblemSnapshot snap) {
        int timeLimit = 10;
        try {
            CodeExecutionModels.CodeRunResult starterRun = codeExecutionProvider.runSync(
                    new CodeExecutionModels.CodeRunRequest(snap.starterCode(), "", timeLimit));
            if ("COMPILATION_ERROR".equals(starterRun.status())) {
                String reason = "Starter code failed Java 25 compilation"
                        + (starterRun.stderr() != null && !starterRun.stderr().isBlank()
                                ? ": " + truncate(starterRun.stderr(), 400)
                                : ".");
                repository.updateCodingProblemValidationOutcome(problemId, "INVALID", reason);
                return buildStatusResponse(problemId);
            }

            List<AiCourseStudioDtos.ReviewStudioCodingCaseDto> allCases = repository.listCodingTestCases(problemId);
            List<CodeExecutionModels.TestCaseInput> inputs = new ArrayList<>(allCases.size());
            for (AiCourseStudioDtos.ReviewStudioCodingCaseDto tc : allCases) {
                inputs.add(new CodeExecutionModels.TestCaseInput(
                        (tc.isPublic() ? "Public Case " : "Hidden Case ") + tc.caseOrder(),
                        tc.inputData(),
                        tc.expectedOutput(),
                        !tc.isPublic()));
            }
            CodeExecutionModels.TestSuiteRunResult refResult = codeExecutionProvider.runTests(
                    new CodeExecutionModels.TestSuiteRunRequest(snap.referenceSolutionCode(), inputs, timeLimit));
            boolean allPassed = !"COMPILATION_ERROR".equals(refResult.status())
                    && !refResult.verdicts().isEmpty()
                    && refResult.verdicts().stream().allMatch(CodeExecutionModels.TestCaseVerdict::passed);
            if (allPassed) {
                repository.updateCodingProblemValidationOutcome(
                        problemId,
                        "VALID",
                        "Starter compiled cleanly and reference solution passed " + refResult.verdicts().size()
                                + "/" + refResult.verdicts().size() + " public and hidden test cases (Java 25).");
            } else {
                long passedCnt = refResult.verdicts().stream().filter(CodeExecutionModels.TestCaseVerdict::passed).count();
                String reason = "COMPILATION_ERROR".equals(refResult.status())
                        ? "Reference solution failed Java 25 compilation"
                                + (refResult.compilerOutput() != null && !refResult.compilerOutput().isBlank()
                                        ? ": " + truncate(refResult.compilerOutput(), 400)
                                        : ".")
                        : "Reference solution passed " + passedCnt + "/" + allCases.size() + " test cases.";
                repository.updateCodingProblemValidationOutcome(problemId, "INVALID", reason);
            }
            auditService.recordEvent(
                    adminUserId,
                    AuditAction.CODING_VALIDATION_QUEUED,
                    "CODING_PROBLEM",
                    problemId.toString(),
                    Map.of("provider", "onlinecompiler", "status", allPassed ? "VALID" : "INVALID"),
                    ipAddress);
        } catch (CodeExecutionException ex) {
            repository.updateCodingProblemValidationOutcome(
                    problemId,
                    "INVALID",
                    "Java 25 execution provider unavailable: " + ex.getMessage());
        }
        return buildStatusResponse(problemId);
    }

    public void tryAutoEnqueue(UUID problemId, UUID adminUserId) {
        try {
            enqueueValidation(problemId, adminUserId, null);
        } catch (RuntimeException ex) {
            // Keep UNVALIDATED/INVALID summary persisted cleanly without aborting AI draft save.
            log.warn("Auto-enqueue coding validation failed for problemId={}", problemId, ex);
        }
    }

    private AiCourseStudioDtos.CodingValidationStatusResponse buildStatusResponse(UUID problemId) {
        AiCourseStudioJdbcRepository.ValidationProblemSnapshot latest = repository.findValidationSnapshot(problemId)
                .orElseThrow(() -> new ResourceNotFoundException("Coding problem not found."));
        UUID subId = latest.lastValidationSubmissionId() != null
                ? latest.lastValidationSubmissionId()
                : latest.starterValidationSubmissionId();
        AiCourseStudioJdbcRepository.SubmissionStatusSnapshot sub = subId == null
                ? null
                : repository.findValidationSubmissionStatus(subId).orElse(null);
        AiCourseStudioJdbcRepository.ValidationJobSnapshot job = subId == null
                ? null
                : repository.findValidationExecutionJob(subId).orElse(null);
        List<AiCourseStudioDtos.ReviewStudioCodingValidationCaseResultDto> caseResults = subId == null
                ? List.of()
                : repository.listValidationCaseResults(subId);
        boolean workerUnavailable = AiCourseStudioJdbcRepository.isWorkerUnavailableSummary(
                latest.validationStatus(), latest.lastValidationSummary());

        return new AiCourseStudioDtos.CodingValidationStatusResponse(
                problemId,
                latest.validationStatus(),
                latest.validationStage(),
                latest.lastValidationSummary(),
                latest.lastValidatedAt(),
                sub != null ? sub.status() : null,
                sub != null ? sub.compilerOutput() : null,
                sub != null ? sub.passedCount() : null,
                sub != null ? sub.totalCount() : null,
                caseResults,
                job != null ? job.status() : null,
                workerUnavailable);
    }

    private static String validateProblemInputsForWorker(AiCourseStudioJdbcRepository.ValidationProblemSnapshot snap) {
        try {
            AiProposalValidator.validateJava21SingleFileCode(snap.starterCode(), "starterCode");
            AiProposalValidator.validateJava21SingleFileCode(snap.referenceSolutionCode(), "referenceSolutionCode");
        } catch (RuntimeException ex) {
            return ex.getMessage();
        }
        if (snap.publicCaseCount() <= 0) {
            return "Coding problem must include at least one public test case before validation.";
        }
        if (snap.hiddenCaseCount() <= 0) {
            return "Coding problem must include at least one hidden test case before validation.";
        }
        return null;
    }

    private static boolean isStarterCompileFailure(String status) {
        return "COMPILATION_ERROR".equals(status)
                || "SYSTEM_ERROR".equals(status)
                || "CANCELLED".equals(status)
                || "TIME_LIMIT_EXCEEDED".equals(status)
                || "MEMORY_LIMIT_EXCEEDED".equals(status)
                || "RUNTIME_ERROR".equals(status);
    }

    private static boolean isTerminalSubmissionStatus(String status) {
        return "PASSED".equals(status)
                || "FAILED".equals(status)
                || "COMPILATION_ERROR".equals(status)
                || "TIME_LIMIT_EXCEEDED".equals(status)
                || "MEMORY_LIMIT_EXCEEDED".equals(status)
                || "RUNTIME_ERROR".equals(status)
                || "CANCELLED".equals(status)
                || "SYSTEM_ERROR".equals(status);
    }

    private static String truncate(String raw, int max) {
        if (raw == null) return null;
        return raw.length() <= max ? raw : raw.substring(0, max);
    }

    private boolean isSubmissionCurrent(UUID problemId, UUID submissionId) {
        return repairRepository == null || repairRepository.isSubmissionCurrentForProblem(problemId, submissionId);
    }

    private void bindRevision(UUID problemId, UUID submissionId) {
        if (repairRepository != null) repairRepository.bindValidationSubmission(problemId, submissionId);
    }

    private void updateRevision(UUID submissionId, String status) {
        if (repairRepository != null) repairRepository.updateBoundRevision(submissionId, status);
    }
}
