package com.assessment.worker.docker;

import com.assessment.worker.docker.WorkerExecBulkhead.HealthSnapshot;
import com.assessment.worker.docker.WorkerExecBulkhead.PermitLease;
import com.assessment.worker.docker.WorkerExecBulkhead.WorkerHealthStatus;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class WorkerExecBulkheadTest {

    @Test
    void enforcesGlobalPermitLimitWithZeroQueueingAndIdempotentRelease() {
        assertEquals(12, WorkerExecBulkhead.computePermitsFromMaxConnections(16));
        assertEquals(6, WorkerExecBulkhead.computePermitsFromMaxConnections(8));

        WorkerExecBulkhead bulkhead = new WorkerExecBulkhead(12);
        List<PermitLease> acquired = new ArrayList<>();
        for (int i = 0; i < 12; i++) {
            Optional<PermitLease> lease = bulkhead.tryAcquire("exec-" + i, new InFlightHttpCallHandle());
            assertTrue(lease.isPresent(), "Expected permit " + i + " to be acquired");
            acquired.add(lease.get());
        }

        // 13th acquire across any job must fail immediately without queueing.
        assertTrue(bulkhead.tryAcquire("exec-overflow", new InFlightHttpCallHandle()).isEmpty());
        HealthSnapshot full = bulkhead.healthSnapshot();
        assertEquals(12, full.activePermits());
        assertEquals(0, full.availablePermits());

        // Closing one lease twice is idempotent and frees exactly 1 permit.
        acquired.get(0).close();
        acquired.get(0).close();
        assertEquals(1, bulkhead.healthSnapshot().availablePermits());

        for (int i = 1; i < acquired.size(); i++) {
            acquired.get(i).close();
        }
        assertEquals(12, bulkhead.healthSnapshot().availablePermits());
    }

    @Test
    void retainsPermitOnAbortUntilIoUnwindsAndTransitionsHealthToUnhealthyOnStuckThreshold() {
        AtomicLong clock = new AtomicLong(10_000_000_000L);
        WorkerExecBulkhead bulkhead = new WorkerExecBulkhead(
                12,
                Duration.ofSeconds(2),
                1,
                4,
                clock::get
        );

        assertEquals(WorkerHealthStatus.HEALTHY, bulkhead.healthSnapshot().status());
        assertTrue(bulkhead.isAcceptingNewJobs());

        List<InFlightHttpCallHandle> handles = new ArrayList<>();
        List<PermitLease> leases = new ArrayList<>();
        for (int i = 0; i < 4; i++) {
            InFlightHttpCallHandle h = new InFlightHttpCallHandle(clock::get);
            handles.add(h);
            leases.add(bulkhead.tryAcquire("exec-" + i, h).orElseThrow());
        }

        // Abort 1 handle: permit MUST stay occupied while I/O hasn't closed its lease.
        handles.get(0).abort();
        assertEquals(8, bulkhead.healthSnapshot().availablePermits());
        assertEquals(WorkerHealthStatus.HEALTHY, bulkhead.healthSnapshot().status()); // still inside 2s grace window

        // Advance past 2s stuck grace window -> DEGRADED (still accepting jobs).
        clock.addAndGet(Duration.ofMillis(2_100).toNanos());
        HealthSnapshot degraded = bulkhead.healthSnapshot();
        assertEquals(WorkerHealthStatus.DEGRADED, degraded.status());
        assertEquals(1, degraded.stuckOperations());
        assertTrue(degraded.acceptingNewJobs());

        // Abort remaining 3 handles and exceed grace window -> 4 stuck => UNHEALTHY & admission halted!
        for (int i = 1; i < 4; i++) {
            handles.get(i).abort();
        }
        clock.addAndGet(Duration.ofMillis(2_100).toNanos());

        HealthSnapshot unhealthy = bulkhead.healthSnapshot();
        assertEquals(WorkerHealthStatus.UNHEALTHY, unhealthy.status());
        assertEquals(4, unhealthy.stuckOperations());
        assertFalse(unhealthy.acceptingNewJobs());
        assertFalse(bulkhead.isAcceptingNewJobs());

        // New jobs cannot acquire permits even though 8 permits remain unused.
        assertTrue(bulkhead.tryAcquire("new-job", new InFlightHttpCallHandle(clock::get)).isEmpty());

        leases.forEach(PermitLease::close);
    }
}
