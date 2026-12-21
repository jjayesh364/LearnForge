package com.assessment.worker.execution;

import com.assessment.worker.docker.DeadlineAwareDockerHttpClient.CallScope;
import com.assessment.worker.docker.DeadlineAwareDockerHttpClient.CallSpec;
import com.assessment.worker.docker.DockerGateway;
import com.assessment.worker.docker.InFlightHttpCallHandle;
import com.assessment.worker.docker.WorkerExecBulkhead;
import com.assessment.worker.docker.WorkerExecBulkhead.PermitLease;
import com.assessment.worker.execution.ExecResult.TerminationReason;
import com.github.dockerjava.api.async.ResultCallback;
import com.github.dockerjava.api.command.InspectExecResponse;
import com.github.dockerjava.api.model.Frame;
import com.github.dockerjava.api.model.StreamType;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.ByteArrayInputStream;
import java.io.Closeable;
import java.io.IOException;
import java.io.InputStream;
import java.time.Duration;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.LongSupplier;

/**
 * Executes fixed non-root commands inside an existing sandbox container via {@code docker exec},
 * enforcing wall-clock deadlines, bounded stdin delivery, concurrent bounded stream draining,
 * and non-blocking cleanup escalation.
 *
 * <p><b>Verified Docker stdin EOF / half-close behavior ({@code docker-java-transport-httpclient5:3.7.1}):</b>
 * Null or empty {@code stdinBytes} sets {@code attachStdin=false}, attaching {@code /dev/null} (immediate EOF).
 * For non-empty {@code stdinBytes}, {@code HijackingHttpRequestExecutor} streams {@code HijackedEntity} over
 * an upgraded HTTP stream ({@code Content-Length: Long.MAX_VALUE}) without issuing TCP/pipe {@code shutdownOutput()}
 * after draining the {@link InputStream}. Programs blocking for {@code stdin} EOF after consuming all input are
 * therefore deterministically terminated at the bounded per-operation timeout / {@link JobDeadline}.</p>
 */
public class DockerExecExecutor {

    private static final Logger log = LoggerFactory.getLogger(DockerExecExecutor.class);
    public static final String SANDBOX_USER = "65534:65534";
    public static final String TRUSTED_STAGING_USER = "65533:65533";
    private static final String WINDOWS_BROKEN_PIPE_MESSAGE = "The pipe has been ended";
    private static final int MAX_CAUSE_DEPTH = 16;

    private final DockerGateway dockerGateway;
    private final WorkerExecBulkhead execBulkhead;
    private final LongSupplier nanoTimeSource;

    public DockerExecExecutor(DockerGateway dockerGateway) {
        this(dockerGateway, dockerGateway != null ? dockerGateway.execBulkhead() : null, System::nanoTime);
    }

    public DockerExecExecutor(DockerGateway dockerGateway, WorkerExecBulkhead execBulkhead) {
        this(
                dockerGateway,
                Objects.requireNonNull(execBulkhead, "execBulkhead must not be null"),
                System::nanoTime
        );
    }

    DockerExecExecutor(DockerGateway dockerGateway, LongSupplier nanoTimeSource) {
        this(dockerGateway, dockerGateway != null ? dockerGateway.execBulkhead() : null, nanoTimeSource);
    }

    DockerExecExecutor(
            DockerGateway dockerGateway,
            WorkerExecBulkhead execBulkhead,
            LongSupplier nanoTimeSource
    ) {
        this.dockerGateway = Objects.requireNonNull(dockerGateway, "dockerGateway must not be null");
        this.execBulkhead = execBulkhead;
        this.nanoTimeSource = Objects.requireNonNull(nanoTimeSource, "nanoTimeSource must not be null");
    }

    public ExecResult execute(
            String containerId,
            List<String> command,
            byte[] stdinBytes,
            Duration timeout,
            Runnable onKillRequired
    ) {
        return execute(containerId, command, null, stdinBytes, timeout, null, onKillRequired);
    }

    public ExecResult execute(
            String containerId,
            List<String> command,
            byte[] stdinBytes,
            Duration timeout,
            JobDeadline jobDeadline,
            Runnable onKillRequired
    ) {
        return execute(containerId, command, null, stdinBytes, timeout, jobDeadline, onKillRequired);
    }

    public ExecResult execute(
            String containerId,
            List<String> command,
            String workingDir,
            byte[] stdinBytes,
            Duration timeout,
            Runnable onKillRequired
    ) {
        return execute(containerId, command, workingDir, stdinBytes, timeout, null, onKillRequired);
    }

    public ExecResult execute(
            String containerId,
            List<String> command,
            String workingDir,
            byte[] stdinBytes,
            Duration timeout,
            JobDeadline jobDeadline,
            Runnable onKillRequired
    ) {
        return execute(containerId, command, workingDir, stdinBytes, timeout, jobDeadline, onKillRequired, null);
    }

    public ExecResult execute(
            String containerId,
            List<String> command,
            String workingDir,
            byte[] stdinBytes,
            Duration timeout,
            JobDeadline jobDeadline,
            Runnable onKillRequired,
            JobCancellationSignal cancellationSignal
    ) {
        return executeInternal(
                containerId, SANDBOX_USER, command, workingDir, stdinBytes, timeout, jobDeadline, onKillRequired, false, cancellationSignal
        );
    }

    /**
     * Executes a command inside {@code containerId} under an explicit non-root {@code user}
     * (e.g., {@link #SANDBOX_USER} or {@link #TRUSTED_STAGING_USER}).
     */
    public ExecResult executeAsUser(
            String containerId,
            String user,
            List<String> command,
            String workingDir,
            byte[] stdinBytes,
            Duration timeout,
            JobDeadline jobDeadline,
            Runnable onKillRequired
    ) {
        return executeInternal(
                containerId, user, command, workingDir, stdinBytes, timeout, jobDeadline, onKillRequired, false, null
        );
    }

    /**
     * Executes a student command under {@link #SANDBOX_USER} while retaining transient full stdout
     * (up to {@link BoundedOutputCollector#MAX_COMBINED_RAW_BYTES}) for worker-memory grading comparison.
     */
    public ExecResult executeWithComparisonCapture(
            String containerId,
            List<String> command,
            String workingDir,
            byte[] stdinBytes,
            Duration timeout,
            JobDeadline jobDeadline,
            Runnable onKillRequired
    ) {
        return executeWithComparisonCapture(
                containerId, command, workingDir, stdinBytes, timeout, jobDeadline, onKillRequired, null
        );
    }

    /**
     * Executes a student command under {@link #SANDBOX_USER} with cancellation hook support.
     */
    public ExecResult executeWithComparisonCapture(
            String containerId,
            List<String> command,
            String workingDir,
            byte[] stdinBytes,
            Duration timeout,
            JobDeadline jobDeadline,
            Runnable onKillRequired,
            JobCancellationSignal cancellationSignal
    ) {
        return executeInternal(
                containerId, SANDBOX_USER, command, workingDir, stdinBytes, timeout, jobDeadline, onKillRequired, true, cancellationSignal
        );
    }

    private ExecResult executeInternal(
            String containerId,
            String user,
            List<String> command,
            String workingDir,
            byte[] stdinBytes,
            Duration timeout,
            JobDeadline jobDeadline,
            Runnable onKillRequired,
            boolean captureComparisonStdout,
            JobCancellationSignal cancellationSignal
    ) {
        Objects.requireNonNull(containerId, "containerId must not be null");
        if (user == null || user.isBlank()) {
            throw new IllegalArgumentException("user must not be blank");
        }
        if (command == null || command.isEmpty()) {
            throw new IllegalArgumentException("command must not be empty");
        }
        Objects.requireNonNull(timeout, "timeout must not be null");
        Objects.requireNonNull(onKillRequired, "onKillRequired must not be null");
        final long execStartNanos = nanoTimeSource.getAsLong();
        if (cancellationSignal != null && cancellationSignal.isCancelled()) {
            safeKill(onKillRequired);
            return new ExecResult(
                    TerminationReason.EXEC_FAILED, -1, 0, 0, "", "", "",
                    WorkerKillReason.NONE, OutputDiagnosticsStatus.clean(true), 0L, null
            );
        }
        if (timeout.isZero() || timeout.isNegative() || timeout.toMillis() <= 0L) {
            safeKill(onKillRequired);
            return new ExecResult(
                    TerminationReason.TIMED_OUT, -1, 0, 0, "", "", "",
                    WorkerKillReason.TIMEOUT, OutputDiagnosticsStatus.clean(true), 0L, null
            );
        }
        Duration effectiveTimeout = timeout;
        if (jobDeadline != null) {
            effectiveTimeout = jobDeadline.capToExecutionBudget(timeout);
            if (effectiveTimeout.isZero()) {
                safeKill(onKillRequired);
                return new ExecResult(
                        TerminationReason.TIMED_OUT, -1, 0, 0, "", "", "",
                        WorkerKillReason.TIMEOUT, OutputDiagnosticsStatus.clean(true), elapsedMillis(execStartNanos), null
                );
            }
        }

        if (execBulkhead != null && !execBulkhead.isAcceptingNewJobs()) {
            log.warn("Rejecting docker exec for {}: worker bulkhead health status is {}",
                    containerId, execBulkhead.healthSnapshot().status());
            safeKill(onKillRequired);
            return new ExecResult(
                    TerminationReason.EXEC_FAILED, -1, 0, 0, "", "", "",
                    WorkerKillReason.NONE, OutputDiagnosticsStatus.clean(true), elapsedMillis(execStartNanos), null
            );
        }

        final long deadlineNanos = nanoTimeSource.getAsLong() + effectiveTimeout.toNanos();
        boolean attachStdin = stdinBytes != null && stdinBytes.length > 0;
        AbortableByteArrayInputStream stdinStream = attachStdin
                ? new AbortableByteArrayInputStream(stdinBytes)
                : null;

        long createWaitMs = remainingOperationMillis(deadlineNanos, jobDeadline);
        if (createWaitMs <= 0L) {
            safeCloseStream(stdinStream);
            safeKill(onKillRequired);
            return new ExecResult(
                    TerminationReason.TIMED_OUT, -1, 0, 0, "", "", "",
                    WorkerKillReason.TIMEOUT, OutputDiagnosticsStatus.clean(true), elapsedMillis(execStartNanos), null
            );
        }

        ExecCreationOutcome execCreation = createExecBounded(
                containerId,
                user,
                workingDir,
                command,
                attachStdin,
                createWaitMs,
                onKillRequired
        );
        if (execCreation.failureReason() != null) {
            safeCloseStream(stdinStream);
            WorkerKillReason failKill = execCreation.failureReason() == TerminationReason.TIMED_OUT
                    ? WorkerKillReason.TIMEOUT
                    : WorkerKillReason.NONE;
            return new ExecResult(
                    execCreation.failureReason(), -1, 0, 0, "", "", "",
                    failKill, OutputDiagnosticsStatus.clean(true), elapsedMillis(execStartNanos), null
            );
        }
        String execId = execCreation.execId();

        long startHandshakeMs = remainingOperationMillis(deadlineNanos, jobDeadline);
        if (startHandshakeMs <= 0L) {
            safeCloseStream(stdinStream);
            safeKill(onKillRequired);
            return new ExecResult(
                    TerminationReason.TIMED_OUT, -1, 0, 0, "", "", "",
                    WorkerKillReason.TIMEOUT, OutputDiagnosticsStatus.clean(true), elapsedMillis(execStartNanos), null
            );
        }

        InFlightHttpCallHandle startHandle = new InFlightHttpCallHandle(nanoTimeSource);
        PermitAdmission startAdmission = acquireExecutionPermit("startExec", startHandle);
        if (!startAdmission.admitted()) {
            safeCloseStream(stdinStream);
            safeKill(onKillRequired);
            return new ExecResult(
                    TerminationReason.EXEC_FAILED, -1, 0, 0, "", "", "",
                    WorkerKillReason.NONE, OutputDiagnosticsStatus.clean(true), elapsedMillis(execStartNanos), null
            );
        }

        AtomicReference<ExecCallback> callbackRef = new AtomicReference<>();
        AtomicReference<CompletableFuture<Void>> limitKillFutureRef = new AtomicReference<>();
        AtomicReference<WorkerKillReason> killReasonRef = new AtomicReference<>(WorkerKillReason.NONE);
        int comparisonCap = captureComparisonStdout ? BoundedOutputCollector.MAX_COMBINED_RAW_BYTES : 0;

        try (BoundedOutputCollector collector = new BoundedOutputCollector(
                BoundedOutputCollector.MAX_COMBINED_RAW_BYTES,
                BoundedOutputCollector.MAX_COMBINED_PERSISTED_BYTES,
                comparisonCap,
                () -> {
                    killReasonRef.compareAndSet(WorkerKillReason.NONE, WorkerKillReason.OUTPUT_LIMIT);
                    ensureOutputLimitKillStarted(limitKillFutureRef, onKillRequired);
                    startHandle.abort();
                    safeAbortStreams(stdinStream, callbackRef.get());
                }
        )) {
            ExecCallback callback = new ExecCallback(collector, startHandle, startAdmission.lease());
            callbackRef.set(callback);

            AutoCloseable cancelReg = cancellationSignal == null ? null : cancellationSignal.register(() -> {
                startHandle.abort();
                safeAbortStreams(stdinStream, callback);
                safeKill(onKillRequired);
            });
            try {
                if (cancellationSignal != null && cancellationSignal.isCancelled()) {
                    startHandle.abort();
                    safeAbortStreams(stdinStream, callback);
                    callback.releaseLeaseIfNotStarted();
                    safeKill(onKillRequired);
                    BoundedOutputCollector.Snapshot snap = collector.awaitAndSnapshot(100, jobDeadline);
                    return failedResult(TerminationReason.EXEC_FAILED, -1, snap, killReasonRef.get(), elapsedMillis(execStartNanos));
                }

                try (CallScope ignored = enterExecutionScope(startHandshakeMs, true, startHandle)) {
                    dockerGateway.startExec(execId, stdinStream, callback);
                } catch (RuntimeException | Error startEx) {
                    startHandle.abort();
                    safeAbortStreams(stdinStream, callback);
                    callback.releaseLeaseIfNotStarted();
                    safeKill(onKillRequired);
                    BoundedOutputCollector.Snapshot snap = collector.awaitAndSnapshot(200, jobDeadline);
                    return failedResult(TerminationReason.EXEC_FAILED, -1, snap, killReasonRef.get(), elapsedMillis(execStartNanos));
                }

                if (cancellationSignal != null && cancellationSignal.isCancelled()) {
                    startHandle.abort();
                    safeAbortStreams(stdinStream, callback);
                    safeKill(onKillRequired);
                    BoundedOutputCollector.Snapshot snap = collector.awaitAndSnapshot(100, jobDeadline);
                    return failedResult(TerminationReason.EXEC_FAILED, -1, snap, killReasonRef.get(), elapsedMillis(execStartNanos));
                }

                if (collector.isOutputLimitExceeded()) {
                    killReasonRef.compareAndSet(WorkerKillReason.NONE, WorkerKillReason.OUTPUT_LIMIT);
                    startHandle.abort();
                    safeAbortStreams(stdinStream, callback);
                    BoundedOutputCollector.Snapshot snap = collector.awaitAndSnapshot(250, jobDeadline);
                    awaitOutputLimitKill(limitKillFutureRef, jobDeadline, onKillRequired);
                    return failedResult(TerminationReason.OUTPUT_LIMIT_EXCEEDED, -1, snap, killReasonRef.get(), elapsedMillis(execStartNanos));
                }

                long remainingWaitMs = remainingOperationMillis(deadlineNanos, jobDeadline);
                if (remainingWaitMs <= 0L) {
                    killReasonRef.compareAndSet(WorkerKillReason.NONE, WorkerKillReason.TIMEOUT);
                    startHandle.abort();
                    safeAbortStreams(stdinStream, callback);
                    safeKill(onKillRequired);
                    BoundedOutputCollector.Snapshot snap = collector.awaitAndSnapshot(200, jobDeadline);
                    return failedResult(TerminationReason.TIMED_OUT, -1, snap, killReasonRef.get(), elapsedMillis(execStartNanos));
                }

                boolean completed;
                try {
                    completed = callback.awaitCompletion(remainingWaitMs, TimeUnit.MILLISECONDS);
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                    startHandle.abort();
                    safeAbortStreams(stdinStream, callback);
                    safeKill(onKillRequired);
                    BoundedOutputCollector.Snapshot snap = collector.awaitAndSnapshot(200, jobDeadline);
                    return failedResult(TerminationReason.EXEC_FAILED, -1, snap, killReasonRef.get(), elapsedMillis(execStartNanos));
                } catch (RuntimeException callbackEx) {
                    if (cancellationSignal != null && cancellationSignal.isCancelled()) {
                        startHandle.abort();
                        safeAbortStreams(stdinStream, callback);
                        safeKill(onKillRequired);
                        BoundedOutputCollector.Snapshot snap = collector.awaitAndSnapshot(100, jobDeadline);
                        return failedResult(TerminationReason.EXEC_FAILED, -1, snap, killReasonRef.get(), elapsedMillis(execStartNanos));
                    }
                    if (Thread.currentThread().isInterrupted()) {
                        startHandle.abort();
                        safeAbortStreams(stdinStream, callback);
                        safeKill(onKillRequired);
                        BoundedOutputCollector.Snapshot snap = collector.awaitAndSnapshot(200, jobDeadline);
                        return failedResult(TerminationReason.EXEC_FAILED, -1, snap, killReasonRef.get(), elapsedMillis(execStartNanos));
                    }
                    startHandle.abort();
                    safeAbortStreams(stdinStream, callback);
                    BoundedOutputCollector.Snapshot snap = collector.awaitAndSnapshot(250, jobDeadline);
                    if (collector.isOutputLimitExceeded()) {
                        killReasonRef.compareAndSet(WorkerKillReason.NONE, WorkerKillReason.OUTPUT_LIMIT);
                        awaitOutputLimitKill(limitKillFutureRef, jobDeadline, onKillRequired);
                        return failedResult(TerminationReason.OUTPUT_LIMIT_EXCEEDED, -1, snap, killReasonRef.get(), elapsedMillis(execStartNanos));
                    }
                    Throwable rootError = callback.firstError() != null ? callback.firstError() : callbackEx;
                    return handleStreamError(containerId, execId, rootError, snap, jobDeadline, onKillRequired, killReasonRef, execStartNanos);
                }

                if (cancellationSignal != null && cancellationSignal.isCancelled()) {
                    startHandle.abort();
                    safeAbortStreams(stdinStream, callback);
                    safeKill(onKillRequired);
                    BoundedOutputCollector.Snapshot snap = collector.awaitAndSnapshot(100, jobDeadline);
                    return failedResult(TerminationReason.EXEC_FAILED, -1, snap, killReasonRef.get(), elapsedMillis(execStartNanos));
                }

                if (collector.isOutputLimitExceeded()) {
                    killReasonRef.compareAndSet(WorkerKillReason.NONE, WorkerKillReason.OUTPUT_LIMIT);
                    startHandle.abort();
                    safeAbortStreams(stdinStream, callback);
                    BoundedOutputCollector.Snapshot snap = collector.awaitAndSnapshot(250, jobDeadline);
                    awaitOutputLimitKill(limitKillFutureRef, jobDeadline, onKillRequired);
                    return failedResult(TerminationReason.OUTPUT_LIMIT_EXCEEDED, -1, snap, killReasonRef.get(), elapsedMillis(execStartNanos));
                }

                if (!completed) {
                    killReasonRef.compareAndSet(WorkerKillReason.NONE, WorkerKillReason.TIMEOUT);
                    startHandle.abort();
                    safeAbortStreams(stdinStream, callback);
                    safeKill(onKillRequired);
                    BoundedOutputCollector.Snapshot snap = collector.awaitAndSnapshot(250, jobDeadline);
                    return failedResult(TerminationReason.TIMED_OUT, -1, snap, killReasonRef.get(), elapsedMillis(execStartNanos));
                }

                safeCloseStream(stdinStream);
                Throwable streamError = callback.firstError();
                BoundedOutputCollector.Snapshot snap = collector.awaitAndSnapshot(250, jobDeadline);
                if (collector.isOutputLimitExceeded()) {
                    killReasonRef.compareAndSet(WorkerKillReason.NONE, WorkerKillReason.OUTPUT_LIMIT);
                    awaitOutputLimitKill(limitKillFutureRef, jobDeadline, onKillRequired);
                    return failedResult(TerminationReason.OUTPUT_LIMIT_EXCEEDED, -1, snap, killReasonRef.get(), elapsedMillis(execStartNanos));
                }
                if (streamError != null) {
                    return handleStreamError(containerId, execId, streamError, snap, jobDeadline, onKillRequired, killReasonRef, execStartNanos);
                }

                return finishWithInspection(containerId, execId, snap, jobDeadline, onKillRequired, killReasonRef.get(), execStartNanos);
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
    }

    private ExecResult handleStreamError(
            String containerId,
            String execId,
            Throwable error,
            BoundedOutputCollector.Snapshot snap,
            JobDeadline jobDeadline,
            Runnable onKillRequired,
            AtomicReference<WorkerKillReason> killReasonRef,
            long execStartNanos
    ) {
        if (isWindowsNamedPipeEof(error)) {
            log.debug("Docker exec stream ended with Windows named-pipe EOF for {}; inspecting exec {}",
                    containerId, execId);
            return finishWithInspection(containerId, execId, snap, jobDeadline, onKillRequired, killReasonRef.get(), execStartNanos);
        }
        log.warn("Docker exec stream error for {}: {}", containerId, error.getMessage());
        safeKill(onKillRequired);
        return failedResult(TerminationReason.EXEC_FAILED, -1, snap, killReasonRef.get(), elapsedMillis(execStartNanos));
    }

    private ExecResult finishWithInspection(
            String containerId,
            String execId,
            BoundedOutputCollector.Snapshot snap,
            JobDeadline jobDeadline,
            Runnable onKillRequired,
            WorkerKillReason killReason,
            long execStartNanos
    ) {
        if (!snap.outputCompletedCleanly()) {
            log.warn("Bounded output draining incomplete for {} (exec {}); failing closed", containerId, execId);
            safeKill(onKillRequired);
            return failedResult(TerminationReason.EXEC_FAILED, -1, snap, killReason, elapsedMillis(execStartNanos));
        }
        Integer exitCode = resolveExitCode(execId, jobDeadline);
        if (exitCode == null) {
            log.warn("Exec inspection unavailable or process still running for {} (exec {}); failing closed",
                    containerId, execId);
            safeKill(onKillRequired);
            return failedResult(TerminationReason.EXEC_FAILED, -1, snap, killReason, elapsedMillis(execStartNanos));
        }
        return new ExecResult(
                TerminationReason.COMPLETED,
                exitCode,
                snap.rawStdoutBytes(),
                snap.rawStderrBytes(),
                snap.stdoutExcerpt(),
                snap.stderrExcerpt(),
                snap.stdoutExcerpt(),
                killReason,
                snap.diagnosticsStatus(),
                elapsedMillis(execStartNanos),
                snap.transientComparisonStdout()
        );
    }

    private static ExecResult failedResult(
            TerminationReason reason,
            int exitCode,
            BoundedOutputCollector.Snapshot snap,
            WorkerKillReason killReason,
            long elapsedMs
    ) {
        WorkerKillReason resolvedKill = killReason != WorkerKillReason.NONE
                ? killReason
                : (reason == TerminationReason.TIMED_OUT
                        ? WorkerKillReason.TIMEOUT
                        : (reason == TerminationReason.OUTPUT_LIMIT_EXCEEDED ? WorkerKillReason.OUTPUT_LIMIT : WorkerKillReason.NONE));
        OutputDiagnosticsStatus status = snap.diagnosticsStatus() != null
                ? new OutputDiagnosticsStatus(
                        snap.diagnosticsStatus().diagnosticExcerptTruncated() || reason == TerminationReason.OUTPUT_LIMIT_EXCEEDED,
                        snap.diagnosticsStatus().rawOutputLimitExceeded() || reason == TerminationReason.OUTPUT_LIMIT_EXCEEDED,
                        true
                )
                : OutputDiagnosticsStatus.clean(true);
        return new ExecResult(
                reason,
                exitCode,
                snap.rawStdoutBytes(),
                snap.rawStderrBytes(),
                snap.stdoutExcerpt(),
                snap.stderrExcerpt(),
                "",
                resolvedKill,
                status,
                elapsedMs,
                null
        );
    }

    private long elapsedMillis(long execStartNanos) {
        long delta = nanoTimeSource.getAsLong() - execStartNanos;
        return delta <= 0L ? 0L : TimeUnit.NANOSECONDS.toMillis(delta);
    }

    static boolean isWindowsNamedPipeEof(Throwable error) {
        Throwable current = error;
        for (int depth = 0; current != null && depth < MAX_CAUSE_DEPTH; depth++) {
            if (current instanceof IOException && WINDOWS_BROKEN_PIPE_MESSAGE.equals(current.getMessage())) {
                return true;
            }
            current = current.getCause();
        }
        return false;
    }

    private long remainingOperationMillis(long operationDeadlineNanos, JobDeadline jobDeadline) {
        long localMs = remainingWholeMillis(operationDeadlineNanos);
        if (jobDeadline == null) {
            return localMs;
        }
        // Strictly enforce the 40-second execution cutoff to preserve the 5-second cleanup reserve.
        long execCutoffMs = Math.max(0L, jobDeadline.remainingExecutionBudget().toMillis());
        return Math.min(localMs, execCutoffMs);
    }

    private long remainingWholeMillis(long deadlineNanos) {
        long remainingNanos = deadlineNanos - nanoTimeSource.getAsLong();
        if (remainingNanos <= 0L) {
            return 0L;
        }
        return TimeUnit.NANOSECONDS.toMillis(remainingNanos);
    }

    private Integer resolveExitCode(String execId, JobDeadline jobDeadline) {
        long pollDeadlineNanos = nanoTimeSource.getAsLong() + TimeUnit.MILLISECONDS.toNanos(500);
        while (true) {
            long remainingMs = remainingOperationMillis(pollDeadlineNanos, jobDeadline);
            if (remainingMs <= 0L) {
                return null;
            }
            InspectExecResponse execInfo;
            try {
                execInfo = inspectExecBounded(execId, remainingMs);
            } catch (RuntimeException ex) {
                log.warn("Docker exec inspect failed for {}: {}", execId, ex.getMessage());
                return null;
            }
            if (execInfo == null) {
                return null;
            }
            if (Boolean.FALSE.equals(execInfo.isRunning())) {
                Long code = execInfo.getExitCodeLong();
                if (code != null) {
                    return code.intValue();
                }
                return execInfo.getExitCode();
            }
            long sleepBudgetMs = remainingOperationMillis(pollDeadlineNanos, jobDeadline);
            if (sleepBudgetMs <= 0L) {
                return null;
            }
            try {
                Thread.sleep(Math.min(20L, sleepBudgetMs));
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                return null;
            }
        }
    }

    private InspectExecResponse inspectExecBounded(String execId, long maxWaitMs) {
        if (maxWaitMs <= 0L) {
            return null;
        }
        InFlightHttpCallHandle inspectHandle = new InFlightHttpCallHandle(nanoTimeSource);
        PermitAdmission admission = acquireExecutionPermit("inspectExec", inspectHandle);
        if (!admission.admitted()) {
            return null;
        }
        CompletableFuture<InspectExecResponse> future = new CompletableFuture<>();
        Thread inspector = Thread.ofVirtual().name("sandbox-exec-inspect").start(() -> {
            InspectExecResponse result = null;
            Throwable failure = null;
            try (PermitLease lease = admission.lease();
                 CallScope ignored = enterExecutionScope(maxWaitMs, false, inspectHandle)) {
                result = dockerGateway.inspectExec(execId);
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
            return future.get(maxWaitMs, TimeUnit.MILLISECONDS);
        } catch (TimeoutException ex) {
            inspectHandle.abort();
            inspector.interrupt();
            future.cancel(true);
            log.warn("Docker exec inspect timed out after {} ms for {}", maxWaitMs, execId);
            return null;
        } catch (InterruptedException ex) {
            inspectHandle.abort();
            inspector.interrupt();
            future.cancel(true);
            Thread.currentThread().interrupt();
            return null;
        } catch (ExecutionException ex) {
            Throwable cause = ex.getCause() != null ? ex.getCause() : ex;
            if (cause instanceof RuntimeException re) {
                throw re;
            }
            throw new RuntimeException(cause);
        }
    }

    private ExecCreationOutcome createExecBounded(
            String containerId,
            String user,
            String workingDir,
            List<String> command,
            boolean attachStdin,
            long maxWaitMs,
            Runnable onKillRequired
    ) {
        InFlightHttpCallHandle createHandle = new InFlightHttpCallHandle(nanoTimeSource);
        PermitAdmission admission = acquireExecutionPermit("createExec", createHandle);
        if (!admission.admitted()) {
            safeKill(onKillRequired);
            return new ExecCreationOutcome(null, TerminationReason.EXEC_FAILED);
        }

        CompletableFuture<String> future = new CompletableFuture<>();
        Thread creator = Thread.ofVirtual().name("sandbox-exec-create").start(() -> {
            String execId = null;
            Throwable failure = null;
            try (PermitLease lease = admission.lease();
                 CallScope ignored = enterExecutionScope(maxWaitMs, false, createHandle)) {
                execId = (workingDir == null || workingDir.isBlank())
                        ? dockerGateway.createExec(containerId, user, command, attachStdin)
                        : dockerGateway.createExec(containerId, user, workingDir, command, attachStdin);
            } catch (Throwable ex) {
                failure = ex;
            }
            if (failure != null) {
                future.completeExceptionally(failure);
            } else {
                future.complete(execId);
            }
        });

        try {
            String execId = future.get(maxWaitMs, TimeUnit.MILLISECONDS);
            if (execId == null || execId.isBlank()) {
                safeKill(onKillRequired);
                return new ExecCreationOutcome(null, TerminationReason.EXEC_FAILED);
            }
            return new ExecCreationOutcome(execId, null);
        } catch (TimeoutException ex) {
            createHandle.abort();
            creator.interrupt();
            future.cancel(true);
            safeKill(onKillRequired);
            log.warn("Docker createExec timed out after {} ms for {}", maxWaitMs, containerId);
            return new ExecCreationOutcome(null, TerminationReason.TIMED_OUT);
        } catch (InterruptedException ex) {
            createHandle.abort();
            creator.interrupt();
            future.cancel(true);
            Thread.currentThread().interrupt();
            safeKill(onKillRequired);
            return new ExecCreationOutcome(null, TerminationReason.EXEC_FAILED);
        } catch (ExecutionException ex) {
            createHandle.abort();
            safeKill(onKillRequired);
            Throwable cause = ex.getCause() != null ? ex.getCause() : ex;
            log.warn("Docker createExec failed for {}: {}", containerId, cause.getMessage());
            return new ExecCreationOutcome(null, TerminationReason.EXEC_FAILED);
        }
    }

    private PermitAdmission acquireExecutionPermit(String operation, InFlightHttpCallHandle handle) {
        if (execBulkhead == null) {
            return new PermitAdmission(true, null);
        }
        Optional<PermitLease> lease = execBulkhead.tryAcquire(operation, handle);
        if (lease.isEmpty()) {
            log.warn("Rejected Docker {} operation: bulkhead saturated or worker unhealthy ({})",
                    operation, execBulkhead.healthSnapshot());
            return new PermitAdmission(false, null);
        }
        return new PermitAdmission(true, lease.get());
    }

    private CallScope enterExecutionScope(long maxWaitMs, boolean streamingExec, InFlightHttpCallHandle handle) {
        Duration remaining = Duration.ofMillis(Math.max(1L, maxWaitMs));
        Duration responseCap = dockerGateway.executionResponseTimeout();
        Duration connectCap = dockerGateway.executionConnectTimeout();
        Duration responseTimeout = remaining.compareTo(responseCap) <= 0 ? remaining : responseCap;
        Duration poolAcquireTimeout = remaining.compareTo(connectCap) <= 0 ? remaining : connectCap;
        return dockerGateway.enterExecutionCallScope(new CallSpec(
                responseTimeout,
                poolAcquireTimeout,
                streamingExec,
                handle
        ));
    }

    private record PermitAdmission(boolean admitted, PermitLease lease) {
    }

    private record ExecCreationOutcome(String execId, TerminationReason failureReason) {
    }

    private static void safeAbortStreams(AbortableByteArrayInputStream stdinStream, ExecCallback callback) {
        safeCloseStream(stdinStream);
        if (callback != null) {
            try {
                callback.close();
            } catch (IOException ignored) {
                // Best-effort abort close
            }
        }
    }

    private static void safeCloseStream(AbortableByteArrayInputStream stdinStream) {
        if (stdinStream != null) {
            stdinStream.close();
        }
    }

    private static CompletableFuture<Void> ensureOutputLimitKillStarted(
            AtomicReference<CompletableFuture<Void>> limitKillFutureRef,
            Runnable onKillRequired
    ) {
        CompletableFuture<Void> existing = limitKillFutureRef.get();
        if (existing != null) {
            return existing;
        }
        CompletableFuture<Void> created = new CompletableFuture<>();
        if (limitKillFutureRef.compareAndSet(null, created)) {
            Thread.ofVirtual().name("sandbox-limit-kill").start(() -> {
                try {
                    safeKill(onKillRequired);
                    created.complete(null);
                } catch (Throwable ex) {
                    created.completeExceptionally(ex);
                }
            });
            return created;
        }
        return limitKillFutureRef.get();
    }

    private static void awaitOutputLimitKill(
            AtomicReference<CompletableFuture<Void>> limitKillFutureRef,
            JobDeadline jobDeadline,
            Runnable onKillRequired
    ) {
        CompletableFuture<Void> killFuture = ensureOutputLimitKillStarted(limitKillFutureRef, onKillRequired);
        long maxWaitMs = jobDeadline == null
                ? 5_000L
                : Math.min(5_000L, Math.max(0L, jobDeadline.remainingAbsoluteBudget().toMillis()));
        if (maxWaitMs <= 0L) {
            if (!killFuture.isDone()) {
                log.warn("Skipping wait for output-limit kill callback: absolute job deadline exhausted");
            }
            return;
        }
        try {
            killFuture.get(maxWaitMs, TimeUnit.MILLISECONDS);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
        } catch (ExecutionException | TimeoutException ex) {
            log.warn("Bounded wait for output-limit kill callback did not complete cleanly: {}", ex.getMessage());
        }
    }

    private static void safeKill(Runnable onKillRequired) {
        try {
            onKillRequired.run();
        } catch (RuntimeException ex) {
            log.warn("Kill callback during exec abort threw: {}", ex.toString());
        }
    }

    static final class AbortableByteArrayInputStream extends InputStream {
        private final ByteArrayInputStream delegate;
        private final AtomicBoolean closed = new AtomicBoolean(false);

        AbortableByteArrayInputStream(byte[] bytes) {
            this.delegate = new ByteArrayInputStream(bytes);
        }

        @Override
        public int read() throws IOException {
            if (closed.get()) {
                throw new IOException("Stdin delivery aborted");
            }
            return delegate.read();
        }

        @Override
        public int read(byte[] b, int off, int len) throws IOException {
            if (closed.get()) {
                throw new IOException("Stdin delivery aborted");
            }
            return delegate.read(b, off, len);
        }

        @Override
        public void close() {
            closed.set(true);
        }
    }

    private static final class ExecCallback extends ResultCallback.Adapter<Frame> {
        private final BoundedOutputCollector collector;
        private final InFlightHttpCallHandle callHandle;
        private final PermitLease permitLease;
        private final AtomicBoolean started = new AtomicBoolean(false);
        private final AtomicBoolean leaseReleased = new AtomicBoolean(false);
        private final AtomicReference<Throwable> errorRef = new AtomicReference<>();

        private ExecCallback(
                BoundedOutputCollector collector,
                InFlightHttpCallHandle callHandle,
                PermitLease permitLease
        ) {
            this.collector = collector;
            this.callHandle = callHandle;
            this.permitLease = permitLease;
        }

        @Override
        public void onStart(Closeable stream) {
            started.set(true);
            if (callHandle != null && stream != null) {
                callHandle.registerCloseable(stream);
            }
            super.onStart(stream);
        }

        @Override
        public void onNext(Frame frame) {
            if (frame == null || frame.getPayload() == null) {
                return;
            }
            StreamType type = frame.getStreamType();
            if (type == StreamType.STDOUT || type == StreamType.RAW) {
                collector.acceptStdout(frame.getPayload());
            } else if (type == StreamType.STDERR) {
                collector.acceptStderr(frame.getPayload());
            }
        }

        @Override
        public void onError(Throwable throwable) {
            errorRef.compareAndSet(null, throwable);
            collector.signalEndOfStreams();
            try {
                if (isWindowsNamedPipeEof(throwable)) {
                    // Windows Docker Desktop closes the named pipe right after streaming frames.
                    // Delegate to super.onComplete() to release the completion latch cleanly without
                    // ResultCallbackTemplate logging a false ERROR stack trace; finishWithInspection()
                    // still requires clean drainer completion and a verified non-running exit code.
                    log.debug("Docker exec stream ended with Windows named-pipe EOF; completing callback for exit inspection");
                    super.onComplete();
                } else {
                    super.onError(throwable);
                }
            } finally {
                releaseLease();
            }
        }

        @Override
        public void onComplete() {
            collector.signalEndOfStreams();
            try {
                super.onComplete();
            } finally {
                releaseLease();
            }
        }

        void releaseLeaseIfNotStarted() {
            if (!started.get()) {
                releaseLease();
            }
        }

        private void releaseLease() {
            if (permitLease != null && leaseReleased.compareAndSet(false, true)) {
                permitLease.close();
            }
        }

        Throwable firstError() {
            return errorRef.get();
        }
    }
}
