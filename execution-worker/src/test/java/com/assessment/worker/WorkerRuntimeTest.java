package com.assessment.worker;

import com.assessment.worker.config.WorkerRuntimeConfig;
import com.assessment.worker.db.ClaimResult;
import com.assessment.worker.db.ExecutionJobRepository;
import com.assessment.worker.db.SweepSummary;
import com.assessment.worker.docker.OrphanContainerReaper;
import com.assessment.worker.docker.WorkerExecBulkhead;
import com.assessment.worker.grading.SandboxGradingService;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class WorkerRuntimeTest {

    @Test
    void nextBackoffDoublesAndCapsAtMax() {
        assertEquals(500L, WorkerRuntime.nextBackoff(250L, 2_000L));
        assertEquals(1_000L, WorkerRuntime.nextBackoff(500L, 2_000L));
        assertEquals(2_000L, WorkerRuntime.nextBackoff(1_000L, 2_000L));
        assertEquals(2_000L, WorkerRuntime.nextBackoff(2_000L, 2_000L));
    }

    @Test
    void runtimeRunsStartupReapPollsWithinConcurrencyAndShutdownReapsCleanly() throws Exception {
        WorkerRuntimeConfig cfg = new WorkerRuntimeConfig(
                "worker-runtime-unit-1",
                2,
                Duration.ofMillis(25),
                Duration.ofMillis(100),
                Duration.ofSeconds(15),
                Duration.ofSeconds(60),
                Duration.ofMillis(60),
                Duration.ofMillis(60),
                50,
                5
        );
        ExecutionJobRepository repo = mock(ExecutionJobRepository.class);
        SandboxGradingService grading = mock(SandboxGradingService.class);
        OrphanContainerReaper reaper = mock(OrphanContainerReaper.class);
        WorkerExecBulkhead bulkhead = new WorkerExecBulkhead(8);

        CountDownLatch polled = new CountDownLatch(3);
        when(repo.claimNextPendingJob(anyString())).thenAnswer(inv -> {
            polled.countDown();
            return ClaimResult.empty();
        });
        CountDownLatch swept = new CountDownLatch(1);
        when(repo.sweepStaleLeases(anyInt(), anyInt())).thenAnswer(inv -> {
            swept.countDown();
            return new SweepSummary(0, 0, 0, 0, false);
        });
        AtomicInteger closed = new AtomicInteger(0);

        try (WorkerRuntime runtime = new WorkerRuntime(
                cfg,
                repo,
                grading,
                reaper,
                bulkhead,
                List.of(() -> closed.incrementAndGet())
        )) {
            runtime.start();
            assertTrue(runtime.isRunning());
            assertTrue(polled.await(2, TimeUnit.SECONDS));
            assertTrue(swept.await(2, TimeUnit.SECONDS));
        }

        verify(reaper).reapAtStartup(any());
        verify(reaper, atLeastOnce()).reapOnShutdown();
        assertEquals(1, closed.get());
    }
}
