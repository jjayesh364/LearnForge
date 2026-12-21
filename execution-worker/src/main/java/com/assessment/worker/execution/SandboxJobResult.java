package com.assessment.worker.execution;

import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * Immutable aggregated result of executing one submission job in the isolated worker.
 * Preserves compilation outcome, individual sequential test outcomes, and explicit cleanup state
 * without weighted grading or scoring logic.
 */
public record SandboxJobResult(
        UUID jobId,
        JobOutcome outcome,
        String statusMessage,
        CompilationResult compilationResult,
        List<TestCaseResult> testResults,
        CleanupStatus cleanupStatus,
        String cleanupFailureMessage
) {
    public SandboxJobResult {
        Objects.requireNonNull(outcome, "outcome must not be null");
        Objects.requireNonNull(cleanupStatus, "cleanupStatus must not be null");
        statusMessage = statusMessage == null ? "" : statusMessage;
        testResults = testResults == null ? List.of() : List.copyOf(testResults);
        cleanupFailureMessage = cleanupFailureMessage == null ? "" : cleanupFailureMessage;
    }

    public boolean isCompletedWithoutInfraOrCleanupFailure() {
        return outcome == JobOutcome.COMPLETED && cleanupStatus == CleanupStatus.CLEANUP_SUCCEEDED;
    }
}
