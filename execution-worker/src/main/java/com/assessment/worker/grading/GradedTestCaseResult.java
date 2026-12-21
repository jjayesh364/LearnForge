package com.assessment.worker.grading;

import com.assessment.worker.execution.MemoryClassificationReason;
import com.assessment.worker.execution.OutputDiagnosticsStatus;

import java.util.Objects;

/**
 * Internal worker/faculty per-test-case grading record. Never serialized directly to student APIs.
 * Contains bounded ({@code <= 16 KB}) diagnostic excerpts only; full comparison stdout is never retained.
 */
public record GradedTestCaseResult(
        String testCaseId,
        int caseOrder,
        boolean isPublic,
        int weight,
        GradedTestCaseOutcome outcome,
        boolean passed,
        Long executionTimeMs,
        Integer exitCode,
        MemoryClassificationReason memoryClassificationReason,
        OutputDiagnosticsStatus outputDiagnosticsStatus,
        String input,
        String expectedOutput,
        String actualOutputExcerpt,
        String errorExcerpt
) {
    public GradedTestCaseResult {
        if (testCaseId == null || testCaseId.isBlank()) {
            throw new IllegalArgumentException("testCaseId must not be blank");
        }
        Objects.requireNonNull(outcome, "outcome must not be null");
        memoryClassificationReason = memoryClassificationReason != null
                ? memoryClassificationReason
                : MemoryClassificationReason.NONE;
        outputDiagnosticsStatus = outputDiagnosticsStatus != null
                ? outputDiagnosticsStatus
                : OutputDiagnosticsStatus.clean(false);
        input = input == null ? "" : input;
        expectedOutput = expectedOutput == null ? "" : expectedOutput;
        actualOutputExcerpt = actualOutputExcerpt == null ? "" : actualOutputExcerpt;
        errorExcerpt = errorExcerpt == null ? "" : errorExcerpt;
    }

    public StudentTestCaseView toStudentView() {
        if (isPublic) {
            return new PublicStudentTestCaseView(
                    caseOrder,
                    weight,
                    passed,
                    outcome,
                    executionTimeMs,
                    input,
                    expectedOutput,
                    actualOutputExcerpt,
                    errorExcerpt
            );
        }
        return new HiddenStudentTestCaseView(
                caseOrder,
                weight,
                passed,
                outcome,
                executionTimeMs
        );
    }
}
