package com.assessment.worker.docker;

import java.time.Duration;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Semaphore;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.LongSupplier;

/**
 * Worker-wide concurrency bulkhead shared across all sandbox jobs using the execution Docker transport.
 *
 * <p>Enforces zero queuing ({@link Semaphore#tryAcquire()}), retains permits strictly until the
 * underlying HTTP task has unwound and closed its lease, detects stuck aborted calls, and
 * transitions worker admission health cleanly without prematurely releasing active permits.</p>
 */
public final class WorkerExecBulkhead {

    public static final int DEFAULT_MAX_GLOBAL_EXEC_OPS = 12;
    public static final Duration DEFAULT_STUCK_GRACE_WINDOW = Duration.ofSeconds(2);

    public enum WorkerHealthStatus {
        HEALTHY,
        DEGRADED,
        UNHEALTHY
    }

    public record HealthSnapshot(
            WorkerHealthStatus status,
            int maxPermits,
            int activePermits,
            int availablePermits,
            int stuckOperations,
            boolean acceptingNewJobs
    ) {
    }

    private record ActiveCall(
            long slotId,
            String operation,
            long startedNanos,
            InFlightHttpCallHandle handle
    ) {
    }

    public final class PermitLease implements AutoCloseable {
        private final long slotId;
        private final AtomicBoolean released = new AtomicBoolean(false);

        private PermitLease(long slotId) {
            this.slotId = slotId;
        }

        /**
         * Releases this permit back to the worker-wide bulkhead once. Must only be called in the
         * transport task's {@code finally} block after the HTTP/socket call has finished unwinding.
         */
        @Override
        public void close() {
            if (released.compareAndSet(false, true)) {
                activeCalls.remove(slotId);
                permits.release();
            }
        }
    }

    private final int maxPermits;
    private final long stuckGraceNanos;
    private final int degradeThreshold;
    private final int haltThreshold;
    private final LongSupplier nanoTimeSource;
    private final Semaphore permits;
    private final ConcurrentHashMap<Long, ActiveCall> activeCalls = new ConcurrentHashMap<>();
    private final AtomicLong slotSequence = new AtomicLong();
    private final AtomicBoolean halted = new AtomicBoolean(false);

    public WorkerExecBulkhead(int maxPermits) {
        this(
                maxPermits,
                DEFAULT_STUCK_GRACE_WINDOW,
                Math.max(1, Math.min(2, (maxPermits + 2) / 3)),
                Math.max(1, (maxPermits + 2) / 3),
                System::nanoTime
        );
    }

    public WorkerExecBulkhead(
            int maxPermits,
            Duration stuckGraceWindow,
            int degradeThreshold,
            int haltThreshold,
            LongSupplier nanoTimeSource
    ) {
        if (maxPermits < 1) {
            throw new IllegalArgumentException("maxPermits must be >= 1");
        }
        Objects.requireNonNull(stuckGraceWindow, "stuckGraceWindow must not be null");
        if (stuckGraceWindow.isNegative()) {
            throw new IllegalArgumentException("stuckGraceWindow must not be negative");
        }
        if (degradeThreshold < 1 || haltThreshold < degradeThreshold) {
            throw new IllegalArgumentException("Invalid thresholds: degrade=" + degradeThreshold + ", halt=" + haltThreshold);
        }
        this.maxPermits = maxPermits;
        this.stuckGraceNanos = stuckGraceWindow.toNanos();
        this.degradeThreshold = degradeThreshold;
        this.haltThreshold = haltThreshold;
        this.nanoTimeSource = Objects.requireNonNull(nanoTimeSource, "nanoTimeSource must not be null");
        this.permits = new Semaphore(maxPermits);
    }

    public static int computePermitsFromMaxConnections(int maxConnections) {
        if (maxConnections <= 1) {
            return 1;
        }
        int headroom = Math.max(1, maxConnections / 4);
        return Math.max(1, Math.min(DEFAULT_MAX_GLOBAL_EXEC_OPS, maxConnections - headroom));
    }

    /**
     * Attempts zero-wait non-queuing permit acquisition. Never blocks and never releases permits
     * on behalf of callers until {@link PermitLease#close()} executes.
     */
    public Optional<PermitLease> tryAcquire(String operation, InFlightHttpCallHandle handle) {
        Objects.requireNonNull(handle, "handle must not be null");
        evaluateAndUpdateHealth();
        if (halted.get()) {
            return Optional.empty();
        }
        if (!permits.tryAcquire()) {
            return Optional.empty();
        }
        if (halted.get()) {
            permits.release();
            return Optional.empty();
        }
        long id = slotSequence.incrementAndGet();
        activeCalls.put(id, new ActiveCall(
                id,
                operation == null ? "docker-exec" : operation,
                nanoTimeSource.getAsLong(),
                handle
        ));
        return Optional.of(new PermitLease(id));
    }

    public boolean isAcceptingNewJobs() {
        return evaluateAndUpdateHealth().acceptingNewJobs();
    }

    public HealthSnapshot healthSnapshot() {
        return evaluateAndUpdateHealth();
    }

    private HealthSnapshot evaluateAndUpdateHealth() {
        long now = nanoTimeSource.getAsLong();
        int stuck = 0;
        for (ActiveCall call : activeCalls.values()) {
            InFlightHttpCallHandle h = call.handle();
            if (h.isAborted() && (now - h.abortTriggeredNanos()) > stuckGraceNanos) {
                stuck++;
            }
        }
        if (stuck >= haltThreshold) {
            halted.set(true);
        }
        WorkerHealthStatus status;
        if (halted.get() || stuck >= haltThreshold) {
            status = WorkerHealthStatus.UNHEALTHY;
        } else if (stuck >= degradeThreshold) {
            status = WorkerHealthStatus.DEGRADED;
        } else {
            status = WorkerHealthStatus.HEALTHY;
        }
        int available = permits.availablePermits();
        int active = Math.max(0, maxPermits - available);
        return new HealthSnapshot(status, maxPermits, active, available, stuck, !halted.get());
    }
}
