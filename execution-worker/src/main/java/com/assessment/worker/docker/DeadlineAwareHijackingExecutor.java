package com.assessment.worker.docker;

import org.apache.hc.core5.http.ClassicHttpRequest;
import org.apache.hc.core5.http.ClassicHttpResponse;
import org.apache.hc.core5.http.ConnectionReuseStrategy;
import org.apache.hc.core5.http.HttpConnection;
import org.apache.hc.core5.http.HttpException;
import org.apache.hc.core5.http.HttpHeaders;
import org.apache.hc.core5.http.HttpRequest;
import org.apache.hc.core5.http.HttpResponse;
import org.apache.hc.core5.http.HttpStatus;
import org.apache.hc.core5.http.ProtocolException;
import org.apache.hc.core5.http.impl.Http1StreamListener;
import org.apache.hc.core5.http.impl.io.HttpRequestExecutor;
import org.apache.hc.core5.http.io.HttpClientConnection;
import org.apache.hc.core5.http.io.HttpResponseInformationCallback;
import org.apache.hc.core5.http.io.entity.AbstractHttpEntity;
import org.apache.hc.core5.http.message.BasicClassicHttpRequest;
import org.apache.hc.core5.http.message.StatusLine;
import org.apache.hc.core5.http.protocol.HttpContext;
import org.apache.hc.core5.http.protocol.HttpCoreContext;
import org.apache.hc.core5.io.Closer;
import org.apache.hc.core5.util.Args;
import org.apache.hc.core5.util.Timeout;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * HttpClient 5 {@link HttpRequestExecutor} handling both hijacked Docker exec upgrades
 * ({@code 101 Switching Protocols}) and non-hijacked streaming exec responses ({@code 200 OK}).
 *
 * <p>Immediately after HTTP response headers arrive and before stream body reading starts,
 * this executor resets {@code SO_TIMEOUT} on the {@link HttpClientConnection} endpoint to
 * {@link Timeout#ZERO_MILLISECONDS} so legitimate silent student runs are never killed by an
 * HTTP socket inactivity timeout.</p>
 */
final class DeadlineAwareHijackingExecutor extends HttpRequestExecutor {

    static final String HIJACKED_INPUT_ATTR = "com.github.docker-java.hijackedInput";
    static final String STREAMING_EXEC_ATTR = "com.assessment.worker.docker.streamingExec";
    static final String CALL_HANDLE_ATTR = "com.assessment.worker.docker.callHandle";

    private static final AtomicInteger HIJACK_THREAD_SEQ = new AtomicInteger();
    private static final ThreadLocal<StreamingCallScope> ACTIVE_STREAMING_SCOPE = new ThreadLocal<>();

    private record StreamingCallScope(HttpClientConnection connection, HttpContext context) {
    }

    DeadlineAwareHijackingExecutor(ConnectionReuseStrategy reuseStrategy) {
        super(DEFAULT_WAIT_FOR_CONTINUE, reuseStrategy, new Http1StreamListener() {
            @Override
            public void onRequestHead(HttpConnection connection, HttpRequest request) {
            }

            @Override
            public void onResponseHead(HttpConnection connection, HttpResponse response) {
                StreamingCallScope scope = ACTIVE_STREAMING_SCOPE.get();
                if (scope != null && connection == scope.connection() && isSuccessfulUpgradeOrStream(response)) {
                    clearInactivityTimeoutAfterUpgrade(scope.connection(), scope.context());
                }
            }

            @Override
            public void onExchangeComplete(HttpConnection connection, boolean keepAlive) {
            }
        });
    }

    private static boolean isSuccessfulUpgradeOrStream(HttpResponse response) {
        if (response == null) {
            return false;
        }
        int code = response.getCode();
        return code == HttpStatus.SC_SWITCHING_PROTOCOLS || (code >= 200 && code < 300);
    }

    @Override
    public ClassicHttpResponse execute(
            ClassicHttpRequest request,
            HttpClientConnection conn,
            HttpResponseInformationCallback informationCallback,
            HttpContext context
    ) throws IOException, HttpException {
        Args.notNull(request, "HTTP request");
        Args.notNull(conn, "Client connection");
        Args.notNull(context, "HTTP context");

        Object handleAttr = context.getAttribute(CALL_HANDLE_ATTR);
        if (handleAttr instanceof InFlightHttpCallHandle handle) {
            // Register connection at execute start so pooled keep-alive reuse is also abortable.
            handle.registerCloseable(() -> Closer.closeQuietly(conn));
        }

        Object hijackedAttr = context.getAttribute(HIJACKED_INPUT_ATTR);
        if (hijackedAttr instanceof InputStream hijackedInput) {
            return executeHijacked(request, conn, (HttpCoreContext) context, hijackedInput);
        }

        if (Boolean.TRUE.equals(context.getAttribute(STREAMING_EXEC_ATTR))) {
            ACTIVE_STREAMING_SCOPE.set(new StreamingCallScope(conn, context));
            try {
                return super.execute(request, conn, informationCallback, context);
            } finally {
                ACTIVE_STREAMING_SCOPE.remove();
            }
        }

        return super.execute(request, conn, informationCallback, context);
    }

    private ClassicHttpResponse executeHijacked(
            ClassicHttpRequest request,
            HttpClientConnection conn,
            HttpCoreContext context,
            InputStream hijackedInput
    ) throws HttpException, IOException {
        boolean writerStarted = false;
        Object handleAttr = context.getAttribute(CALL_HANDLE_ATTR);
        if (handleAttr instanceof InFlightHttpCallHandle handle) {
            handle.registerCloseable(hijackedInput);
        }
        try {
            context.setSSLSession(conn.getSSLSession());
            context.setEndpointDetails(conn.getEndpointDetails());
            if (request.getVersion() != null) {
                context.setProtocolVersion(request.getVersion());
            }

            conn.sendRequestHeader(request);
            conn.sendRequestEntity(request);
            conn.flush();

            ClassicHttpResponse response = conn.receiveResponseHeader();
            if (response.getCode() != HttpStatus.SC_SWITCHING_PROTOCOLS) {
                conn.terminateRequest(request);
                throw new ProtocolException("Expected 101 Switching Protocols, got: " + new StatusLine(response));
            }

            // Transition from Phase A handshake to Phase B long-lived streaming: clear socket inactivity timeout.
            clearInactivityTimeoutAfterUpgrade(conn, context);

            Thread writer = new Thread(() -> {
                try {
                    BasicClassicHttpRequest streamReq = new BasicClassicHttpRequest("POST", "/");
                    streamReq.setHeader(HttpHeaders.CONTENT_LENGTH, Long.MAX_VALUE);
                    streamReq.setEntity(new HijackedEntity(hijackedInput));
                    conn.sendRequestEntity(streamReq);
                } catch (Exception ignored) {
                    // Closed/aborted transport tears down hijack writer cleanly.
                } finally {
                    Closer.closeQuietly(hijackedInput);
                }
            }, "deadline-aware-hijacking-stream-" + HIJACK_THREAD_SEQ.incrementAndGet());
            writer.setDaemon(true);
            writer.start();
            writerStarted = true;

            response.setCode(HttpStatus.SC_OK);
            conn.receiveResponseEntity(response);
            return response;
        } catch (HttpException | IOException | RuntimeException | Error ex) {
            if (!writerStarted) {
                Closer.closeQuietly(hijackedInput);
            }
            Closer.closeQuietly(conn);
            throw ex;
        }
    }

    static void clearInactivityTimeoutAfterUpgrade(HttpClientConnection conn, HttpContext context) {
        conn.setSocketTimeout(Timeout.ZERO_MILLISECONDS);
        Object handleAttr = context != null ? context.getAttribute(CALL_HANDLE_ATTR) : null;
        if (handleAttr instanceof InFlightHttpCallHandle handle) {
            handle.markHandshakeCompleted();
        }
    }

    private static final class HijackedEntity extends AbstractHttpEntity {
        private final InputStream inStream;

        private HijackedEntity(InputStream inStream) {
            super((String) null, null, false);
            this.inStream = inStream;
        }

        @Override
        public void writeTo(OutputStream outStream) throws IOException {
            byte[] buffer = new byte[1024];
            int bytesRead;
            while ((bytesRead = inStream.read(buffer)) != -1) {
                outStream.write(buffer, 0, bytesRead);
                outStream.flush();
            }
        }

        @Override
        public InputStream getContent() {
            return inStream;
        }

        @Override
        public boolean isStreaming() {
            return true;
        }

        @Override
        public boolean isRepeatable() {
            return false;
        }

        @Override
        public void close() throws IOException {
            inStream.close();
        }

        @Override
        public long getContentLength() {
            return -1L;
        }
    }
}
