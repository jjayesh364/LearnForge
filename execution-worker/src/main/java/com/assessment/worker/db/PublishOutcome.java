package com.assessment.worker.db;

/**
 * Outcome of transactional fenced result publication (including ambiguous COMMIT reconciliation).
 */
public enum PublishOutcome {
    COMMITTED,
    ALREADY_COMMITTED,
    STALE_OR_CANCELLED,
    COMMIT_OUTCOME_UNKNOWN
}
