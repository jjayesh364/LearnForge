package com.assessment.worker.grading;

import java.util.List;
import java.util.Objects;

/**
 * Student-facing projection containing weighted score results, sanitized compiler diagnostics,
 * full public test case details, and redacted hidden test summaries.
 */
public record StudentSubmissionView(
        SubmissionGradingOutcome outcome,
        int scorePercent,
        boolean passed,
        int passedCount,
        int totalCount,
        long earnedWeight,
        long totalWeight,
        String compilerOutput,
        List<StudentTestCaseView> testCases
) {
    public StudentSubmissionView {
        Objects.requireNonNull(outcome, "outcome must not be null");
        compilerOutput = compilerOutput == null ? "" : compilerOutput;
        testCases = testCases == null ? List.of() : List.copyOf(testCases);
    }
}
