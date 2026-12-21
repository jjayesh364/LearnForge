package com.assessment.worker.execution;

import org.junit.jupiter.api.Test;

import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class JobCancellationSignalTest {

    @Test
    void notifiesRegisteredListenersImmediatelyAndIdempotently() throws Exception {
        JobCancellationSignal signal = new JobCancellationSignal();
        AtomicInteger calls = new AtomicInteger();

        assertFalse(signal.isCancelled());
        try (AutoCloseable reg1 = signal.register(calls::incrementAndGet)) {
            signal.cancel("USER_CANCELLED");
            assertTrue(signal.isCancelled());
            assertEquals("USER_CANCELLED", signal.reason());
            assertEquals(1, calls.get());

            // Second cancel is idempotent and preserves first reason
            signal.cancel("LEASE_EXPIRED");
            assertEquals("USER_CANCELLED", signal.reason());
            assertEquals(1, calls.get());
        }

        // Listener registered after cancellation fires immediately
        try (AutoCloseable reg2 = signal.register(calls::incrementAndGet)) {
            assertEquals(2, calls.get());
        }
    }
}
