package com.assessment.worker.grading;

import java.util.Objects;

/**
 * Student-facing view for {@code isPublic = true} test cases, exposing all approved public fields.
 */
public record PublicStudentTestCaseView(
        int caseOrder,
        int weight,
        boolean passed,
        GradedTestCaseOutcome outcome,
        Long executionTimeMs,
        String input,
        String expectedOutput,
        String actualOutputExcerpt,
        String errorExcerpt
) implements StudentTestCaseView {
    public PublicStudentTestCaseView {
        Objects.requireNonNull(outcome, "outcome must not be null");
        input = input == null ? "" : input;
        expectedOutput = expectedOutput == null ? "" : expectedOutput;
        actualOutputExcerpt = actualOutputExcerpt == null ? "" : actualOutputExcerpt;
        errorExcerpt = errorExcerpt == null ? "" : errorExcerpt;
    }
}
