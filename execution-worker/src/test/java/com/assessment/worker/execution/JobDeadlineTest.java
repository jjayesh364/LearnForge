package com.assessment.worker.execution;

import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class JobDeadlineTest {

    @Test
    void enforcesExpectedDefaultConstantsAndReserve() {
        assertEquals(Duration.ofSeconds(2), JobDeadline.DEFAULT_TEST_TIMEOUT);
        assertEquals(Duration.ofSeconds(40), JobDeadline.EXECUTION_CUTOFF);
        assertEquals(Duration.ofSeconds(45), JobDeadline.ABSOLUTE_JOB_DEADLINE);
        assertEquals(Duration.ofSeconds(5), JobDeadline.CLEANUP_RESERVE);
    }

    @Test
    void rejectsDeadlinesViolatingCutoffOrCleanupReserve() {
        assertThrows(IllegalArgumentException.class,
                () -> JobDeadline.startNow(Duration.ofSeconds(41), Duration.ofSeconds(45)));
        assertThrows(IllegalArgumentException.class,
                () -> JobDeadline.startNow(Duration.ofSeconds(40), Duration.ofSeconds(44)));
        assertThrows(IllegalArgumentException.class,
                () -> JobDeadline.startNow(Duration.ofSeconds(40), Duration.ofSeconds(46)));
    }

    @Test
    void capsPerTestTimeoutUsingMonotonicTimeAndPreserves5SecondCleanupReserve() {
        AtomicLong monotonicNanos = new AtomicLong(1_000_000_000_000L);
        JobDeadline deadline = JobDeadline.startWith(
                monotonicNanos::get,
                Duration.ofSeconds(40),
                Duration.ofSeconds(45)
        );

        assertEquals(Duration.ofSeconds(2), deadline.effectiveTestTimeout(Duration.ofSeconds(2)));

        monotonicNanos.addAndGet(Duration.ofSeconds(39).plusMillis(350).toNanos());
        assertEquals(Duration.ofMillis(650), deadline.remainingExecutionBudget());
        assertEquals(Duration.ofMillis(650), deadline.effectiveTestTimeout(Duration.ofSeconds(2)));
        assertEquals(Duration.ofSeconds(5).plusMillis(650), deadline.remainingAbsoluteBudget());

        monotonicNanos.addAndGet(Duration.ofSeconds(1).toNanos());
        assertEquals(Duration.ZERO, deadline.remainingExecutionBudget());
        assertEquals(Duration.ZERO, deadline.effectiveTestTimeout(Duration.ofSeconds(2)));
        assertEquals(Duration.ofSeconds(4).plusMillis(650), deadline.remainingAbsoluteBudget());
        assertEquals(Duration.ofSeconds(2), deadline.capToAbsoluteBudget(Duration.ofSeconds(2)));
    }

    @Test
    void returnsZeroInsteadOfTruncatingSubMillisecondBudgetsToZeroMillis() {
        AtomicLong monotonicNanos = new AtomicLong(50_000_000_000L);
        JobDeadline deadline = JobDeadline.startWith(
                monotonicNanos::get,
                Duration.ofSeconds(40),
                Duration.ofSeconds(45)
        );

        // Advance to 500 microseconds (0.5 ms) before the 40s execution cutoff
        monotonicNanos.addAndGet(Duration.ofSeconds(40).minusNanos(500_000L).toNanos());
        assertEquals(Duration.ofNanos(500_000L), deadline.remainingExecutionBudget());
        assertEquals(Duration.ZERO, deadline.capToExecutionBudget(Duration.ofSeconds(2)));
        assertEquals(Duration.ZERO, deadline.effectiveTestTimeout(Duration.ofSeconds(2)));
        assertEquals(Duration.ofSeconds(2), deadline.capToAbsoluteBudget(Duration.ofSeconds(2)));

        // Advance past execution cutoff into the 5-second cleanup reserve with 0.5 ms left before 45s
        monotonicNanos.addAndGet(Duration.ofSeconds(5).toNanos());
        assertEquals(Duration.ofNanos(500_000L), deadline.remainingAbsoluteBudget());
        assertEquals(Duration.ZERO, deadline.capToAbsoluteBudget(Duration.ofSeconds(2)));
    }
}
