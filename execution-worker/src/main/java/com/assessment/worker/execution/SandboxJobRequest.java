package com.assessment.worker.execution;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Immutable input describing a claimed submission execution job.
 */
public record SandboxJobRequest(
        UUID jobId,
        Long fencingToken,
        String mainJavaSource,
        List<JobTestCase> testCases
) {
    public SandboxJobRequest {
        // Defer structural limit validation to SandboxJobOrchestrator while bounding copy size and rejecting null items.
        testCases = testCases == null ? null : copySafely(testCases);
    }

    private static List<JobTestCase> copySafely(List<JobTestCase> input) {
        int maxRetained = SandboxJobOrchestrator.MAX_TEST_CASES + 1;
        List<JobTestCase> bounded = new ArrayList<>(Math.min(input.size(), maxRetained));
        for (JobTestCase tc : input) {
            if (tc == null) {
                throw new IllegalArgumentException("testCases must not contain null entries");
            }
            if (bounded.size() < maxRetained) {
                bounded.add(tc);
            } else {
                break;
            }
        }
        return List.copyOf(bounded);
    }
}
