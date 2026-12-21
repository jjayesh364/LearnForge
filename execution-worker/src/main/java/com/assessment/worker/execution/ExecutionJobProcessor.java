package com.assessment.worker.execution;

import com.assessment.worker.config.WorkerRuntimeConfig;
import com.assessment.worker.db.ClaimResult;
import com.assessment.worker.db.ClaimedJob;
import com.assessment.worker.db.ExecutionJobRepository;
import com.assessment.worker.db.HeartbeatResult;
import com.assessment.worker.db.ProblemTestCaseSpec;
import com.assessment.worker.db.PublishOutcome;
import com.assessment.worker.grading.GradedJobRequest;
import com.assessment.worker.grading.GradedSubmissionResult;
import com.assessment.worker.grading.GradedTestCaseSpec;
import com.assessment.worker.grading.SandboxGradingService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Coordinates one claimed PostgreSQL execution job through fenced lease heartbeat,
 * cancellation/lease-loss signaling, sandbox grading, Docker teardown, and fenced publication.
 */
public class ExecutionJobProcessor {

    private static final Logger log = LoggerFactory.getLogger(ExecutionJobProcessor.class);
    private static final long MAX_TOTAL_LEASE_SECONDS = 120L;

    public enum ProcessOutcome {
        IDLE,
        COMPLETED,
        CANCELLED_PENDING,
        CANCELLED_ACTIVE,
        CANCEL_STALE_OR_SUPERSEDED,
        CANCEL_OUTCOME_UNKNOWN,
        QUARANTINED_INVALID,
        STALE_NOT_PUBLISHED,
        CLAIM_OUTCOME_UNKNOWN,
        PUBLISH_OUTCOME_UNKNOWN
    }

    private final ExecutionJobRepository repository;
    private final SandboxGradingService gradingService;
    private final WorkerRuntimeConfig runtimeConfig;
    private final ScheduledExecutorService heartbeatScheduler;

    public ExecutionJobProcessor(
            ExecutionJobRepository repository,
            SandboxGradingService gradingService,
            WorkerRuntimeConfig runtimeConfig,
            ScheduledExecutorService heartbeatScheduler
    ) {
        this.repository = Objects.requireNonNull(repository, "repository must not be null");
        this.gradingService = Objects.requireNonNull(gradingService, "gradingService must not be null");
        this.runtimeConfig = Objects.requireNonNull(runtimeConfig, "runtimeConfig must not be null");
        this.heartbeatScheduler = Objects.requireNonNull(heartbeatScheduler, "heartbeatScheduler must not be null");
    }

    /**
     * Attempts to claim and process a single queued job. Never starts a Docker container without
     * confirmed lease ownership ({@link ClaimResult.Outcome#CLAIMED}).
     */
    public ProcessOutcome processOneJob() {
        ClaimResult claim = repository.claimNextPendingJob(runtimeConfig.workerInstanceId());
        return switch (claim.outcome()) {
            case EMPTY -> ProcessOutcome.IDLE;
            case CANCELLED_PENDING -> ProcessOutcome.CANCELLED_PENDING;
            case QUARANTINED_INVALID -> ProcessOutcome.QUARANTINED_INVALID;
            case OUTCOME_UNKNOWN -> ProcessOutcome.CLAIM_OUTCOME_UNKNOWN;
            case CLAIMED -> executeClaimedJob(claim.job());
        };
    }

    ProcessOutcome executeClaimedJob(ClaimedJob job) {
        Objects.requireNonNull(job, "job must not be null");
        if (!repository.markSubmissionRunning(job.jobId(), job.submissionId(), job.fencingToken(), runtimeConfig.workerInstanceId())) {
            log.info("Job {} (token={}) lost lease or was cancelled before sandbox creation; reconciling cancellation state.",
                    job.jobId(), job.fencingToken());
            return mapCancelOutcome(
                    repository.finalizeActiveCancellation(
                            job.jobId(),
                            job.submissionId(),
                            job.fencingToken(),
                            runtimeConfig.workerInstanceId()
                    )
            );
        }

        JobCancellationSignal cancellationSignal = new JobCancellationSignal();
        AtomicInteger consecutiveHeartbeatDbErrors = new AtomicInteger(0);
        long intervalMs = Math.max(25L, runtimeConfig.heartbeatInterval().toMillis());
        Instant maxAllowedExpiry = job.jobStartedAt().plusSeconds(MAX_TOTAL_LEASE_SECONDS);

        ScheduledFuture<?> heartbeatFuture = heartbeatScheduler.scheduleAtFixedRate(
                () -> tickHeartbeat(job, maxAllowedExpiry, cancellationSignal, consecutiveHeartbeatDbErrors),
                intervalMs,
                intervalMs,
                TimeUnit.MILLISECONDS
        );

        try {
            Map<String, UUID> testCaseUuidById = new HashMap<>(job.testCases().size() * 2);
            List<GradedTestCaseSpec> gradedSpecs = new ArrayList<>(job.testCases().size());
            Duration testTimeout = Duration.ofMillis(job.timeLimitMs());
            for (ProblemTestCaseSpec spec : job.testCases()) {
                String idStr = spec.testCaseId().toString();
                testCaseUuidById.put(idStr, spec.testCaseId());
                gradedSpecs.add(new GradedTestCaseSpec(
                        idStr,
                        spec.caseOrder(),
                        spec.isPublic(),
                        spec.weight(),
                        spec.stdinBytes(),
                        spec.expectedOutput(),
                        testTimeout
                ));
            }

            GradedJobRequest request = new GradedJobRequest(
                    job.jobId(),
                    job.fencingToken(),
                    job.sourceCode(),
                    job.passingScorePercent(),
                    gradedSpecs
            );

            GradedSubmissionResult gradedResult = gradingService.grade(request, cancellationSignal);
            heartbeatFuture.cancel(false);

            if (cancellationSignal.isCancelled()) {
                log.info("Job {} (token={}) aborted due to cancellation/lease loss ({}); skipping publish.",
                        job.jobId(), job.fencingToken(), cancellationSignal.reason());
                return mapCancelOutcome(
                        repository.finalizeActiveCancellation(
                                job.jobId(),
                                job.submissionId(),
                                job.fencingToken(),
                                runtimeConfig.workerInstanceId()
                        )
                );
            }

            PublishOutcome publishOutcome = repository.publishResultFenced(
                    job,
                    runtimeConfig.workerInstanceId(),
                    gradedResult,
                    testCaseUuidById
            );
            return switch (publishOutcome) {
                case COMMITTED, ALREADY_COMMITTED -> ProcessOutcome.COMPLETED;
                case STALE_OR_CANCELLED -> {
                    com.assessment.worker.db.CancelOutcome cancelOutcome = repository.finalizeActiveCancellation(
                            job.jobId(),
                            job.submissionId(),
                            job.fencingToken(),
                            runtimeConfig.workerInstanceId()
                    );
                    if (cancelOutcome == com.assessment.worker.db.CancelOutcome.CANCELLED) {
                        log.info("Job {} (token={}) finalized active cancellation after fenced publish rejection.",
                                job.jobId(), job.fencingToken());
                        yield ProcessOutcome.CANCELLED_ACTIVE;
                    }
                    if (cancelOutcome == com.assessment.worker.db.CancelOutcome.OUTCOME_UNKNOWN) {
                        yield ProcessOutcome.CANCEL_OUTCOME_UNKNOWN;
                    }
                    yield ProcessOutcome.STALE_NOT_PUBLISHED;
                }
                case COMMIT_OUTCOME_UNKNOWN -> ProcessOutcome.PUBLISH_OUTCOME_UNKNOWN;
            };
        } finally {
            heartbeatFuture.cancel(false);
        }
    }

    private static ProcessOutcome mapCancelOutcome(com.assessment.worker.db.CancelOutcome cancelOutcome) {
        if (cancelOutcome == null) {
            return ProcessOutcome.CANCEL_OUTCOME_UNKNOWN;
        }
        return switch (cancelOutcome) {
            case CANCELLED -> ProcessOutcome.CANCELLED_ACTIVE;
            case ALREADY_FINALIZED, STALE_OR_SUPERSEDED -> ProcessOutcome.CANCEL_STALE_OR_SUPERSEDED;
            case OUTCOME_UNKNOWN -> ProcessOutcome.CANCEL_OUTCOME_UNKNOWN;
        };
    }

    private void tickHeartbeat(
            ClaimedJob job,
            Instant maxAllowedExpiry,
            JobCancellationSignal cancellationSignal,
            AtomicInteger consecutiveDbErrors
    ) {
        if (cancellationSignal.isCancelled()) {
            return;
        }
        try {
            HeartbeatResult result = repository.renewLease(job.jobId(), job.fencingToken(), maxAllowedExpiry);
            switch (result) {
                case RENEWED -> consecutiveDbErrors.set(0);
                case LEASE_LOST_OR_CANCELLED -> {
                    log.warn("Heartbeat lost lease or observed cancellation for job {} (token={}); killing sandbox.",
                            job.jobId(), job.fencingToken());
                    cancellationSignal.cancel("LEASE_LOST_OR_CANCELLED");
                }
                case TRANSIENT_DB_ERROR -> {
                    int errors = consecutiveDbErrors.incrementAndGet();
                    if (errors >= 2) {
                        log.error("Consecutive heartbeat DB failures ({}) for job {} (token={}); failing closed and aborting sandbox.",
                                errors, job.jobId(), job.fencingToken());
                        cancellationSignal.cancel("HEARTBEAT_DB_UNREACHABLE");
                    }
                }
            }
        } catch (RuntimeException ex) {
            int errors = consecutiveDbErrors.incrementAndGet();
            if (errors >= 2) {
                log.error("Heartbeat exception for job {} (token={}): {}; aborting sandbox.",
                        job.jobId(), job.fencingToken(), ex.getMessage());
                cancellationSignal.cancel("HEARTBEAT_EXCEPTION");
            }
        }
    }
}
