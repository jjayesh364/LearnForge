package com.assessment.worker.execution;

import com.assessment.worker.docker.DockerLifecycleException;
import com.assessment.worker.docker.DockerLifecycleException.Reason;
import com.assessment.worker.docker.SandboxContainerLifecycle;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Duration;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * Coordinates the full Stage 4 sandbox job lifecycle for a claimed submission using one shared
 * {@link JobDeadline} per job:
 * <ol>
 *   <li>Validate input prior to allocating any container.</li>
 *   <li>Create exactly one {@link JobDeadline} (40s execution cutoff / 45s absolute deadline / 5s reserve).</li>
 *   <li>Create, start, and security-verify the ephemeral sandbox container.</li>
 *   <li>Prepare hardened workspace and compile {@code Main.java}.</li>
 *   <li>Execute test cases sequentially, stopping immediately on terminal timeout, cutoff, output overflow, or infra error.</li>
 *   <li>Always perform synchronous, bounded cleanup in {@code finally} and report {@link CleanupStatus} explicitly.</li>
 * </ol>
 */
public class SandboxJobOrchestrator {

    private static final Logger log = LoggerFactory.getLogger(SandboxJobOrchestrator.class);
    public static final int MAX_TEST_CASES = 25;

    private final SandboxContainerLifecycle containerLifecycle;
    private final SandboxWorkspaceService workspaceService;
    private final SandboxCompilationService compilationService;
    private final SandboxExecutionService executionService;
    private final Supplier<JobDeadline> deadlineFactory;

    public SandboxJobOrchestrator(
            SandboxContainerLifecycle containerLifecycle,
            SandboxWorkspaceService workspaceService,
            SandboxCompilationService compilationService,
            SandboxExecutionService executionService
    ) {
        this(
                containerLifecycle,
                workspaceService,
                compilationService,
                executionService,
                JobDeadline::startNow
        );
    }

    SandboxJobOrchestrator(
            SandboxContainerLifecycle containerLifecycle,
            SandboxWorkspaceService workspaceService,
            SandboxCompilationService compilationService,
            SandboxExecutionService executionService,
            Supplier<JobDeadline> deadlineFactory
    ) {
        this.containerLifecycle = Objects.requireNonNull(containerLifecycle, "containerLifecycle must not be null");
        this.workspaceService = Objects.requireNonNull(workspaceService, "workspaceService must not be null");
        this.compilationService = Objects.requireNonNull(compilationService, "compilationService must not be null");
        this.executionService = Objects.requireNonNull(executionService, "executionService must not be null");
        this.deadlineFactory = Objects.requireNonNull(deadlineFactory, "deadlineFactory must not be null");
    }

    public SandboxJobResult executeJob(SandboxJobRequest request) {
        return executeJob(request, null);
    }

    public SandboxJobResult executeJob(
            SandboxJobRequest request,
            Function<JobTestCase, SandboxExecutionService.OutputMatchEvaluator> evaluatorProvider
    ) {
        return executeJob(request, evaluatorProvider, null);
    }

    public SandboxJobResult executeJob(
            SandboxJobRequest request,
            Function<JobTestCase, SandboxExecutionService.OutputMatchEvaluator> evaluatorProvider,
            JobCancellationSignal cancellationSignal
    ) {
        String validationError = validateRequest(request);
        if (validationError != null) {
            return new SandboxJobResult(
                    request == null ? null : request.jobId(),
                    JobOutcome.INVALID_INPUT,
                    validationError,
                    null,
                    List.of(),
                    CleanupStatus.NOT_NEEDED,
                    ""
            );
        }

        if (cancellationSignal != null && cancellationSignal.isCancelled()) {
            return new SandboxJobResult(
                    request.jobId(),
                    JobOutcome.INFRASTRUCTURE_FAILURE,
                    "Job cancelled before sandbox container initialization.",
                    null,
                    List.of(),
                    CleanupStatus.NOT_NEEDED,
                    ""
            );
        }

        JobDeadline deadline = Objects.requireNonNull(
                deadlineFactory.get(),
                "deadlineFactory must return a non-null JobDeadline"
        );

        String containerId;
        try {
            containerId = containerLifecycle.create(request.jobId(), request.fencingToken(), deadline);
        } catch (DockerLifecycleException ex) {
            log.warn("Container creation failed for job {}: reason={}, recovery={}, msg={}",
                    request.jobId(), ex.getReason(), ex.getCreateRecoveryStatus(), ex.getMessage());
            CleanupOutcome createCleanup = mapCreateFailureCleanup(ex);
            return new SandboxJobResult(
                    request.jobId(),
                    JobOutcome.CONTAINER_INIT_FAILED,
                    "Sandbox container initialization failed.",
                    null,
                    List.of(),
                    createCleanup.status(),
                    createCleanup.failureMessage()
            );
        } catch (RuntimeException ex) {
            log.warn("Container creation failed for job {}: {}", request.jobId(), ex.getMessage());
            return new SandboxJobResult(
                    request.jobId(),
                    JobOutcome.CONTAINER_INIT_FAILED,
                    "Sandbox container initialization failed.",
                    null,
                    List.of(),
                    CleanupStatus.CLEANUP_PENDING_OR_UNKNOWN,
                    ""
            );
        }

        CleanupCoordinator cleanupCoordinator = new CleanupCoordinator(containerLifecycle, containerId, deadline);
        CompilationResult compilationResult = null;
        List<TestCaseResult> testResults = new ArrayList<>();
        JobOutcome outcome = JobOutcome.INFRASTRUCTURE_FAILURE;
        String statusMessage = "Job failed due to an internal execution error.";
        boolean executionAttempted = false;
        AutoCloseable cancelReg = cancellationSignal == null
                ? null
                : cancellationSignal.register(cleanupCoordinator::triggerImmediateCleanup);

        try {
            if (cancellationSignal != null && cancellationSignal.isCancelled()) {
                return finalizeResult(
                        request.jobId(), JobOutcome.INFRASTRUCTURE_FAILURE,
                        "Job cancelled before container start.", null, testResults,
                        cleanupCoordinator, true, false
                );
            }
            try {
                containerLifecycle.start(containerId, deadline);
                containerLifecycle.inspectAndVerify(containerId, request.jobId(), request.fencingToken(), deadline);
            } catch (RuntimeException ex) {
                log.warn("Container start/inspect failed for job {} ({}): {}",
                        request.jobId(), containerId, ex.getMessage());
                outcome = JobOutcome.CONTAINER_INIT_FAILED;
                statusMessage = "Sandbox container initialization failed.";
                return finalizeResult(
                        request.jobId(), outcome, statusMessage, null, testResults,
                        cleanupCoordinator, true, false
                );
            }

            if (cancellationSignal != null && cancellationSignal.isCancelled()) {
                return finalizeResult(
                        request.jobId(), JobOutcome.INFRASTRUCTURE_FAILURE,
                        "Job cancelled before workspace setup.", null, testResults,
                        cleanupCoordinator, true, false
                );
            }

            try {
                workspaceService.prepareWorkspace(
                        containerId,
                        request.mainJavaSource(),
                        deadline,
                        cleanupCoordinator::triggerImmediateCleanup
                );
            } catch (DockerLifecycleException ex) {
                log.warn("Workspace setup failed for job {} ({}): reason={}, msg={}",
                        request.jobId(), containerId, ex.getReason(), ex.getMessage());
                outcome = ex.getReason() == Reason.DOCKER_UNAVAILABLE
                        ? JobOutcome.INFRASTRUCTURE_FAILURE
                        : JobOutcome.WORKSPACE_FAILED;
                statusMessage = ex.getReason() == Reason.LIFECYCLE_TIMEOUT
                        ? "Workspace preparation timed out."
                        : "Sandbox workspace preparation failed.";
                return finalizeResult(
                        request.jobId(), outcome, statusMessage, null, testResults,
                        cleanupCoordinator, true, false
                );
            } catch (RuntimeException ex) {
                log.warn("Unexpected workspace failure for job {} ({}): {}",
                        request.jobId(), containerId, ex.getMessage());
                outcome = JobOutcome.INFRASTRUCTURE_FAILURE;
                statusMessage = "Sandbox workspace preparation failed due to an infrastructure error.";
                return finalizeResult(
                        request.jobId(), outcome, statusMessage, null, testResults,
                        cleanupCoordinator, true, false
                );
            }

            if (cancellationSignal != null && cancellationSignal.isCancelled()) {
                return finalizeResult(
                        request.jobId(), JobOutcome.INFRASTRUCTURE_FAILURE,
                        "Job cancelled before compilation.", null, testResults,
                        cleanupCoordinator, true, false
                );
            }

            try {
                compilationResult = cancellationSignal == null
                        ? compilationService.compile(
                                containerId,
                                deadline,
                                cleanupCoordinator::triggerImmediateCleanup
                        )
                        : compilationService.compile(
                                containerId,
                                deadline,
                                cleanupCoordinator::triggerImmediateCleanup,
                                cancellationSignal
                        );
            } catch (RuntimeException ex) {
                log.warn("Compilation threw infrastructure exception for job {} ({}): {}",
                        request.jobId(), containerId, ex.getMessage());
                outcome = JobOutcome.INFRASTRUCTURE_FAILURE;
                statusMessage = "Compilation failed due to an infrastructure error.";
                return finalizeResult(
                        request.jobId(), outcome, statusMessage, null, testResults,
                        cleanupCoordinator, true, false
                );
            }

            if (cancellationSignal != null && cancellationSignal.isCancelled()) {
                return finalizeResult(
                        request.jobId(), JobOutcome.INFRASTRUCTURE_FAILURE,
                        "Job cancelled during compilation.", compilationResult, testResults,
                        cleanupCoordinator, true, false
                );
            }

            if (compilationResult.outcome() == CompilationOutcome.SYSTEM_ERROR) {
                outcome = JobOutcome.INFRASTRUCTURE_FAILURE;
                statusMessage = "Compilation failed due to an internal execution environment error.";
                return finalizeResult(
                        request.jobId(), outcome, statusMessage, compilationResult, testResults,
                        cleanupCoordinator, true, false
                );
            }
            if (!compilationResult.isSuccess()) {
                outcome = JobOutcome.COMPILATION_FAILED;
                statusMessage = "Compilation failed with outcome " + compilationResult.outcome() + ".";
                return finalizeResult(
                        request.jobId(), outcome, statusMessage, compilationResult, testResults,
                        cleanupCoordinator, false, false
                );
            }

            executionAttempted = true;
            ExecutionLoopSummary execSummary = runTestCasesSequentially(
                    containerId, request.testCases(), deadline, cleanupCoordinator, testResults, evaluatorProvider, cancellationSignal
            );
            outcome = execSummary.outcome();
            statusMessage = execSummary.statusMessage();
            boolean urgentCleanup = outcome != JobOutcome.COMPLETED
                    || cleanupCoordinator.wasImmediateCleanupTriggered()
                    || (cancellationSignal != null && cancellationSignal.isCancelled());
            return finalizeResult(
                    request.jobId(), outcome, statusMessage, compilationResult, testResults,
                    cleanupCoordinator, urgentCleanup, true
            );
        } catch (RuntimeException ex) {
            log.error("Unhandled orchestrator error for job {} ({}): {}",
                    request.jobId(), containerId, ex.getMessage());
            return finalizeResult(
                    request.jobId(),
                    JobOutcome.INFRASTRUCTURE_FAILURE,
                    "Execution failed due to an internal execution environment error.",
                    compilationResult,
                    testResults,
                    cleanupCoordinator,
                    true,
                    executionAttempted
            );
        } finally {
            if (cancelReg != null) {
                try {
                    cancelReg.close();
                } catch (Exception ignored) {
                    // Best-effort unregister
                }
            }
        }
    }

    private ExecutionLoopSummary runTestCasesSequentially(
            String containerId,
            List<JobTestCase> testCases,
            JobDeadline deadline,
            CleanupCoordinator cleanupCoordinator,
            List<TestCaseResult> testResults,
            Function<JobTestCase, SandboxExecutionService.OutputMatchEvaluator> evaluatorProvider,
            JobCancellationSignal cancellationSignal
    ) {
        for (JobTestCase tc : testCases) {
            if (cancellationSignal != null && cancellationSignal.isCancelled()) {
                cleanupCoordinator.triggerImmediateCleanup();
                return new ExecutionLoopSummary(
                        JobOutcome.INFRASTRUCTURE_FAILURE,
                        "Job cancelled during execution."
                );
            }

            Duration requestedTimeout = tc.timeout() == null ? JobDeadline.DEFAULT_TEST_TIMEOUT : tc.timeout();
            if (deadline.capToExecutionBudget(requestedTimeout).isZero()) {
                cleanupCoordinator.triggerImmediateCleanup();
                return new ExecutionLoopSummary(
                        JobOutcome.TERMINATED_ON_JOB_CUTOFF,
                        "Execution stopped: 40-second cumulative execution cutoff reached."
                );
            }

            ExecutionResult execResult;
            try {
                byte[] stdin = tc.stdinLength() == 0 ? null : tc.stdinBytes();
                SandboxExecutionService.OutputMatchEvaluator evaluator =
                        evaluatorProvider != null ? evaluatorProvider.apply(tc) : null;
                if (cancellationSignal == null) {
                    execResult = evaluator != null
                            ? executionService.execute(
                                    containerId,
                                    deadline,
                                    stdin,
                                    requestedTimeout,
                                    evaluator,
                                    cleanupCoordinator::triggerImmediateCleanup
                            )
                            : executionService.execute(
                                    containerId,
                                    deadline,
                                    stdin,
                                    requestedTimeout,
                                    cleanupCoordinator::triggerImmediateCleanup
                            );
                } else {
                    execResult = executionService.execute(
                            containerId,
                            deadline,
                            stdin,
                            requestedTimeout,
                            evaluator,
                            cleanupCoordinator::triggerImmediateCleanup,
                            cancellationSignal
                    );
                }
            } catch (RuntimeException ex) {
                log.warn("Test {} threw infrastructure exception in container {}: {}",
                        tc.testCaseId(), containerId, ex.getMessage());
                cleanupCoordinator.triggerImmediateCleanup();
                return new ExecutionLoopSummary(
                        JobOutcome.INFRASTRUCTURE_FAILURE,
                        "Execution failed due to an internal execution environment error."
                );
            }

            if (cancellationSignal != null && cancellationSignal.isCancelled()) {
                cleanupCoordinator.triggerImmediateCleanup();
                return new ExecutionLoopSummary(
                        JobOutcome.INFRASTRUCTURE_FAILURE,
                        "Job cancelled during execution."
                );
            }

            testResults.add(new TestCaseResult(tc.testCaseId(), execResult));

            switch (execResult.outcome()) {
                case EXECUTION_SUCCESS, RUNTIME_ERROR -> {
                    // Container remains healthy; proceed sequentially to the next test case.
                }
                case MEMORY_LIMIT_EXCEEDED -> {
                    // Student-caused cgroup OOM kill (exit 137) terminates the container so subsequent tests cannot run.
                    if (execResult.exitCode() == 137) {
                        cleanupCoordinator.triggerImmediateCleanup();
                        return new ExecutionLoopSummary(
                                JobOutcome.TERMINATED_ON_MEMORY_LIMIT,
                                "Execution stopped: container memory limit exceeded."
                        );
                    }
                }
                case TIME_LIMIT_EXCEEDED -> {
                    boolean jobCutoff = execResult.statusMessage().contains("cutoff reached")
                            || deadline.remainingExecutionBudget().toMillis() <= 0L;
                    cleanupCoordinator.triggerImmediateCleanup();
                    return jobCutoff
                            ? new ExecutionLoopSummary(
                                    JobOutcome.TERMINATED_ON_JOB_CUTOFF,
                                    "Execution stopped: 40-second cumulative execution cutoff reached.")
                            : new ExecutionLoopSummary(
                                    JobOutcome.TERMINATED_ON_TEST_TIMEOUT,
                                    "Execution stopped on per-test timeout.");
                }
                case OUTPUT_LIMIT_EXCEEDED -> {
                    cleanupCoordinator.triggerImmediateCleanup();
                    return new ExecutionLoopSummary(
                            JobOutcome.TERMINATED_ON_OUTPUT_LIMIT,
                            "Execution stopped: output limit exceeded.");
                }
                case SYSTEM_ERROR -> {
                    cleanupCoordinator.triggerImmediateCleanup();
                    return new ExecutionLoopSummary(
                            JobOutcome.INFRASTRUCTURE_FAILURE,
                            "Execution failed due to an internal execution environment error.");
                }
            }
        }
        return new ExecutionLoopSummary(JobOutcome.COMPLETED, "Job execution completed.");
    }

    private SandboxJobResult finalizeResult(
            java.util.UUID jobId,
            JobOutcome candidateOutcome,
            String candidateMessage,
            CompilationResult compilationResult,
            List<TestCaseResult> testResults,
            CleanupCoordinator cleanupCoordinator,
            boolean urgentCleanup,
            boolean executionAttempted
    ) {
        CleanupOutcome cleanup = cleanupCoordinator.ensureCleanedUp(urgentCleanup);
        if (executionAttempted
                && (cleanup.status() == CleanupStatus.CLEANUP_SUCCEEDED || cleanup.status() == CleanupStatus.NOT_NEEDED)) {
            executionService.forgetContainer(cleanupCoordinator.containerId);
        }
        JobOutcome finalOutcome = candidateOutcome;
        String finalMessage = candidateMessage;

        if (cleanup.status() == CleanupStatus.CLEANUP_FAILED
                && candidateOutcome != JobOutcome.CONTAINER_INIT_FAILED
                && candidateOutcome != JobOutcome.WORKSPACE_FAILED
                && candidateOutcome != JobOutcome.INFRASTRUCTURE_FAILURE) {
            finalOutcome = JobOutcome.CLEANUP_FAILED;
            finalMessage = "Sandbox cleanup failed: " + cleanup.failureMessage();
        }

        return new SandboxJobResult(
                jobId,
                finalOutcome,
                finalMessage,
                compilationResult,
                testResults,
                cleanup.status(),
                cleanup.failureMessage()
        );
    }

    static String validateRequest(SandboxJobRequest request) {
        if (request == null) {
            return "Job request must not be null.";
        }
        if (request.jobId() == null) {
            return "jobId must not be null.";
        }
        if (request.fencingToken() == null || request.fencingToken() < 1L) {
            return "fencingToken must be positive.";
        }
        try {
            SandboxWorkspaceService.validateSource(request.mainJavaSource());
        } catch (IllegalArgumentException ex) {
            return ex.getMessage();
        }
        List<JobTestCase> cases = request.testCases();
        if (cases == null || cases.isEmpty()) {
            return "At least one test case is required.";
        }
        if (cases.size() > MAX_TEST_CASES) {
            return "Too many test cases: " + cases.size();
        }
        Set<String> seenIds = new HashSet<>();
        long totalStdinBytes = 0L;
        for (JobTestCase tc : cases) {
            if (tc == null) {
                return "Test case entry must not be null.";
            }
            if (tc.testCaseId() == null || tc.testCaseId().isBlank()) {
                return "Test case ID must not be blank.";
            }
            if (tc.testCaseId().length() > JobTestCase.MAX_TEST_CASE_ID_LENGTH) {
                return "Test case ID exceeds " + JobTestCase.MAX_TEST_CASE_ID_LENGTH + " characters.";
            }
            if (!seenIds.add(tc.testCaseId())) {
                return "Duplicate test case ID: " + tc.testCaseId();
            }
            int stdinLength = tc.stdinLength();
            if (stdinLength > JobTestCase.MAX_STDIN_BYTES_PER_TEST) {
                return "Test case stdin exceeds " + JobTestCase.MAX_STDIN_BYTES_PER_TEST + " bytes.";
            }
            totalStdinBytes += stdinLength;
            if (totalStdinBytes > JobTestCase.MAX_TOTAL_STDIN_BYTES_PER_JOB) {
                return "Total job stdin exceeds " + JobTestCase.MAX_TOTAL_STDIN_BYTES_PER_JOB + " bytes.";
            }
            Duration t = tc.timeout();
            if (t != null && (t.isZero() || t.isNegative() || t.compareTo(JobDeadline.DEFAULT_TEST_TIMEOUT) > 0)) {
                return "Test case timeout must be > 0 and <= 2 seconds.";
            }
        }
        return null;
    }

    private static CleanupOutcome mapCreateFailureCleanup(DockerLifecycleException ex) {
        return switch (ex.getCreateRecoveryStatus()) {
            case NONE_NEEDED -> new CleanupOutcome(CleanupStatus.NOT_NEEDED, "");
            case CONFIRMED_CLEANED -> new CleanupOutcome(CleanupStatus.CLEANUP_SUCCEEDED, "");
            case PENDING_OR_UNKNOWN -> new CleanupOutcome(CleanupStatus.CLEANUP_PENDING_OR_UNKNOWN, "");
            case FAILED -> new CleanupOutcome(CleanupStatus.CLEANUP_FAILED, extractCreateRecoveryFailureMessage(ex));
        };
    }

    private static String extractCreateRecoveryFailureMessage(DockerLifecycleException ex) {
        Throwable[] suppressed = ex.getSuppressed();
        if (suppressed != null && suppressed.length > 0) {
            Throwable primary = suppressed[0];
            if (primary.getMessage() != null && !primary.getMessage().isBlank()) {
                return OutputSanitizer.sanitizeAndCap(primary.getMessage());
            }
            return primary.getClass().getSimpleName();
        }
        if (ex.getMessage() != null && !ex.getMessage().isBlank()) {
            return OutputSanitizer.sanitizeAndCap(ex.getMessage());
        }
        return ex.getClass().getSimpleName();
    }

    private record ExecutionLoopSummary(JobOutcome outcome, String statusMessage) {
    }

    record CleanupOutcome(CleanupStatus status, String failureMessage) {
    }

    /**
     * Coordinates single-flight container cleanup per job so timeout/output-limit kill callbacks
     * never race with finally-block teardown and asynchronous fallback never masquerades as success.
     */
    static final class CleanupCoordinator {
        private final SandboxContainerLifecycle lifecycle;
        private final String containerId;
        private final JobDeadline deadline;
        private final AtomicReference<CompletableFuture<CleanupOutcome>> cleanupFutureRef = new AtomicReference<>();

        CleanupCoordinator(
                SandboxContainerLifecycle lifecycle,
                String containerId,
                JobDeadline deadline
        ) {
            this.lifecycle = lifecycle;
            this.containerId = containerId;
            this.deadline = deadline;
        }

        void triggerImmediateCleanup() {
            ensureCleanedUp(true);
        }

        boolean wasImmediateCleanupTriggered() {
            return cleanupFutureRef.get() != null;
        }

        CompletableFuture<CleanupOutcome> currentFuture() {
            return cleanupFutureRef.get();
        }

        CleanupOutcome ensureCleanedUp(boolean immediate) {
            CompletableFuture<CleanupOutcome> existing = cleanupFutureRef.get();
            if (existing != null) {
                return awaitCleanupFuture(existing);
            }

            CompletableFuture<CleanupOutcome> created = new CompletableFuture<>();
            if (!cleanupFutureRef.compareAndSet(null, created)) {
                return awaitCleanupFuture(cleanupFutureRef.get());
            }

            try {
                if (immediate) {
                    lifecycle.destroyImmediately(containerId, deadline);
                } else {
                    lifecycle.destroySafely(containerId, deadline);
                }
                CleanupOutcome success = new CleanupOutcome(CleanupStatus.CLEANUP_SUCCEEDED, "");
                created.complete(success);
                return success;
            } catch (RuntimeException ex) {
                String msg = ex.getMessage() != null && !ex.getMessage().isBlank()
                        ? OutputSanitizer.sanitizeAndCap(ex.getMessage())
                        : ex.getClass().getSimpleName();
                CleanupOutcome failure = new CleanupOutcome(CleanupStatus.CLEANUP_FAILED, msg);
                created.complete(failure);
                return failure;
            } catch (Error err) {
                created.completeExceptionally(err);
                throw err;
            } finally {
                if (!created.isDone()) {
                    created.completeExceptionally(
                            new IllegalStateException("Cleanup coordination terminated unexpectedly.")
                    );
                }
            }
        }

        private CleanupOutcome awaitCleanupFuture(CompletableFuture<CleanupOutcome> future) {
            Duration remaining = deadline.capToAbsoluteBudget(Duration.ofSeconds(10));
            if (remaining.isZero()) {
                return new CleanupOutcome(
                        CleanupStatus.CLEANUP_FAILED,
                        "Absolute job deadline expired before cleanup finished."
                );
            }
            try {
                return future.get(remaining.toMillis(), TimeUnit.MILLISECONDS);
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                return new CleanupOutcome(CleanupStatus.CLEANUP_FAILED, "Interrupted while waiting for cleanup.");
            } catch (TimeoutException ex) {
                return new CleanupOutcome(
                        CleanupStatus.CLEANUP_FAILED,
                        "Cleanup timed out within absolute job deadline."
                );
            } catch (ExecutionException ex) {
                if (ex.getCause() instanceof Error err) {
                    throw err;
                }
                return new CleanupOutcome(CleanupStatus.CLEANUP_FAILED, "Cleanup execution failed.");
            }
        }
    }
}
