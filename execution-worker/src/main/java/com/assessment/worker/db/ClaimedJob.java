package com.assessment.worker.db;

import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * Validated, actively leased execution job owned exclusively under {@code fencingToken}.
 */
public record ClaimedJob(
        UUID jobId,
        UUID submissionId,
        UUID problemId,
        long fencingToken,
        int attemptCount,
        Instant jobStartedAt,
        String fileName,
        String sourceCode,
        int passingScorePercent,
        int timeLimitMs,
        List<ProblemTestCaseSpec> testCases
) {
    public ClaimedJob {
        Objects.requireNonNull(jobId, "jobId must not be null");
        Objects.requireNonNull(submissionId, "submissionId must not be null");
        Objects.requireNonNull(problemId, "problemId must not be null");
        Objects.requireNonNull(jobStartedAt, "jobStartedAt must not be null");
        Objects.requireNonNull(fileName, "fileName must not be null");
        Objects.requireNonNull(sourceCode, "sourceCode must not be null");
        testCases = testCases == null ? List.of() : List.copyOf(testCases);
    }
}
