package com.assessment.worker.db;

import java.util.Objects;
import java.util.UUID;

/**
 * Recorded stale-lease transition intent captured prior to {@code COMMIT} for deterministic
 * post-error read-back reconciliation.
 */
public record SweepIntent(
        UUID jobId,
        UUID submissionId,
        long expectedOldToken,
        int oldAttemptCount,
        Action action,
        UUID deterministicAuditId
) {
    public enum Action {
        REQUEUE,
        CANCEL,
        DEAD_LETTER
    }

    public SweepIntent {
        Objects.requireNonNull(jobId, "jobId must not be null");
        Objects.requireNonNull(submissionId, "submissionId must not be null");
        Objects.requireNonNull(action, "action must not be null");
    }
}
