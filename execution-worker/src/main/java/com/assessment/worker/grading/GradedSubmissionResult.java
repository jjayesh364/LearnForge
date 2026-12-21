package com.assessment.worker.grading;

import com.assessment.worker.execution.CleanupStatus;

import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * Internal worker grading outcome retaining full internal diagnostics while providing explicit
 * projection to {@link StudentSubmissionView}.
 */
public record GradedSubmissionResult(
        UUID jobId,
        Long fencingToken,
        SubmissionGradingOutcome outcome,
        String statusMessage,
        int scorePercent,
        boolean passed,
        int passedCount,
        int totalCount,
        long earnedWeight,
        long totalWeight,
        String compilerOutput,
        List<GradedTestCaseResult> testCaseResults,
        CleanupStatus cleanupStatus,
        String cleanupFailureMessage
) {
    public GradedSubmissionResult {
        Objects.requireNonNull(outcome, "outcome must not be null");
        Objects.requireNonNull(cleanupStatus, "cleanupStatus must not be null");
        statusMessage = statusMessage == null ? "" : statusMessage;
        compilerOutput = compilerOutput == null ? "" : compilerOutput;
        testCaseResults = testCaseResults == null ? List.of() : List.copyOf(testCaseResults);
        cleanupFailureMessage = cleanupFailureMessage == null ? "" : cleanupFailureMessage;
    }

    public StudentSubmissionView toStudentView() {
        List<StudentTestCaseView> studentCases = testCaseResults.stream()
                .map(GradedTestCaseResult::toStudentView)
                .toList();
        return new StudentSubmissionView(
                outcome,
                scorePercent,
                passed,
                passedCount,
                totalCount,
                earnedWeight,
                totalWeight,
                compilerOutput,
                studentCases
        );
    }
}
