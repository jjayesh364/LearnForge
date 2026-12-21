package com.assessment.worker.db;

/**
 * Aggregated bounded stale-lease sweep metrics across short batch transactions.
 */
public record SweepSummary(
        int batchesProcessed,
        int requeuedCount,
        int cancelledCount,
        int deadLetteredCount,
        boolean unknownCommitEncountered,
        boolean rolledBackCommitEncountered
) {
    public SweepSummary(
            int batchesProcessed,
            int requeuedCount,
            int cancelledCount,
            int deadLetteredCount,
            boolean unknownCommitEncountered
    ) {
        this(batchesProcessed, requeuedCount, cancelledCount, deadLetteredCount, unknownCommitEncountered, false);
    }
}
