package com.assessment.worker.grading;

/**
 * Per-test-case grading outcome persisted/projected per the approved M2 plan.
 */
public enum GradedTestCaseOutcome {
    PASSED,
    WRONG_ANSWER,
    TIME_LIMIT_EXCEEDED,
    MEMORY_LIMIT_EXCEEDED,
    RUNTIME_ERROR,
    SKIPPED
}
