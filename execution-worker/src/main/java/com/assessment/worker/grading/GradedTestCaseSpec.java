package com.assessment.worker.grading;

import com.assessment.worker.execution.JobDeadline;
import com.assessment.worker.execution.JobTestCase;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Arrays;

/**
 * Worker-internal specification for one public or hidden test case to execute and grade.
 * {@code expectedOutput} never leaves worker JVM memory.
 */
public record GradedTestCaseSpec(
        String testCaseId,
        int caseOrder,
        boolean isPublic,
        int weight,
        byte[] stdinBytes,
        String expectedOutput,
        Duration timeout
) {
    public static final int MAX_EXPECTED_OUTPUT_BYTES = 65_536;

    public GradedTestCaseSpec {
        if (stdinBytes != null) {
            stdinBytes = stdinBytes.length <= JobTestCase.MAX_STDIN_BYTES_PER_TEST
                    ? stdinBytes.clone()
                    : Arrays.copyOf(stdinBytes, JobTestCase.MAX_STDIN_BYTES_PER_TEST + 1);
        }
    }

    public static GradedTestCaseSpec publicCase(
            String testCaseId,
            int caseOrder,
            int weight,
            String stdin,
            String expectedOutput
    ) {
        return of(testCaseId, caseOrder, true, weight, stdin, expectedOutput, JobDeadline.DEFAULT_TEST_TIMEOUT);
    }

    public static GradedTestCaseSpec hiddenCase(
            String testCaseId,
            int caseOrder,
            int weight,
            String stdin,
            String expectedOutput
    ) {
        return of(testCaseId, caseOrder, false, weight, stdin, expectedOutput, JobDeadline.DEFAULT_TEST_TIMEOUT);
    }

    public static GradedTestCaseSpec of(
            String testCaseId,
            int caseOrder,
            boolean isPublic,
            int weight,
            String stdin,
            String expectedOutput,
            Duration timeout
    ) {
        byte[] bytes = stdin == null || stdin.isEmpty()
                ? null
                : (stdin.length() > JobTestCase.MAX_STDIN_BYTES_PER_TEST
                        ? new byte[JobTestCase.MAX_STDIN_BYTES_PER_TEST + 1]
                        : stdin.getBytes(StandardCharsets.UTF_8));
        return new GradedTestCaseSpec(testCaseId, caseOrder, isPublic, weight, bytes, expectedOutput, timeout);
    }

    @Override
    public byte[] stdinBytes() {
        if (stdinBytes == null) {
            return null;
        }
        return stdinBytes.length <= JobTestCase.MAX_STDIN_BYTES_PER_TEST
                ? stdinBytes.clone()
                : Arrays.copyOf(stdinBytes, JobTestCase.MAX_STDIN_BYTES_PER_TEST + 1);
    }

    String inputAsUtf8() {
        return stdinBytes == null ? "" : new String(stdinBytes, StandardCharsets.UTF_8);
    }
}
