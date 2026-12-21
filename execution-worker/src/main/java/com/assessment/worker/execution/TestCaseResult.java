package com.assessment.worker.execution;

import java.util.Objects;

/**
 * Outcome and bounded captured output for one test case executed inside the sandbox job.
 */
public record TestCaseResult(
        String testCaseId,
        ExecutionResult executionResult
) {
    public TestCaseResult {
        if (testCaseId == null || testCaseId.isBlank()) {
            throw new IllegalArgumentException("testCaseId must not be blank");
        }
        Objects.requireNonNull(executionResult, "executionResult must not be null");
    }

    public ExecutionOutcome outcome() {
        return executionResult.outcome();
    }
}
