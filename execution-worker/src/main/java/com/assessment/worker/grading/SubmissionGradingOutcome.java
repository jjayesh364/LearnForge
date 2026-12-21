package com.assessment.worker.grading;

/**
 * Submission-level terminal outcomes separating student pass/fail from compilation and infrastructure failures.
 */
public enum SubmissionGradingOutcome {
    PASSED,
    FAILED,
    COMPILATION_ERROR,
    TIME_LIMIT_EXCEEDED,
    SYSTEM_ERROR
}
