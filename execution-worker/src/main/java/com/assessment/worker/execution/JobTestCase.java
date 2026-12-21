package com.assessment.worker.execution;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Arrays;

/**
 * Immutable input specification for a single sequential test-case run inside a sandbox job.
 */
public record JobTestCase(
        String testCaseId,
        byte[] stdinBytes,
        Duration timeout
) {
    public static final int MAX_TEST_CASE_ID_LENGTH = 128;
    public static final int MAX_STDIN_BYTES_PER_TEST = 65_536;
    public static final int MAX_TOTAL_STDIN_BYTES_PER_JOB = 524_288;

    public JobTestCase {
        if (stdinBytes != null) {
            // Bound defensive copying so an invalid oversized input never doubles large allocations before validation.
            stdinBytes = stdinBytes.length <= MAX_STDIN_BYTES_PER_TEST
                    ? stdinBytes.clone()
                    : Arrays.copyOf(stdinBytes, MAX_STDIN_BYTES_PER_TEST + 1);
        }
    }

    public static JobTestCase of(String testCaseId, String stdin) {
        return of(testCaseId, stdin, JobDeadline.DEFAULT_TEST_TIMEOUT);
    }

    public static JobTestCase of(String testCaseId, String stdin, Duration timeout) {
        byte[] bytes = encodeBoundedForConstruction(stdin);
        return new JobTestCase(testCaseId, bytes, timeout);
    }

    private static byte[] encodeBoundedForConstruction(String stdin) {
        if (stdin == null || stdin.isEmpty()) {
            return null;
        }
        // Every UTF-8 character encodes to >= 1 byte; avoid encoding giant strings before orchestrator validation.
        if (stdin.length() > MAX_STDIN_BYTES_PER_TEST) {
            return new byte[MAX_STDIN_BYTES_PER_TEST + 1];
        }
        return stdin.getBytes(StandardCharsets.UTF_8);
    }

    int stdinLength() {
        return stdinBytes == null ? 0 : stdinBytes.length;
    }

    @Override
    public byte[] stdinBytes() {
        if (stdinBytes == null) {
            return null;
        }
        return stdinBytes.length <= MAX_STDIN_BYTES_PER_TEST
                ? stdinBytes.clone()
                : Arrays.copyOf(stdinBytes, MAX_STDIN_BYTES_PER_TEST + 1);
    }
}
