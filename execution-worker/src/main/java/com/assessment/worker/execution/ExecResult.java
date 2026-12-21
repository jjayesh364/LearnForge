package com.assessment.worker.execution;

import java.util.Objects;

/**
 * Result of executing a single bounded Docker {@code exec} command inside the sandbox container.
 */
public record ExecResult(
        TerminationReason terminationReason,
        int exitCode,
        long rawStdoutBytes,
        long rawStderrBytes,
        String stdoutExcerpt,
        String stderrExcerpt,
        String rawStdoutForInternalChecks,
        WorkerKillReason workerKillReason,
        OutputDiagnosticsStatus outputDiagnosticsStatus,
        long executionTimeMs,
        String transientComparisonStdout
) {
    public enum TerminationReason {
        COMPLETED,
        TIMED_OUT,
        OUTPUT_LIMIT_EXCEEDED,
        EXEC_FAILED
    }

    public ExecResult {
        Objects.requireNonNull(terminationReason, "terminationReason must not be null");
        stdoutExcerpt = stdoutExcerpt == null ? "" : stdoutExcerpt;
        stderrExcerpt = stderrExcerpt == null ? "" : stderrExcerpt;
        rawStdoutForInternalChecks = rawStdoutForInternalChecks == null ? "" : rawStdoutForInternalChecks;
        workerKillReason = workerKillReason != null ? workerKillReason : WorkerKillReason.NONE;
        if (outputDiagnosticsStatus == null) {
            boolean rawOverflow = terminationReason == TerminationReason.OUTPUT_LIMIT_EXCEEDED;
            boolean excerptTrunc = rawOverflow
                    || stdoutExcerpt.contains(BoundedOutputCollector.TRUNCATION_MARKER)
                    || stderrExcerpt.contains(BoundedOutputCollector.TRUNCATION_MARKER);
            outputDiagnosticsStatus = new OutputDiagnosticsStatus(
                    excerptTrunc,
                    rawOverflow,
                    rawOverflow || terminationReason != TerminationReason.COMPLETED
            );
        }
        executionTimeMs = Math.max(0L, executionTimeMs);
    }

    public ExecResult(
            TerminationReason terminationReason,
            int exitCode,
            long rawStdoutBytes,
            long rawStderrBytes,
            String stdoutExcerpt,
            String stderrExcerpt,
            String rawStdoutForInternalChecks
    ) {
        this(
                terminationReason,
                exitCode,
                rawStdoutBytes,
                rawStderrBytes,
                stdoutExcerpt,
                stderrExcerpt,
                rawStdoutForInternalChecks,
                terminationReason == TerminationReason.TIMED_OUT
                        ? WorkerKillReason.TIMEOUT
                        : (terminationReason == TerminationReason.OUTPUT_LIMIT_EXCEEDED
                                ? WorkerKillReason.OUTPUT_LIMIT
                                : WorkerKillReason.NONE),
                null,
                0L,
                null
        );
    }

    public boolean completedNormally() {
        return terminationReason == TerminationReason.COMPLETED;
    }

    public long totalRawBytes() {
        return rawStdoutBytes + rawStderrBytes;
    }
}
