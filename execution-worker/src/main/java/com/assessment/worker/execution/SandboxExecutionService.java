package com.assessment.worker.execution;

import com.assessment.worker.config.DockerConnectionConfig;
import com.assessment.worker.docker.DeadlineAwareDockerHttpClient.CallScope;
import com.assessment.worker.docker.DeadlineAwareDockerHttpClient.CallSpec;
import com.assessment.worker.docker.DockerGateway;
import com.assessment.worker.docker.DockerLifecycleException;
import com.assessment.worker.docker.DockerLifecycleException.Reason;
import com.assessment.worker.docker.InFlightHttpCallHandle;
import com.assessment.worker.docker.SandboxContainerLifecycle;
import com.assessment.worker.docker.WorkerExecBulkhead;
import com.assessment.worker.docker.WorkerExecBulkhead.PermitLease;
import com.assessment.worker.execution.ExecResult.TerminationReason;
import com.github.dockerjava.api.command.InspectContainerResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Duration;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.regex.Pattern;

/**
 * Stage 3 Java 21 program execution inside the hardened sandbox container:
 * <ul>
 *   <li>Executes precompiled {@code Main} with working directory {@code /workspace/out} and exact JVM bounds
 *       ({@code -Xmx128m -Xms32m -XX:+UseSerialGC -XX:ActiveProcessorCount=1 -XX:-UsePerfData}) as {@code 65534:65534}.</li>
 *   <li>Caps per-test timeout (default 2s) strictly below the monotonic 40s execution cutoff (preserving 5s of the 45s job deadline for cleanup).</li>
 *   <li>Concurrently drains bounded stdout/stderr, inspects actual exit codes, detects reliable OOM kills, and fails closed on errors.</li>
 * </ul>
 */
public class SandboxExecutionService {

    private static final Logger log = LoggerFactory.getLogger(SandboxExecutionService.class);

    public static final String WORKING_DIRECTORY = SandboxWorkspaceService.WORKSPACE_OUT;

    public static final List<String> EXECUTION_COMMAND = List.of(
            "java",
            "-Xmx128m",
            "-Xms32m",
            "-XX:+UseSerialGC",
            "-XX:ActiveProcessorCount=1",
            "-XX:-UsePerfData",
            "Main"
    );

    public static final List<String> BOOTSTRAP_EXECUTION_COMMAND = List.of(
            "java",
            "-Xmx128m",
            "-Xms32m",
            "-XX:+UseSerialGC",
            "-XX:ActiveProcessorCount=1",
            "-XX:-UsePerfData",
            "-cp",
            SandboxStdinStagingService.BOOTSTRAP_ROOT,
            SandboxStdinStagingService.BOOTSTRAP_CLASS_NAME
    );

    private static final Pattern RELIABLE_JVM_OOM_PATTERN = Pattern.compile(
            "(?:Exception in thread \"[^\"]+\" java\\.lang\\.OutOfMemoryError:\\s*"
                    + "(?:Java heap space|GC overhead limit exceeded|Requested array size exceeds VM limit|Metaspace|Direct buffer memory|Compressed class space)"
                    + "|There is insufficient memory for the Java Runtime Environment to continue"
                    + "|Native memory allocation \\(mmap\\) failed)"
    );
    private static final Pattern PID_LIMIT_PATTERN = Pattern.compile(
            "(?i)(?:unable to create native thread|pthread_create|failed to start thread)"
    );

    private enum OomInspectOutcome {
        OOM_TRUE,
        OOM_FALSE_OR_NULL,
        INSPECT_FAILED
    }

    @FunctionalInterface
    public interface OutputMatchEvaluator {
        boolean matches(String actualStdout, OutputDiagnosticsStatus diagnosticsStatus);
    }

    private static final String OUTPUT_LIMIT_MESSAGE =
            "Execution output exceeded maximum allowed size (262,144 bytes).";
    private static final String SYSTEM_ERROR_MESSAGE =
            "Execution failed due to an internal execution environment error.";

    private final DockerExecExecutor execExecutor;
    private final DockerGateway dockerGateway;
    private final SandboxContainerLifecycle containerLifecycle;
    private final SandboxStdinStagingService stagingService;

    public SandboxExecutionService(DockerExecExecutor execExecutor, DockerGateway dockerGateway) {
        this(execExecutor, dockerGateway, null, new SandboxStdinStagingService(execExecutor));
    }

    public SandboxExecutionService(
            DockerExecExecutor execExecutor,
            DockerGateway dockerGateway,
            SandboxContainerLifecycle containerLifecycle
    ) {
        this(
                execExecutor,
                dockerGateway,
                Objects.requireNonNull(containerLifecycle, "containerLifecycle must not be null"),
                new SandboxStdinStagingService(execExecutor)
        );
    }

    SandboxExecutionService(
            DockerExecExecutor execExecutor,
            DockerGateway dockerGateway,
            SandboxContainerLifecycle containerLifecycle,
            SandboxStdinStagingService stagingService
    ) {
        this.execExecutor = Objects.requireNonNull(execExecutor, "execExecutor must not be null");
        this.dockerGateway = Objects.requireNonNull(dockerGateway, "dockerGateway must not be null");
        this.containerLifecycle = containerLifecycle;
        this.stagingService = Objects.requireNonNull(stagingService, "stagingService must not be null");
    }

    public ExecutionResult execute(String containerId, JobDeadline deadline, Runnable onKillRequired) {
        return execute(containerId, deadline, null, JobDeadline.DEFAULT_TEST_TIMEOUT, onKillRequired);
    }

    public ExecutionResult execute(
            String containerId,
            JobDeadline deadline,
            byte[] stdinBytes,
            Duration testTimeout,
            Runnable onKillRequired
    ) {
        return execute(containerId, deadline, stdinBytes, testTimeout, null, onKillRequired);
    }

    /**
     * Executes a single test case with optional immediate worker-memory stdout comparison so
     * transient comparison bytes are evaluated and discarded before returning {@link ExecutionResult}.
     */
    public ExecutionResult execute(
            String containerId,
            JobDeadline deadline,
            byte[] stdinBytes,
            Duration testTimeout,
            OutputMatchEvaluator outputMatchEvaluator,
            Runnable onKillRequired
    ) {
        return execute(containerId, deadline, stdinBytes, testTimeout, outputMatchEvaluator, onKillRequired, null);
    }

    /**
     * Executes a single test case with optional immediate worker-memory stdout comparison and cancellation hook.
     */
    public ExecutionResult execute(
            String containerId,
            JobDeadline deadline,
            byte[] stdinBytes,
            Duration testTimeout,
            OutputMatchEvaluator outputMatchEvaluator,
            Runnable onKillRequired,
            JobCancellationSignal cancellationSignal
    ) {
        Objects.requireNonNull(containerId, "containerId must not be null");
        Objects.requireNonNull(deadline, "deadline must not be null");
        Objects.requireNonNull(onKillRequired, "onKillRequired must not be null");

        if (cancellationSignal != null && cancellationSignal.isCancelled()) {
            safeKill(onKillRequired);
            return systemErrorResult(-1, 0L, 0L, OutputDiagnosticsStatus.clean(true), 0L);
        }

        Duration initialBudget = deadline.effectiveTestTimeout(testTimeout);
        if (initialBudget.isZero() || initialBudget.isNegative()) {
            safeKill(onKillRequired);
            return cutoffTimedOutResult();
        }

        boolean hasStdin = stdinBytes != null && stdinBytes.length > 0;
        try {
            if (hasStdin) {
                stagingService.ensureBootstrapStaged(containerId, deadline, onKillRequired);
                stagingService.stageInput(containerId, stdinBytes, deadline, onKillRequired);
            } else {
                stagingService.clearInput(containerId, deadline, onKillRequired);
            }
        } catch (DockerLifecycleException ex) {
            safeKill(onKillRequired);
            if (ex.getReason() == Reason.LIFECYCLE_TIMEOUT) {
                return cutoffTimedOutResult();
            }
            log.warn("Fail-closed stdin staging error for {}: {}", containerId, ex.getMessage());
            return systemErrorResult(-1, 0L, 0L, OutputDiagnosticsStatus.clean(true), 0L);
        }

        if (cancellationSignal != null && cancellationSignal.isCancelled()) {
            safeKill(onKillRequired);
            return systemErrorResult(-1, 0L, 0L, OutputDiagnosticsStatus.clean(true), 0L);
        }

        Duration effectiveTimeout = deadline.effectiveTestTimeout(testTimeout);
        if (effectiveTimeout.isZero() || effectiveTimeout.isNegative()) {
            safeKill(onKillRequired);
            return cutoffTimedOutResult();
        }

        List<String> command = hasStdin ? BOOTSTRAP_EXECUTION_COMMAND : EXECUTION_COMMAND;
        ExecResult exec;
        if (cancellationSignal == null) {
            exec = outputMatchEvaluator != null
                    ? execExecutor.executeWithComparisonCapture(
                            containerId, command, WORKING_DIRECTORY, null, effectiveTimeout, deadline, onKillRequired)
                    : execExecutor.execute(
                            containerId, command, WORKING_DIRECTORY, null, effectiveTimeout, deadline, onKillRequired);
        } else {
            exec = outputMatchEvaluator != null
                    ? execExecutor.executeWithComparisonCapture(
                            containerId, command, WORKING_DIRECTORY, null, effectiveTimeout, deadline, onKillRequired, cancellationSignal)
                    : execExecutor.execute(
                            containerId, command, WORKING_DIRECTORY, null, effectiveTimeout, deadline, onKillRequired, cancellationSignal);
        }

        if (cancellationSignal != null && cancellationSignal.isCancelled()) {
            safeKill(onKillRequired);
            return systemErrorResult(-1, exec.rawStdoutBytes(), exec.rawStderrBytes(), exec.outputDiagnosticsStatus(), exec.executionTimeMs());
        }

        String stdout = OutputSanitizer.sanitizeAndCap(exec.stdoutExcerpt());
        String stderr = OutputSanitizer.sanitizeAndCap(exec.stderrExcerpt());
        OutputDiagnosticsStatus diagStatus = exec.outputDiagnosticsStatus();
        long elapsedMs = exec.executionTimeMs();

        ExecutionResult result;
        WorkerKillReason killReason = exec.workerKillReason();
        if (killReason == WorkerKillReason.TIMEOUT || exec.terminationReason() == TerminationReason.TIMED_OUT) {
            result = new ExecutionResult(
                    ExecutionOutcome.TIME_LIMIT_EXCEEDED,
                    -1,
                    stdout,
                    stderr,
                    "Execution timed out after " + effectiveTimeout.toMillis() + " ms.",
                    exec.rawStdoutBytes(),
                    exec.rawStderrBytes(),
                    diagStatus.anyExcerptOrRawTruncation(),
                    MemoryClassificationReason.NONE,
                    diagStatus,
                    elapsedMs,
                    outputMatchEvaluator != null ? Boolean.FALSE : null
            );
        } else if (killReason == WorkerKillReason.OUTPUT_LIMIT
                || exec.terminationReason() == TerminationReason.OUTPUT_LIMIT_EXCEEDED) {
            OutputDiagnosticsStatus overflowStatus = new OutputDiagnosticsStatus(true, true, true);
            result = new ExecutionResult(
                    ExecutionOutcome.OUTPUT_LIMIT_EXCEEDED,
                    -1,
                    stdout,
                    stderr,
                    OUTPUT_LIMIT_MESSAGE,
                    exec.rawStdoutBytes(),
                    exec.rawStderrBytes(),
                    true,
                    MemoryClassificationReason.NONE,
                    overflowStatus,
                    elapsedMs,
                    outputMatchEvaluator != null ? Boolean.FALSE : null
            );
        } else if (exec.terminationReason() == TerminationReason.EXEC_FAILED) {
            result = systemErrorResult(-1, exec.rawStdoutBytes(), exec.rawStderrBytes(), diagStatus, elapsedMs);
        } else {
            result = classifyCompletedExec(
                    containerId, exec, stdout, stderr, diagStatus, elapsedMs, outputMatchEvaluator, deadline, onKillRequired
            );
        }

        if (hasStdin && isContainerAliveAfterResult(exec, result)) {
            if (deadline.remainingExecutionBudget().toMillis() > 0L) {
                try {
                    stagingService.clearInput(containerId, deadline, onKillRequired);
                } catch (DockerLifecycleException clearEx) {
                    safeKill(onKillRequired);
                    if (clearEx.getReason() != Reason.LIFECYCLE_TIMEOUT) {
                        log.warn("Fail-closed post-test stdin cleanup failure for {}: {}", containerId, clearEx.getMessage());
                        return systemErrorResult(-1, exec.rawStdoutBytes(), exec.rawStderrBytes(), diagStatus, elapsedMs);
                    }
                }
            } else {
                safeKill(onKillRequired);
            }
        }
        return result;
    }

    /**
     * Releases per-container staging cache tracking once a container has been confirmed destroyed.
     */
    public void forgetContainer(String containerId) {
        stagingService.forgetContainer(containerId);
    }

    private static boolean isContainerAliveAfterResult(ExecResult exec, ExecutionResult result) {
        if (exec.terminationReason() != TerminationReason.COMPLETED || exec.workerKillReason() != WorkerKillReason.NONE) {
            return false;
        }
        if (result.outcome() == ExecutionOutcome.SYSTEM_ERROR) {
            return false;
        }
        return result.memoryClassificationReason() != MemoryClassificationReason.CGROUP_OOM;
    }

    private static ExecutionResult cutoffTimedOutResult() {
        return new ExecutionResult(
                ExecutionOutcome.TIME_LIMIT_EXCEEDED,
                -1,
                "",
                "",
                "Execution skipped: 40-second job execution cutoff reached.",
                0L,
                0L,
                false,
                MemoryClassificationReason.NONE,
                OutputDiagnosticsStatus.clean(true),
                0L,
                null
        );
    }

    private static ExecutionResult systemErrorResult(
            int exitCode,
            long rawStdoutBytes,
            long rawStderrBytes,
            OutputDiagnosticsStatus diagStatus,
            long elapsedMs
    ) {
        return new ExecutionResult(
                ExecutionOutcome.SYSTEM_ERROR,
                exitCode,
                "",
                "",
                SYSTEM_ERROR_MESSAGE,
                rawStdoutBytes,
                rawStderrBytes,
                diagStatus != null && diagStatus.anyExcerptOrRawTruncation(),
                MemoryClassificationReason.NONE,
                diagStatus != null ? diagStatus : OutputDiagnosticsStatus.clean(true),
                elapsedMs,
                null
        );
    }

    private ExecutionResult classifyCompletedExec(
            String containerId,
            ExecResult exec,
            String stdout,
            String stderr,
            OutputDiagnosticsStatus diagStatus,
            long elapsedMs,
            OutputMatchEvaluator outputMatchEvaluator,
            JobDeadline deadline,
            Runnable onKillRequired
    ) {
        int exitCode = exec.exitCode();
        if (exitCode == 0) {
            Boolean matched = outputMatchEvaluator != null
                    ? Boolean.valueOf(!diagStatus.comparisonDataIncomplete()
                            && !diagStatus.rawOutputLimitExceeded()
                            && outputMatchEvaluator.matches(exec.transientComparisonStdout(), diagStatus))
                    : null;
            return new ExecutionResult(
                    ExecutionOutcome.EXECUTION_SUCCESS,
                    0,
                    stdout,
                    stderr,
                    "Execution succeeded.",
                    exec.rawStdoutBytes(),
                    exec.rawStderrBytes(),
                    diagStatus.anyExcerptOrRawTruncation(),
                    MemoryClassificationReason.NONE,
                    diagStatus,
                    elapsedMs,
                    matched
            );
        }

        if (exitCode == 137) {
            OomInspectOutcome oomOutcome = inspectContainerOomState(containerId, deadline);
            if (oomOutcome == OomInspectOutcome.OOM_TRUE) {
                return new ExecutionResult(
                        ExecutionOutcome.MEMORY_LIMIT_EXCEEDED,
                        137,
                        stdout,
                        stderr,
                        "Memory limit exceeded (container OOM).",
                        exec.rawStdoutBytes(),
                        exec.rawStderrBytes(),
                        diagStatus.anyExcerptOrRawTruncation(),
                        MemoryClassificationReason.CGROUP_OOM,
                        diagStatus,
                        elapsedMs,
                        outputMatchEvaluator != null ? Boolean.FALSE : null
                );
            }
            if (oomOutcome == OomInspectOutcome.INSPECT_FAILED) {
                log.warn("Container OOM inspection failed on exitCode=137 for {}; failing closed as SYSTEM_ERROR", containerId);
                safeKill(onKillRequired);
                return systemErrorResult(137, exec.rawStdoutBytes(), exec.rawStderrBytes(), diagStatus, elapsedMs);
            }
            log.warn("Execution terminated with exitCode=137 (OOMKilled=false/null) with no worker kill for {}; classifying as UNKNOWN_RESOURCE_FAILURE",
                    containerId);
            return new ExecutionResult(
                    ExecutionOutcome.RUNTIME_ERROR,
                    137,
                    stdout,
                    stderr,
                    "Execution aborted unexpectedly (exit status 137).",
                    exec.rawStdoutBytes(),
                    exec.rawStderrBytes(),
                    diagStatus.anyExcerptOrRawTruncation(),
                    MemoryClassificationReason.UNKNOWN_RESOURCE_FAILURE,
                    diagStatus,
                    elapsedMs,
                    outputMatchEvaluator != null ? Boolean.FALSE : null
            );
        }

        if (exitCode < 0 || exitCode == 126 || exitCode == 127) {
            log.warn("Java execution failed to launch or exited abnormally for {} with exitCode={}", containerId, exitCode);
            safeKill(onKillRequired);
            return systemErrorResult(exitCode, exec.rawStdoutBytes(), exec.rawStderrBytes(), diagStatus, elapsedMs);
        }

        if (RELIABLE_JVM_OOM_PATTERN.matcher(stderr).find()) {
            return new ExecutionResult(
                    ExecutionOutcome.MEMORY_LIMIT_EXCEEDED,
                    exitCode,
                    stdout,
                    stderr,
                    "Memory limit exceeded (JVM heap/memory exhaustion).",
                    exec.rawStdoutBytes(),
                    exec.rawStderrBytes(),
                    diagStatus.anyExcerptOrRawTruncation(),
                    MemoryClassificationReason.JVM_OOM,
                    diagStatus,
                    elapsedMs,
                    outputMatchEvaluator != null ? Boolean.FALSE : null
            );
        }

        if (PID_LIMIT_PATTERN.matcher(stderr).find()) {
            return new ExecutionResult(
                    ExecutionOutcome.RUNTIME_ERROR,
                    exitCode,
                    stdout,
                    stderr,
                    "Execution exited due to thread/process limit exhaustion.",
                    exec.rawStdoutBytes(),
                    exec.rawStderrBytes(),
                    diagStatus.anyExcerptOrRawTruncation(),
                    MemoryClassificationReason.PID_LIMIT_EXHAUSTION,
                    diagStatus,
                    elapsedMs,
                    outputMatchEvaluator != null ? Boolean.FALSE : null
            );
        }

        MemoryClassificationReason reason = exitCode > 128
                ? MemoryClassificationReason.UNKNOWN_RESOURCE_FAILURE
                : MemoryClassificationReason.NONE;
        return new ExecutionResult(
                ExecutionOutcome.RUNTIME_ERROR,
                exitCode,
                stdout,
                stderr,
                "Execution exited with status " + exitCode + ".",
                exec.rawStdoutBytes(),
                exec.rawStderrBytes(),
                diagStatus.anyExcerptOrRawTruncation(),
                reason,
                diagStatus,
                elapsedMs,
                outputMatchEvaluator != null ? Boolean.FALSE : null
        );
    }

    private OomInspectOutcome inspectContainerOomState(String containerId, JobDeadline deadline) {
        if (containerLifecycle != null) {
            try {
                InspectContainerResponse info = containerLifecycle.inspect(containerId, deadline);
                if (info == null || info.getState() == null) {
                    return OomInspectOutcome.OOM_FALSE_OR_NULL;
                }
                return Boolean.TRUE.equals(info.getState().getOOMKilled())
                        ? OomInspectOutcome.OOM_TRUE
                        : OomInspectOutcome.OOM_FALSE_OR_NULL;
            } catch (RuntimeException ex) {
                log.warn("Unable to inspect container OOM state for {}: {}", containerId, ex.getMessage());
                return OomInspectOutcome.INSPECT_FAILED;
            }
        }
        return inspectContainerOomBoundedFallback(containerId, deadline);
    }

    private OomInspectOutcome inspectContainerOomBoundedFallback(String containerId, JobDeadline deadline) {
        Duration rawCap = dockerGateway.executionResponseTimeout();
        Duration responseCap = (rawCap != null && !rawCap.isZero() && !rawCap.isNegative())
                ? rawCap
                : DockerConnectionConfig.DEFAULT_RESPONSE_TIMEOUT;
        Duration timeout = deadline.capToExecutionBudget(responseCap);
        if (timeout.isZero()) {
            log.warn("Skipping OOM inspect for {}: execution cutoff expired", containerId);
            return OomInspectOutcome.INSPECT_FAILED;
        }
        InFlightHttpCallHandle handle = new InFlightHttpCallHandle();
        WorkerExecBulkhead bulkhead = dockerGateway.execBulkhead();
        PermitLease acquiredLease = null;
        if (bulkhead != null) {
            Optional<PermitLease> leaseOpt = bulkhead.tryAcquire("inspectContainer", handle);
            if (leaseOpt.isEmpty()) {
                log.warn("Rejected OOM inspectContainer for {}: bulkhead saturated or worker unhealthy ({})",
                        containerId, bulkhead.healthSnapshot());
                return OomInspectOutcome.INSPECT_FAILED;
            }
            acquiredLease = leaseOpt.get();
        }
        final PermitLease lease = acquiredLease;
        Duration rawConn = dockerGateway.executionConnectTimeout();
        Duration connectCap = (rawConn != null && !rawConn.isZero() && !rawConn.isNegative())
                ? rawConn
                : DockerConnectionConfig.DEFAULT_CONNECTION_TIMEOUT;
        Duration acquireTimeout = timeout.compareTo(connectCap) <= 0 ? timeout : connectCap;

        CompletableFuture<InspectContainerResponse> future = new CompletableFuture<>();
        Thread inspector = Thread.ofVirtual().name("sandbox-oom-inspect").start(() -> {
            InspectContainerResponse result = null;
            Throwable failure = null;
            try (PermitLease ignoredLease = lease;
                 CallScope ignoredScope = dockerGateway.enterExecutionCallScope(
                         new CallSpec(timeout, acquireTimeout, false, handle))) {
                result = dockerGateway.inspectContainer(containerId);
            } catch (Throwable ex) {
                failure = ex;
            }
            if (failure != null) {
                future.completeExceptionally(failure);
            } else {
                future.complete(result);
            }
        });
        try {
            InspectContainerResponse info = future.get(timeout.toMillis(), TimeUnit.MILLISECONDS);
            if (info == null || info.getState() == null) {
                return OomInspectOutcome.OOM_FALSE_OR_NULL;
            }
            return Boolean.TRUE.equals(info.getState().getOOMKilled())
                    ? OomInspectOutcome.OOM_TRUE
                    : OomInspectOutcome.OOM_FALSE_OR_NULL;
        } catch (TimeoutException ex) {
            handle.abort();
            inspector.interrupt();
            future.cancel(true);
            log.warn("Bounded OOM inspect timed out after {} ms for {}", timeout.toMillis(), containerId);
            return OomInspectOutcome.INSPECT_FAILED;
        } catch (InterruptedException ex) {
            handle.abort();
            inspector.interrupt();
            future.cancel(true);
            Thread.currentThread().interrupt();
            return OomInspectOutcome.INSPECT_FAILED;
        } catch (ExecutionException ex) {
            handle.abort();
            Throwable cause = ex.getCause() != null ? ex.getCause() : ex;
            log.warn("Unable to inspect container OOM state for {}: {}", containerId, cause.getMessage());
            return OomInspectOutcome.INSPECT_FAILED;
        }
    }

    private static void safeKill(Runnable onKillRequired) {
        try {
            onKillRequired.run();
        } catch (RuntimeException ex) {
            log.warn("Kill callback during execution error threw: {}", ex.toString());
        }
    }
}
