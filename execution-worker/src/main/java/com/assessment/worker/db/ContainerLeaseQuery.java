package com.assessment.worker.db;

import java.util.Objects;
import java.util.UUID;

/**
 * Ownership and lease identity attributes extracted from sandbox container labels.
 */
public record ContainerLeaseQuery(
        UUID jobId,
        String workerInstanceId,
        long fencingToken
) {
    public ContainerLeaseQuery {
        Objects.requireNonNull(jobId, "jobId must not be null");
        if (workerInstanceId == null || workerInstanceId.isBlank()) {
            throw new IllegalArgumentException("workerInstanceId must not be blank");
        }
        if (fencingToken < 0) {
            throw new IllegalArgumentException("fencingToken must be non-negative");
        }
    }
}
