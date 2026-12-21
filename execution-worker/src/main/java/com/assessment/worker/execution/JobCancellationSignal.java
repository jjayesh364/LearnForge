package com.assessment.worker.execution;

import java.util.Objects;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Thread-safe, one-way cancellation and lease-loss signal shared between a job's lease heartbeat
 * loop and active Docker sandbox operations (exec stream abort + immediate container kill).
 *
 * <p>Listeners registered after cancellation already occurred are invoked synchronously on registration
 * so no race window exists between checking {@link #isCancelled()} and blocking on Docker I/O.
 */
public final class JobCancellationSignal {

    private final AtomicBoolean cancelled = new AtomicBoolean(false);
    private final AtomicReference<String> reason = new AtomicReference<>("");
    private final CopyOnWriteArrayList<Runnable> listeners = new CopyOnWriteArrayList<>();

    public void cancel(String cancellationReason) {
        String normalized = cancellationReason == null ? "CANCELLED" : cancellationReason;
        reason.compareAndSet("", normalized);
        if (cancelled.compareAndSet(false, true)) {
            for (Runnable listener : listeners) {
                safeInvoke(listener);
            }
        }
    }

    public boolean isCancelled() {
        return cancelled.get();
    }

    public String reason() {
        return reason.get();
    }

    /**
     * Registers a cancellation callback; if this signal is already cancelled, invokes {@code listener}
     * immediately before returning.
     */
    public AutoCloseable register(Runnable listener) {
        Objects.requireNonNull(listener, "listener must not be null");
        listeners.add(listener);
        if (cancelled.get()) {
            safeInvoke(listener);
        }
        return () -> listeners.remove(listener);
    }

    private static void safeInvoke(Runnable listener) {
        try {
            listener.run();
        } catch (RuntimeException ignored) {
            // Best-effort cancellation hook
        }
    }
}
