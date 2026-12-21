package com.assessment.worker.db;

import java.time.Instant;

/**
 * Authoritative PostgreSQL read-back snapshot used to reconcile ambiguous {@code COMMIT} outcomes.
 */
record ReconciliationState(
        String jobStatus,
        long fencingToken,
        String workerId,
        boolean cancelRequested,
        String lastErrorCode,
        Instant lockedUntil,
        Instant dbNow,
        String submissionStatus,
        Instant submissionCompletedAt,
        int resultCount
) {
}
