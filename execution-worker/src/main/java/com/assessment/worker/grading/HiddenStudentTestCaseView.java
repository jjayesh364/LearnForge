package com.assessment.worker.grading;

import java.util.Objects;

/**
 * Student-facing view for {@code isPublic = false} hidden test cases.
 * Physically omits {@code input}, {@code expectedOutput}, {@code actualOutputExcerpt}, and {@code errorExcerpt}.
 */
public record HiddenStudentTestCaseView(
        int caseOrder,
        int weight,
        boolean passed,
        GradedTestCaseOutcome outcome,
        Long executionTimeMs
) implements StudentTestCaseView {
    public HiddenStudentTestCaseView {
        Objects.requireNonNull(outcome, "outcome must not be null");
    }
}
