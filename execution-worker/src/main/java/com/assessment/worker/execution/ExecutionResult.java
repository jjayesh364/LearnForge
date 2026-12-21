package com.assessment.worker.execution;

import java.util.Objects;

/**
 * Immutable result of executing compiled {@code Main.class} inside an isolated Java 21 sandbox container.
 * Retains bounded diagnostics and grading evaluation verdict without retaining full transient comparison stdout.
 */
public record ExecutionResult(
        ExecutionOutcome outcome,
        int exitCode,
        String stdoutExcerpt,
        String stderrExcerpt,
        String statusMessage,
        long rawStdoutBytes,
        long rawStderrBytes,
        boolean outputTruncated,
        MemoryClassificationReason memoryClassificationReason,
        OutputDiagnosticsStatus outputDiagnosticsStatus,
        long executionTimeMs,
        Boolean stdoutMatchedNormalized
) {
    public ExecutionResult {
        Objects.requireNonNull(outcome, "outcome must not be null");
        stdoutExcerpt = stdoutExcerpt == null ? "" : stdoutExcerpt;
        stderrExcerpt = stderrExcerpt == null ? "" : stderrExcerpt;
        statusMessage = statusMessage == null ? "" : statusMessage;
        memoryClassificationReason = memoryClassificationReason != null
                ? memoryClassificationReason
                : MemoryClassificationReason.NONE;
        if (outputDiagnosticsStatus == null) {
            boolean rawOverflow = outcome == ExecutionOutcome.OUTPUT_LIMIT_EXCEEDED;
            outputDiagnosticsStatus = new OutputDiagnosticsStatus(
                    outputTruncated,
                    rawOverflow,
                    rawOverflow || outputTruncated
            );
        }
        outputTruncated = outputTruncated || outputDiagnosticsStatus.anyExcerptOrRawTruncation();
        executionTimeMs = Math.max(0L, executionTimeMs);
    }

    public ExecutionResult(
            ExecutionOutcome outcome,
            int exitCode,
            String stdoutExcerpt,
            String stderrExcerpt,
            String statusMessage,
            long rawStdoutBytes,
            long rawStderrBytes,
            boolean outputTruncated
    ) {
        this(
                outcome,
                exitCode,
                stdoutExcerpt,
                stderrExcerpt,
                statusMessage,
                rawStdoutBytes,
                rawStderrBytes,
                outputTruncated,
                MemoryClassificationReason.NONE,
                null,
                0L,
                null
        );
    }

    public boolean isSuccess() {
        return outcome == ExecutionOutcome.EXECUTION_SUCCESS;
    }

    public long totalRawBytes() {
        return rawStdoutBytes + rawStderrBytes;
    }
}
