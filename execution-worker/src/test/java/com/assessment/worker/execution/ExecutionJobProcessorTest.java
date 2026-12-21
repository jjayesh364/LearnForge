package com.assessment.worker.execution;

import com.assessment.worker.config.WorkerRuntimeConfig;
import com.assessment.worker.db.CancelOutcome;
import com.assessment.worker.db.ClaimResult;
import com.assessment.worker.db.ClaimedJob;
import com.assessment.worker.db.ExecutionJobRepository;
import com.assessment.worker.db.HeartbeatResult;
import com.assessment.worker.db.ProblemTestCaseSpec;
import com.assessment.worker.db.PublishOutcome;
import com.assessment.worker.execution.ExecutionJobProcessor.ProcessOutcome;
import com.assessment.worker.grading.GradedJobRequest;
import com.assessment.worker.grading.GradedSubmissionResult;
import com.assessment.worker.grading.GradedTestCaseOutcome;
import com.assessment.worker.grading.GradedTestCaseResult;
import com.assessment.worker.grading.SandboxGradingService;
import com.assessment.worker.grading.SubmissionGradingOutcome;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class ExecutionJobProcessorTest {

    private static WorkerRuntimeConfig testConfig() {
        return new WorkerRuntimeConfig(
                "worker-unit-1",
                2,
                Duration.ofMillis(25),
                Duration.ofMillis(100),
                Duration.ofMillis(40),
                Duration.ofSeconds(60),
                Duration.ofSeconds(15),
                Duration.ofSeconds(15),
                50,
                10
        );
    }

    private static ClaimedJob sampleJob() {
        UUID tcId = UUID.randomUUID();
        return new ClaimedJob(
                UUID.randomUUID(),
                UUID.randomUUID(),
                UUID.randomUUID(),
                3L,
                1,
                Instant.now(),
                "Main.java",
                "public class Main { public static void main(String[] args) { System.out.println(1); } }",
                100,
                1000,
                List.of(new ProblemTestCaseSpec(tcId, 1, true, 1, new byte[0], "1"))
        );
    }

    @Test
    void nonClaimedOutcomesNeverInvokeGradingOrSandbox() {
        ExecutionJobRepository repo = mock(ExecutionJobRepository.class);
        SandboxGradingService grading = mock(SandboxGradingService.class);
        ScheduledExecutorService scheduler = Executors.newScheduledThreadPool(1);
        try {
            ExecutionJobProcessor processor = new ExecutionJobProcessor(repo, grading, testConfig(), scheduler);

            when(repo.claimNextPendingJob("worker-unit-1")).thenReturn(ClaimResult.empty());
            assertEquals(ProcessOutcome.IDLE, processor.processOneJob());

            when(repo.claimNextPendingJob("worker-unit-1"))
                    .thenReturn(ClaimResult.cancelledPending(UUID.randomUUID(), 1L, "CANCELLED"));
            assertEquals(ProcessOutcome.CANCELLED_PENDING, processor.processOneJob());

            when(repo.claimNextPendingJob("worker-unit-1"))
                    .thenReturn(ClaimResult.quarantined(UUID.randomUUID(), 1L, "INVALID_SOURCE"));
            assertEquals(ProcessOutcome.QUARANTINED_INVALID, processor.processOneJob());

            when(repo.claimNextPendingJob("worker-unit-1"))
                    .thenReturn(ClaimResult.unknown(UUID.randomUUID(), 1L, "CLAIM_COMMIT_UNKNOWN"));
            assertEquals(ProcessOutcome.CLAIM_OUTCOME_UNKNOWN, processor.processOneJob());

            verifyNoInteractions(grading);
        } finally {
            scheduler.shutdownNow();
        }
    }

    @Test
    void claimedJobGradesAndPublishesWithFencing() {
        ExecutionJobRepository repo = mock(ExecutionJobRepository.class);
        SandboxGradingService grading = mock(SandboxGradingService.class);
        ScheduledExecutorService scheduler = Executors.newScheduledThreadPool(1);
        try {
            ClaimedJob job = sampleJob();
            when(repo.claimNextPendingJob("worker-unit-1")).thenReturn(ClaimResult.claimed(job));
            when(repo.markSubmissionRunning(job.jobId(), job.submissionId(), 3L, "worker-unit-1")).thenReturn(true);
            when(repo.renewLease(eq(job.jobId()), eq(3L), any())).thenReturn(HeartbeatResult.RENEWED);

            GradedSubmissionResult gradedResult = new GradedSubmissionResult(
                    job.jobId(),
                    3L,
                    SubmissionGradingOutcome.PASSED,
                    "Passed",
                    100,
                    true,
                    1,
                    1,
                    1L,
                    1L,
                    "",
                    List.of(),
                    CleanupStatus.CLEANUP_SUCCEEDED,
                    ""
            );
            when(grading.grade(any(GradedJobRequest.class), any(JobCancellationSignal.class))).thenReturn(gradedResult);
            when(repo.publishResultFenced(eq(job), eq("worker-unit-1"), eq(gradedResult), anyMap()))
                    .thenReturn(PublishOutcome.COMMITTED);

            ExecutionJobProcessor processor = new ExecutionJobProcessor(repo, grading, testConfig(), scheduler);
            assertEquals(ProcessOutcome.COMPLETED, processor.processOneJob());

            verify(repo).publishResultFenced(eq(job), eq("worker-unit-1"), eq(gradedResult), anyMap());
            verify(repo, never()).finalizeActiveCancellation(any(), any(), anyLong(), any());
        } finally {
            scheduler.shutdownNow();
        }
    }

    @Test
    void heartbeatLossCancelsSignalSkipsPublishAndFinalizesCancellation() {
        ExecutionJobRepository repo = mock(ExecutionJobRepository.class);
        SandboxGradingService grading = mock(SandboxGradingService.class);
        ScheduledExecutorService scheduler = Executors.newScheduledThreadPool(2);
        try {
            ClaimedJob job = sampleJob();
            when(repo.claimNextPendingJob("worker-unit-1")).thenReturn(ClaimResult.claimed(job));
            when(repo.markSubmissionRunning(job.jobId(), job.submissionId(), 3L, "worker-unit-1")).thenReturn(true);
            when(repo.renewLease(eq(job.jobId()), eq(3L), any())).thenReturn(HeartbeatResult.LEASE_LOST_OR_CANCELLED);
            when(repo.finalizeActiveCancellation(job.jobId(), job.submissionId(), 3L, "worker-unit-1"))
                    .thenReturn(CancelOutcome.CANCELLED);

            AtomicBoolean observedCancelled = new AtomicBoolean(false);
            CountDownLatch done = new CountDownLatch(1);
            when(grading.grade(any(GradedJobRequest.class), any(JobCancellationSignal.class)))
                    .thenAnswer(inv -> {
                        JobCancellationSignal sig = inv.getArgument(1);
                        long deadline = System.currentTimeMillis() + 2_000L;
                        while (!sig.isCancelled() && System.currentTimeMillis() < deadline) {
                            Thread.sleep(10L);
                        }
                        observedCancelled.set(sig.isCancelled());
                        done.countDown();
                        return new GradedSubmissionResult(
                                job.jobId(), 3L, SubmissionGradingOutcome.SYSTEM_ERROR,
                                "Cancelled", 0, false, 0, 1, 0L, 1L, "", List.of(),
                                CleanupStatus.CLEANUP_SUCCEEDED, ""
                        );
                    });

            ExecutionJobProcessor processor = new ExecutionJobProcessor(repo, grading, testConfig(), scheduler);
            assertEquals(ProcessOutcome.CANCELLED_ACTIVE, processor.processOneJob());
            assertTrue(observedCancelled.get());
            verify(repo, never()).publishResultFenced(any(), any(), any(), anyMap());
            verify(repo).finalizeActiveCancellation(job.jobId(), job.submissionId(), 3L, "worker-unit-1");
        } finally {
            scheduler.shutdownNow();
        }
    }

    @Test
    void processorNeverReportsCancelledActiveWhenCancelIsStaleOrUnknown() {
        ExecutionJobRepository repo = mock(ExecutionJobRepository.class);
        SandboxGradingService grading = mock(SandboxGradingService.class);
        ScheduledExecutorService scheduler = Executors.newScheduledThreadPool(2);
        try {
            ClaimedJob job = sampleJob();
            when(repo.claimNextPendingJob("worker-unit-1")).thenReturn(ClaimResult.claimed(job));

            // 1. Pre-sandbox loss where sweeper already requeued -> CANCEL_STALE_OR_SUPERSEDED, never invokes grading
            when(repo.markSubmissionRunning(job.jobId(), job.submissionId(), 3L, "worker-unit-1")).thenReturn(false);
            when(repo.finalizeActiveCancellation(job.jobId(), job.submissionId(), 3L, "worker-unit-1"))
                    .thenReturn(CancelOutcome.STALE_OR_SUPERSEDED);
            ExecutionJobProcessor processor = new ExecutionJobProcessor(repo, grading, testConfig(), scheduler);
            assertEquals(ProcessOutcome.CANCEL_STALE_OR_SUPERSEDED, processor.processOneJob());
            verifyNoInteractions(grading);

            // 2. Pre-sandbox loss with DB outage -> CANCEL_OUTCOME_UNKNOWN
            when(repo.finalizeActiveCancellation(job.jobId(), job.submissionId(), 3L, "worker-unit-1"))
                    .thenReturn(CancelOutcome.OUTCOME_UNKNOWN);
            assertEquals(ProcessOutcome.CANCEL_OUTCOME_UNKNOWN, processor.processOneJob());
            verifyNoInteractions(grading);

            // 3. Mid-execution heartbeat loss where finalizeActiveCancellation sees DB outage -> CANCEL_OUTCOME_UNKNOWN & no publish
            when(repo.markSubmissionRunning(job.jobId(), job.submissionId(), 3L, "worker-unit-1")).thenReturn(true);
            when(repo.renewLease(eq(job.jobId()), eq(3L), any())).thenReturn(HeartbeatResult.LEASE_LOST_OR_CANCELLED);
            when(repo.finalizeActiveCancellation(job.jobId(), job.submissionId(), 3L, "worker-unit-1"))
                    .thenReturn(CancelOutcome.OUTCOME_UNKNOWN);
            when(grading.grade(any(GradedJobRequest.class), any(JobCancellationSignal.class)))
                    .thenAnswer(inv -> {
                        JobCancellationSignal sig = inv.getArgument(1);
                        long deadline = System.currentTimeMillis() + 2_000L;
                        while (!sig.isCancelled() && System.currentTimeMillis() < deadline) {
                            Thread.sleep(10L);
                        }
                        return new GradedSubmissionResult(
                                job.jobId(), 3L, SubmissionGradingOutcome.SYSTEM_ERROR,
                                "Cancelled", 0, false, 0, 1, 0L, 1L, "", List.of(),
                                CleanupStatus.CLEANUP_SUCCEEDED, ""
                        );
                    });
            assertEquals(ProcessOutcome.CANCEL_OUTCOME_UNKNOWN, processor.processOneJob());
            verify(repo, never()).publishResultFenced(any(), any(), any(), anyMap());
        } finally {
            scheduler.shutdownNow();
        }
    }

    @Test
    void cancellationImmediatelyBeforeShortJobCompletesFinalizesAfterPublishRejection() {
        ExecutionJobRepository repo = mock(ExecutionJobRepository.class);
        SandboxGradingService grading = mock(SandboxGradingService.class);
        ScheduledExecutorService scheduler = Executors.newScheduledThreadPool(1);
        try {
            ClaimedJob job = sampleJob();
            when(repo.claimNextPendingJob("worker-unit-1")).thenReturn(ClaimResult.claimed(job));
            when(repo.markSubmissionRunning(job.jobId(), job.submissionId(), 3L, "worker-unit-1")).thenReturn(true);

            GradedSubmissionResult shortPassed = new GradedSubmissionResult(
                    job.jobId(), 3L, SubmissionGradingOutcome.PASSED,
                    "Passed", 100, true, 1, 1, 1L, 1L, "",
                    List.of(), CleanupStatus.CLEANUP_SUCCEEDED, ""
            );
            CountDownLatch gradingCompletedBeforeHeartbeat = new CountDownLatch(1);
            when(grading.grade(any(GradedJobRequest.class), any(JobCancellationSignal.class)))
                    .thenAnswer(inv -> {
                        gradingCompletedBeforeHeartbeat.countDown();
                        return shortPassed;
                    });

            // Simulate cancel_requested = TRUE committed just before publish (before 15s heartbeat fires)
            when(repo.publishResultFenced(eq(job), eq("worker-unit-1"), eq(shortPassed), anyMap()))
                    .thenReturn(PublishOutcome.STALE_OR_CANCELLED);
            when(repo.finalizeActiveCancellation(job.jobId(), job.submissionId(), 3L, "worker-unit-1"))
                    .thenReturn(CancelOutcome.CANCELLED);

            ExecutionJobProcessor processor = new ExecutionJobProcessor(repo, grading, testConfig(), scheduler);
            assertEquals(ProcessOutcome.CANCELLED_ACTIVE, processor.processOneJob());
            assertTrue(gradingCompletedBeforeHeartbeat.getCount() == 0);
            verify(repo).publishResultFenced(eq(job), eq("worker-unit-1"), eq(shortPassed), anyMap());
            verify(repo).finalizeActiveCancellation(job.jobId(), job.submissionId(), 3L, "worker-unit-1");

            // If publish rejection was actually lease loss / already finalized, never misreport CANCELLED_ACTIVE
            when(repo.finalizeActiveCancellation(job.jobId(), job.submissionId(), 3L, "worker-unit-1"))
                    .thenReturn(CancelOutcome.STALE_OR_SUPERSEDED);
            assertEquals(ProcessOutcome.STALE_NOT_PUBLISHED, processor.processOneJob());

            when(repo.finalizeActiveCancellation(job.jobId(), job.submissionId(), 3L, "worker-unit-1"))
                    .thenReturn(CancelOutcome.ALREADY_FINALIZED);
            assertEquals(ProcessOutcome.STALE_NOT_PUBLISHED, processor.processOneJob());

            when(repo.finalizeActiveCancellation(job.jobId(), job.submissionId(), 3L, "worker-unit-1"))
                    .thenReturn(CancelOutcome.OUTCOME_UNKNOWN);
            assertEquals(ProcessOutcome.CANCEL_OUTCOME_UNKNOWN, processor.processOneJob());
        } finally {
            scheduler.shutdownNow();
        }
    }

    @Test
    void preSandboxCancellationFinalizesCleanlyWithoutGrading() {
        ExecutionJobRepository repo = mock(ExecutionJobRepository.class);
        SandboxGradingService grading = mock(SandboxGradingService.class);
        ScheduledExecutorService scheduler = Executors.newScheduledThreadPool(1);
        try {
            ClaimedJob job = sampleJob();
            when(repo.claimNextPendingJob("worker-unit-1")).thenReturn(ClaimResult.claimed(job));
            when(repo.markSubmissionRunning(job.jobId(), job.submissionId(), 3L, "worker-unit-1")).thenReturn(false);
            when(repo.finalizeActiveCancellation(job.jobId(), job.submissionId(), 3L, "worker-unit-1"))
                    .thenReturn(CancelOutcome.CANCELLED);

            ExecutionJobProcessor processor = new ExecutionJobProcessor(repo, grading, testConfig(), scheduler);
            assertEquals(ProcessOutcome.CANCELLED_ACTIVE, processor.processOneJob());
            verifyNoInteractions(grading);
            verify(repo, never()).publishResultFenced(any(), any(), any(), anyMap());
        } finally {
            scheduler.shutdownNow();
        }
    }

    @Test
    void normalFailedJobPublishesCompletedWithoutCallingCancellation() {
        ExecutionJobRepository repo = mock(ExecutionJobRepository.class);
        SandboxGradingService grading = mock(SandboxGradingService.class);
        ScheduledExecutorService scheduler = Executors.newScheduledThreadPool(1);
        try {
            ClaimedJob job = sampleJob();
            when(repo.claimNextPendingJob("worker-unit-1")).thenReturn(ClaimResult.claimed(job));
            when(repo.markSubmissionRunning(job.jobId(), job.submissionId(), 3L, "worker-unit-1")).thenReturn(true);

            GradedSubmissionResult failedResult = new GradedSubmissionResult(
                    job.jobId(),
                    3L,
                    SubmissionGradingOutcome.FAILED,
                    "Wrong Answer",
                    0,
                    false,
                    0,
                    1,
                    0L,
                    1L,
                    "",
                    List.of(new GradedTestCaseResult(
                            job.testCases().get(0).testCaseId().toString(), 1, true, 1,
                            GradedTestCaseOutcome.WRONG_ANSWER, false, 5L, 0,
                            MemoryClassificationReason.NONE, OutputDiagnosticsStatus.clean(false),
                            "", "2", "1", "")),
                    CleanupStatus.CLEANUP_SUCCEEDED,
                    ""
            );
            when(grading.grade(any(GradedJobRequest.class), any(JobCancellationSignal.class))).thenReturn(failedResult);
            when(repo.publishResultFenced(eq(job), eq("worker-unit-1"), eq(failedResult), anyMap()))
                    .thenReturn(PublishOutcome.COMMITTED);

            ExecutionJobProcessor processor = new ExecutionJobProcessor(repo, grading, testConfig(), scheduler);
            assertEquals(ProcessOutcome.COMPLETED, processor.processOneJob());
            verify(repo).publishResultFenced(eq(job), eq("worker-unit-1"), eq(failedResult), anyMap());
            verify(repo, never()).finalizeActiveCancellation(any(), any(), anyLong(), any());
        } finally {
            scheduler.shutdownNow();
        }
    }
}
