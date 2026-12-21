package com.assessment.worker.docker;

import org.apache.hc.client5.http.classic.methods.HttpUriRequestBase;

import java.io.Closeable;
import java.io.IOException;
import java.net.Socket;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.LongSupplier;

/**
 * Coordinates pre-header and post-header cancellation for an active Docker HTTP transport call
 * across Apache HttpClient 5 {@link HttpUriRequestBase}, the underlying {@link Socket},
 * active {@code HttpClientConnection}, and any hijacked streams.
 */
public final class InFlightHttpCallHandle {

    private final LongSupplier nanoTimeSource;
    private final AtomicBoolean aborted = new AtomicBoolean(false);
    private final AtomicBoolean handshakeCompleted = new AtomicBoolean(false);
    private final AtomicReference<HttpUriRequestBase> requestRef = new AtomicReference<>();
    private final AtomicReference<Socket> socketRef = new AtomicReference<>();
    private final List<Closeable> auxCloseables = new CopyOnWriteArrayList<>();
    private volatile long abortTriggeredNanos;

    public InFlightHttpCallHandle() {
        this(System::nanoTime);
    }

    public InFlightHttpCallHandle(LongSupplier nanoTimeSource) {
        this.nanoTimeSource = Objects.requireNonNull(nanoTimeSource, "nanoTimeSource must not be null");
    }

    public void registerRequest(HttpUriRequestBase request) {
        if (request == null) {
            return;
        }
        requestRef.set(request);
        if (aborted.get()) {
            abortQuietly(request);
        }
    }

    public void registerSocket(Socket socket) {
        if (socket == null) {
            return;
        }
        socketRef.set(socket);
        if (aborted.get()) {
            closeQuietly(socket);
        }
    }

    public void registerCloseable(Closeable closeable) {
        if (closeable == null) {
            return;
        }
        auxCloseables.add(closeable);
        if (aborted.get()) {
            closeQuietly(closeable);
        }
    }

    public void markHandshakeCompleted() {
        handshakeCompleted.set(true);
    }

    public boolean isHandshakeCompleted() {
        return handshakeCompleted.get();
    }

    public boolean isAborted() {
        return aborted.get();
    }

    public long abortTriggeredNanos() {
        return abortTriggeredNanos;
    }

    /**
     * Triggers idempotent best-effort cancellation of the HTTP request, socket, and all registered resources.
     */
    public boolean abort() {
        if (!aborted.compareAndSet(false, true)) {
            return false;
        }
        abortTriggeredNanos = nanoTimeSource.getAsLong();
        abortQuietly(requestRef.get());
        closeQuietly(socketRef.get());
        for (Closeable closeable : auxCloseables) {
            closeQuietly(closeable);
        }
        return true;
    }

    private static void abortQuietly(HttpUriRequestBase request) {
        if (request != null) {
            try {
                request.abort();
            } catch (RuntimeException ignored) {
                // Best-effort abort.
            }
        }
    }

    private static void closeQuietly(Closeable closeable) {
        if (closeable != null) {
            try {
                closeable.close();
            } catch (IOException | RuntimeException ignored) {
                // Best-effort channel/socket close.
            }
        }
    }
}
