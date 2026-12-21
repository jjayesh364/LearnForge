package com.assessment.worker.db;

import com.assessment.worker.grading.GradedSubmissionResult;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

/**
 * Fenced PostgreSQL job leasing, heartbeat, sweeper, cancellation, and result persistence contract.
 */
public interface ExecutionJobRepository {

    ClaimResult claimNextPendingJob(String workerInstanceId);

    boolean markSubmissionRunning(UUID jobId, UUID submissionId, long fencingToken, String workerInstanceId);

    HeartbeatResult renewLease(UUID jobId, long fencingToken, Instant maxAllowedExpiry);

    CancelOutcome finalizeActiveCancellation(UUID jobId, UUID submissionId, long fencingToken, String workerInstanceId);

    PublishOutcome publishResultFenced(
            ClaimedJob job,
            String workerInstanceId,
            GradedSubmissionResult result,
            Map<String, UUID> testCaseUuidById
    );

    SweepSummary sweepStaleLeases(int batchSize, int maxBatches);
}
