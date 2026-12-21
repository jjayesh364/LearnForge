package com.assessment.worker.execution;

import java.time.Duration;
import java.util.Objects;
import java.util.function.LongSupplier;

/**
 * Monotonic deadline tracker enforcing the 45-second absolute job deadline,
 * 40-second execution cutoff, 5-second cleanup/persistence reserve, and per-test budget cap.
 */
public final class JobDeadline {

    public static final Duration DEFAULT_TEST_TIMEOUT = Duration.ofSeconds(2);
    public static final Duration ABSOLUTE_JOB_DEADLINE = Duration.ofSeconds(45);
    public static final Duration EXECUTION_CUTOFF = Duration.ofSeconds(40);
    public static final Duration CLEANUP_RESERVE = Duration.ofSeconds(5);

    private final LongSupplier nanoTimeSource;
    private final long executionDeadlineNanos;
    private final long hardDeadlineNanos;

    private JobDeadline(LongSupplier nanoTimeSource, long startNanos, Duration executionCutoff, Duration absoluteDeadline) {
        this.nanoTimeSource = Objects.requireNonNull(nanoTimeSource, "nanoTimeSource must not be null");
        Objects.requireNonNull(executionCutoff, "executionCutoff must not be null");
        Objects.requireNonNull(absoluteDeadline, "absoluteDeadline must not be null");
        if (executionCutoff.isZero() || executionCutoff.isNegative()
                || executionCutoff.compareTo(EXECUTION_CUTOFF) > 0) {
            throw new IllegalArgumentException("executionCutoff must be > 0 and <= 40s");
        }
        if (absoluteDeadline.compareTo(ABSOLUTE_JOB_DEADLINE) > 0
                || absoluteDeadline.minus(executionCutoff).compareTo(CLEANUP_RESERVE) < 0) {
            throw new IllegalArgumentException("absoluteDeadline must be <= 45s and preserve >= 5s cleanup reserve");
        }
        this.executionDeadlineNanos = startNanos + executionCutoff.toNanos();
        this.hardDeadlineNanos = startNanos + absoluteDeadline.toNanos();
    }

    public static JobDeadline startNow() {
        return startWith(System::nanoTime, EXECUTION_CUTOFF, ABSOLUTE_JOB_DEADLINE);
    }

    public static JobDeadline startNow(Duration executionCutoff, Duration absoluteDeadline) {
        return startWith(System::nanoTime, executionCutoff, absoluteDeadline);
    }

    public static JobDeadline startWith(LongSupplier nanoTimeSource, Duration executionCutoff, Duration absoluteDeadline) {
        long now = Objects.requireNonNull(nanoTimeSource, "nanoTimeSource must not be null").getAsLong();
        return new JobDeadline(nanoTimeSource, now, executionCutoff, absoluteDeadline);
    }

    public Duration remainingExecutionBudget() {
        long remaining = executionDeadlineNanos - nanoTimeSource.getAsLong();
        return remaining <= 0L ? Duration.ZERO : Duration.ofNanos(remaining);
    }

    public Duration remainingAbsoluteBudget() {
        long remaining = hardDeadlineNanos - nanoTimeSource.getAsLong();
        return remaining <= 0L ? Duration.ZERO : Duration.ofNanos(remaining);
    }

    public Duration effectiveTestTimeout(Duration requestedTestTimeout) {
        return capToExecutionBudget(requestedTestTimeout);
    }

    /**
     * Caps an execution-phase operation timeout against the remaining 40-second execution cutoff.
     * Returns {@link Duration#ZERO} whenever less than 1 millisecond remains so callers never invoke
     * millisecond-based Docker waits with a truncated {@code 0 ms} timeout.
     */
    public Duration capToExecutionBudget(Duration requestedTimeout) {
        return capToBudget(requestedTimeout, remainingExecutionBudget(), "requestedTimeout");
    }

    /**
     * Caps a cleanup/persistence operation timeout against the remaining 45-second absolute deadline.
     * Returns {@link Duration#ZERO} whenever less than 1 millisecond remains.
     */
    public Duration capToAbsoluteBudget(Duration requestedTimeout) {
        return capToBudget(requestedTimeout, remainingAbsoluteBudget(), "requestedTimeout");
    }

    private static Duration capToBudget(Duration requestedTimeout, Duration remaining, String paramName) {
        Objects.requireNonNull(requestedTimeout, paramName + " must not be null");
        if (requestedTimeout.isZero() || requestedTimeout.isNegative()) {
            throw new IllegalArgumentException(paramName + " must be > 0");
        }
        Duration capped = requestedTimeout.compareTo(remaining) <= 0 ? requestedTimeout : remaining;
        return capped.toMillis() <= 0L ? Duration.ZERO : capped;
    }
}
