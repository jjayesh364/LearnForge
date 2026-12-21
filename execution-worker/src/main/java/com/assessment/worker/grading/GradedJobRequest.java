package com.assessment.worker.grading;

import java.util.List;
import java.util.UUID;

/**
 * Worker-internal submission grading request carrying source code, passing threshold,
 * and ordered public/hidden test specifications with private {@code expectedOutput} values.
 */
public record GradedJobRequest(
        UUID jobId,
        Long fencingToken,
        String mainJavaSource,
        int passingScorePercent,
        List<GradedTestCaseSpec> testCases
) {
    public GradedJobRequest {
        testCases = testCases == null ? null : List.copyOf(testCases);
    }
}
