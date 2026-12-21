package com.assessment.worker.db;

/**
 * Outcome of transactional cancellation finalization for an active lease.
 */
public enum CancelOutcome {
    CANCELLED,
    ALREADY_FINALIZED,
    STALE_OR_SUPERSEDED,
    OUTCOME_UNKNOWN
}
