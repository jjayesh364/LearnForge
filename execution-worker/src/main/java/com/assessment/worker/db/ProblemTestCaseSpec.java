package com.assessment.worker.db;

import java.util.Objects;
import java.util.UUID;

/**
 * Validated problem test-case specification loaded into worker JVM memory after job claiming.
 * Expected output remains strictly in worker memory and is never sent to sandbox containers.
 */
public record ProblemTestCaseSpec(
        UUID testCaseId,
        int caseOrder,
        boolean isPublic,
        int weight,
        byte[] stdinBytes,
        String expectedOutput
) {
    public ProblemTestCaseSpec {
        Objects.requireNonNull(testCaseId, "testCaseId must not be null");
        Objects.requireNonNull(expectedOutput, "expectedOutput must not be null");
        stdinBytes = stdinBytes == null ? new byte[0] : stdinBytes.clone();
    }

    @Override
    public byte[] stdinBytes() {
        return stdinBytes.clone();
    }
}
