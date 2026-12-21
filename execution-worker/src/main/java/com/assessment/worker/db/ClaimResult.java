package com.assessment.worker.db;

import java.util.Objects;
import java.util.UUID;

/**
 * Result of attempting an atomic {@code FOR UPDATE SKIP LOCKED} job claim, including
 * single-transaction pending cancellation, invalid-job quarantine, and unknown commit outcomes.
 */
public record ClaimResult(
        Outcome outcome,
        ClaimedJob job,
        UUID jobId,
        long fencingToken,
        String detail
) {
    public enum Outcome {
        CLAIMED,
        EMPTY,
        CANCELLED_PENDING,
        QUARANTINED_INVALID,
        OUTCOME_UNKNOWN
    }

    public ClaimResult {
        Objects.requireNonNull(outcome, "outcome must not be null");
        if (outcome == Outcome.CLAIMED && job == null) {
            throw new IllegalArgumentException("CLAIMED result must carry ClaimedJob");
        }
        if (outcome != Outcome.CLAIMED && job != null) {
            throw new IllegalArgumentException("Non-CLAIMED result must not carry ClaimedJob");
        }
        detail = detail == null ? "" : detail;
    }

    public static ClaimResult claimed(ClaimedJob job) {
        return new ClaimResult(Outcome.CLAIMED, job, job.jobId(), job.fencingToken(), "CLAIMED");
    }

    public static ClaimResult empty() {
        return new ClaimResult(Outcome.EMPTY, null, null, 0L, "");
    }

    public static ClaimResult cancelledPending(UUID jobId, long fencingToken, String detail) {
        return new ClaimResult(Outcome.CANCELLED_PENDING, null, jobId, fencingToken, detail);
    }

    public static ClaimResult quarantined(UUID jobId, long fencingToken, String errorCode) {
        return new ClaimResult(Outcome.QUARANTINED_INVALID, null, jobId, fencingToken, errorCode);
    }

    public static ClaimResult unknown(UUID jobId, long fencingToken, String detail) {
        return new ClaimResult(Outcome.OUTCOME_UNKNOWN, null, jobId, fencingToken, detail);
    }
}
