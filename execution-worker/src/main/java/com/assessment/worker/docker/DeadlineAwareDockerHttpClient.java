package com.assessment.worker.docker;

import com.github.dockerjava.transport.DockerHttpClient;
import com.github.dockerjava.transport.NamedPipeSocket;
import com.github.dockerjava.transport.SSLConfig;
import com.github.dockerjava.transport.UnixSocket;
import org.apache.hc.client5.http.DnsResolver;
import org.apache.hc.client5.http.SchemePortResolver;
import org.apache.hc.client5.http.SystemDefaultDnsResolver;
import org.apache.hc.client5.http.classic.methods.HttpUriRequestBase;
import org.apache.hc.client5.http.config.ConnectionConfig;
import org.apache.hc.client5.http.config.RequestConfig;
import org.apache.hc.client5.http.impl.DefaultClientConnectionReuseStrategy;
import org.apache.hc.client5.http.impl.DefaultSchemePortResolver;
import org.apache.hc.client5.http.impl.classic.CloseableHttpClient;
import org.apache.hc.client5.http.impl.classic.HttpClients;
import org.apache.hc.client5.http.impl.io.DefaultHttpClientConnectionOperator;
import org.apache.hc.client5.http.impl.io.ManagedHttpClientConnectionFactory;
import org.apache.hc.client5.http.impl.io.PoolingHttpClientConnectionManager;
import org.apache.hc.client5.http.io.DetachedSocketFactory;
import org.apache.hc.client5.http.io.HttpClientConnectionOperator;
import org.apache.hc.client5.http.io.ManagedHttpClientConnection;
import org.apache.hc.client5.http.ssl.TlsSocketStrategy;
import org.apache.hc.core5.http.ClassicHttpResponse;
import org.apache.hc.core5.http.ConnectionReuseStrategy;
import org.apache.hc.core5.http.Header;
import org.apache.hc.core5.http.HttpEntity;
import org.apache.hc.core5.http.HttpHost;
import org.apache.hc.core5.http.config.Lookup;
import org.apache.hc.core5.http.impl.DefaultContentLengthStrategy;
import org.apache.hc.core5.http.io.SocketConfig;
import org.apache.hc.core5.http.io.entity.ByteArrayEntity;
import org.apache.hc.core5.http.io.entity.InputStreamEntity;
import org.apache.hc.core5.http.protocol.BasicHttpContext;
import org.apache.hc.core5.http.protocol.HttpContext;
import org.apache.hc.core5.io.CloseMode;
import org.apache.hc.core5.net.NamedEndpoint;
import org.apache.hc.core5.net.URIAuthority;
import org.apache.hc.core5.pool.PoolStats;
import org.apache.hc.core5.util.TimeValue;
import org.apache.hc.core5.util.Timeout;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.io.InputStream;
import java.net.InetSocketAddress;
import java.net.Proxy;
import java.net.Socket;
import java.net.URI;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedDeque;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Worker-owned {@link DockerHttpClient} backed by Apache HttpClient 5.5.1 providing:
 * <ul>
 *   <li>Per-call {@link RequestConfig} response and pool-acquisition timeouts bounded to the active budget.</li>
 *   <li>Socket-creation registration in {@link InFlightHttpCallHandle} so timed-out Unix domain sockets,
 *       Windows named pipes, and TCP sockets can be aborted directly.</li>
 *   <li>Separation of Phase A HTTP upgrade handshake timeout from Phase B long-lived exec stream lifetime
 *       via {@link DeadlineAwareHijackingExecutor} clearing {@code SO_TIMEOUT = 0} once headers arrive.</li>
 * </ul>
 */
public final class DeadlineAwareDockerHttpClient implements DockerHttpClient {

    private static final Logger log = LoggerFactory.getLogger(DeadlineAwareDockerHttpClient.class);

    /**
     * Scoped per-call budget and cancellation handle attached before invoking DockerClient RPCs.
     */
    public record CallSpec(
            Duration handshakeOrResponseTimeout,
            Duration poolAcquireTimeout,
            boolean streamingExec,
            InFlightHttpCallHandle handle
    ) {
        public CallSpec {
            Objects.requireNonNull(handshakeOrResponseTimeout, "handshakeOrResponseTimeout must not be null");
            Objects.requireNonNull(poolAcquireTimeout, "poolAcquireTimeout must not be null");
        }
    }

    public static final class CallScope implements AutoCloseable {
        private final CallSpec previous;

        private CallScope(CallSpec previous) {
            this.previous = previous;
        }

        @Override
        public void close() {
            if (previous == null) {
                ACTIVE_CALL_SPEC.remove();
            } else {
                ACTIVE_CALL_SPEC.set(previous);
            }
        }
    }

    public static final class PendingExecStart {
        private final CallSpec spec;
        private final long registeredNanos;
        private final AtomicBoolean consumed = new AtomicBoolean(false);
        private final Runnable cleanup;

        private PendingExecStart(CallSpec spec, long registeredNanos, Runnable cleanup) {
            this.spec = spec;
            this.registeredNanos = registeredNanos;
            this.cleanup = cleanup;
        }

        public void cancel() {
            if (consumed.compareAndSet(false, true)) {
                cleanup.run();
            }
        }
    }

    private static final long STALE_PENDING_EXEC_TTL_NANOS = Duration.ofSeconds(60).toNanos();
    private static final ThreadLocal<CallSpec> ACTIVE_CALL_SPEC = new ThreadLocal<>();

    private final PoolingHttpClientConnectionManager connectionManager;
    private final CloseableHttpClient httpClient;
    private final HttpHost host;
    private final String pathPrefix;
    private final Duration defaultResponseTimeout;
    private final Duration defaultConnectTimeout;
    private final ConcurrentHashMap<String, ConcurrentLinkedDeque<PendingExecStart>> pendingExecStarts =
            new ConcurrentHashMap<>();

    public DeadlineAwareDockerHttpClient(
            URI dockerHost,
            SSLConfig sslConfig,
            int maxConnections,
            Duration connectTimeout,
            Duration responseTimeout
    ) {
        Objects.requireNonNull(dockerHost, "dockerHost must not be null");
        Objects.requireNonNull(connectTimeout, "connectTimeout must not be null");
        Objects.requireNonNull(responseTimeout, "responseTimeout must not be null");
        if (maxConnections < 1) {
            throw new IllegalArgumentException("maxConnections must be >= 1");
        }
        if (sslConfig != null) {
            throw new IllegalArgumentException("TLS SSLConfig is not permitted for local/loopback sandbox transport");
        }

        this.defaultConnectTimeout = connectTimeout;
        this.defaultResponseTimeout = responseTimeout;

        String scheme = dockerHost.getScheme();
        if ("unix".equalsIgnoreCase(scheme) || "npipe".equalsIgnoreCase(scheme)) {
            this.pathPrefix = "";
            this.host = new HttpHost(scheme, "localhost", 2375);
        } else if ("tcp".equalsIgnoreCase(scheme) || "http".equalsIgnoreCase(scheme)) {
            String rawPath = dockerHost.getRawPath();
            this.pathPrefix = (rawPath != null && rawPath.endsWith("/"))
                    ? rawPath.substring(0, rawPath.length() - 1)
                    : (rawPath == null ? "" : rawPath);
            int port = dockerHost.getPort() > 0 ? dockerHost.getPort() : 2375;
            this.host = new HttpHost("http", dockerHost.getHost(), port);
        } else {
            throw new IllegalArgumentException("Unsupported Docker host scheme: " + scheme);
        }

        HttpClientConnectionOperator connectionOperator = buildConnectionOperator(dockerHost);
        ManagedHttpClientConnectionFactory connFactory = ManagedHttpClientConnectionFactory.builder()
                .incomingContentLengthStrategy(res -> {
                    Header transferEncoding = res.getFirstHeader(org.apache.hc.core5.http.HttpHeaders.TRANSFER_ENCODING);
                    if (transferEncoding != null && "identity".equalsIgnoreCase(transferEncoding.getValue())) {
                        return org.apache.hc.core5.http.ContentLengthStrategy.UNDEFINED;
                    }
                    return DefaultContentLengthStrategy.INSTANCE.determineLength(res);
                })
                .build();

        this.connectionManager = new PoolingHttpClientConnectionManager(
                connectionOperator, null, null, null, connFactory);
        this.connectionManager.setMaxTotal(maxConnections);
        this.connectionManager.setDefaultMaxPerRoute(maxConnections);
        this.connectionManager.setDefaultSocketConfig(SocketConfig.custom()
                .setSoTimeout(Timeout.of(responseTimeout.toNanos(), TimeUnit.NANOSECONDS))
                .build());
        this.connectionManager.setDefaultConnectionConfig(ConnectionConfig.custom()
                .setConnectTimeout(Timeout.of(connectTimeout.toNanos(), TimeUnit.NANOSECONDS))
                .setSocketTimeout(Timeout.of(responseTimeout.toNanos(), TimeUnit.NANOSECONDS))
                .build());

        // NamedPipeSocket wraps AsynchronousFileChannel (ignoring SO_TIMEOUT); avoid reusing idle npipe connections.
        ConnectionReuseStrategy reuseStrategy = "npipe".equalsIgnoreCase(scheme)
                ? (req, res, ctx) -> false
                : DefaultClientConnectionReuseStrategy.INSTANCE;

        this.httpClient = HttpClients.custom()
                .setRequestExecutor(new DeadlineAwareHijackingExecutor(reuseStrategy))
                .setConnectionManager(this.connectionManager)
                .setConnectionReuseStrategy(reuseStrategy)
                .setDefaultRequestConfig(RequestConfig.custom()
                        .setConnectionRequestTimeout(Timeout.of(connectTimeout.toNanos(), TimeUnit.NANOSECONDS))
                        .setResponseTimeout(Timeout.of(responseTimeout.toNanos(), TimeUnit.NANOSECONDS))
                        .build())
                .disableConnectionState()
                .build();
    }

    public static CallScope enterCallScope(CallSpec spec) {
        Objects.requireNonNull(spec, "spec must not be null");
        CallSpec previous = ACTIVE_CALL_SPEC.get();
        ACTIVE_CALL_SPEC.set(spec);
        return new CallScope(previous);
    }

    public static CallSpec currentCallSpec() {
        return ACTIVE_CALL_SPEC.get();
    }

    /**
     * Registers an explicit one-shot {@link CallSpec} binding for an upcoming asynchronous docker-java
     * {@code /exec/{execId}/start} stream thread without relying on {@link InheritableThreadLocal}.
     */
    public PendingExecStart registerExecStartSpec(String execId, CallSpec spec) {
        if (execId == null || execId.isBlank()) {
            throw new IllegalArgumentException("execId must not be blank");
        }
        Objects.requireNonNull(spec, "spec must not be null");
        long now = System.nanoTime();
        pruneExpiredPendingExecStarts(now);
        ConcurrentLinkedDeque<PendingExecStart> queue = pendingExecStarts.computeIfAbsent(
                execId,
                ignored -> new ConcurrentLinkedDeque<>()
        );
        final PendingExecStart[] holder = new PendingExecStart[1];
        PendingExecStart entry = new PendingExecStart(spec, now, () -> {
            queue.remove(holder[0]);
            if (queue.isEmpty()) {
                pendingExecStarts.remove(execId, queue);
            }
        });
        holder[0] = entry;
        queue.addLast(entry);
        return entry;
    }

    private CallSpec consumeExecStartSpec(String execId) {
        if (execId == null || execId.isBlank()) {
            return null;
        }
        ConcurrentLinkedDeque<PendingExecStart> queue = pendingExecStarts.get(execId);
        if (queue == null) {
            return null;
        }
        while (true) {
            PendingExecStart entry = queue.pollFirst();
            if (entry == null) {
                if (queue.isEmpty()) {
                    pendingExecStarts.remove(execId, queue);
                }
                return null;
            }
            if (entry.consumed.compareAndSet(false, true)) {
                if (queue.isEmpty()) {
                    pendingExecStarts.remove(execId, queue);
                }
                return entry.spec;
            }
        }
    }

    private void pruneExpiredPendingExecStarts(long nowNanos) {
        if (pendingExecStarts.isEmpty()) {
            return;
        }
        pendingExecStarts.forEach((id, queue) -> {
            queue.removeIf(entry -> (nowNanos - entry.registeredNanos) > STALE_PENDING_EXEC_TTL_NANOS
                    && entry.consumed.compareAndSet(false, true));
            if (queue.isEmpty()) {
                pendingExecStarts.remove(id, queue);
            }
        });
    }

    public Response execute(Request request, CallSpec callSpec) {
        try (CallScope ignored = enterCallScope(callSpec)) {
            return execute(request);
        }
    }

    @Override
    public Response execute(Request request) {
        Objects.requireNonNull(request, "request must not be null");
        CallSpec spec = ACTIVE_CALL_SPEC.get();
        if (spec == null && isExecStartPath(request.path())) {
            spec = consumeExecStartSpec(extractExecIdFromStartPath(request.path()));
        }
        InFlightHttpCallHandle handle = spec != null ? spec.handle() : null;
        Duration effectiveResponseTimeout = spec != null ? spec.handshakeOrResponseTimeout() : defaultResponseTimeout;
        Duration effectiveAcquireTimeout = spec != null ? spec.poolAcquireTimeout() : defaultConnectTimeout;

        if (handle != null && handle.isAborted()) {
            throw new IllegalStateException("Call handle already aborted before Docker HTTP transport execute");
        }
        if (effectiveResponseTimeout.isZero() || effectiveResponseTimeout.isNegative()) {
            if (handle != null) {
                handle.abort();
            }
            throw new IllegalStateException("Remaining budget exhausted before Docker HTTP transport execute");
        }

        HttpContext context = new BasicHttpContext();
        HttpUriRequestBase httpRequest = new HttpUriRequestBase(
                request.method(),
                URI.create(pathPrefix + request.path())
        );
        httpRequest.setScheme(host.getSchemeName());
        httpRequest.setAuthority(new URIAuthority(host.getHostName(), host.getPort()));
        request.headers().forEach(httpRequest::addHeader);

        httpRequest.setConfig(RequestConfig.custom()
                .setConnectionRequestTimeout(toPositiveTimeout(effectiveAcquireTimeout))
                .setResponseTimeout(toPositiveTimeout(effectiveResponseTimeout))
                .build());

        byte[] bodyBytes = request.bodyBytes();
        InputStream body = request.body();
        if (bodyBytes != null) {
            httpRequest.setEntity(new ByteArrayEntity(bodyBytes, null));
        } else if (body != null) {
            httpRequest.setEntity(new InputStreamEntity(body, null));
        }

        boolean isStreamingExec = (spec != null && spec.streamingExec())
                || isExecStartPath(request.path());
        if (isStreamingExec) {
            context.setAttribute(DeadlineAwareHijackingExecutor.STREAMING_EXEC_ATTR, Boolean.TRUE);
        }
        if (request.hijackedInput() != null) {
            context.setAttribute(DeadlineAwareHijackingExecutor.HIJACKED_INPUT_ATTR, request.hijackedInput());
            httpRequest.setHeader(org.apache.hc.core5.http.HttpHeaders.UPGRADE, "tcp");
            httpRequest.setHeader(org.apache.hc.core5.http.HttpHeaders.CONNECTION, "Upgrade");
        }
        if (handle != null) {
            context.setAttribute(DeadlineAwareHijackingExecutor.CALL_HANDLE_ATTR, handle);
            handle.registerRequest(httpRequest);
        }

        try {
            ClassicHttpResponse response = httpClient.executeOpen(host, httpRequest, context);
            return new DeadlineApacheResponse(httpRequest, response);
        } catch (IOException ex) {
            httpRequest.abort();
            if (handle != null) {
                handle.abort();
            }
            throw new RuntimeException(ex);
        } catch (RuntimeException | Error ex) {
            httpRequest.abort();
            if (handle != null) {
                handle.abort();
            }
            throw ex;
        }
    }

    public PoolStats poolStats() {
        return connectionManager.getTotalStats();
    }

    public Duration defaultResponseTimeout() {
        return defaultResponseTimeout;
    }

    public Duration defaultConnectTimeout() {
        return defaultConnectTimeout;
    }

    public void closeImmediately() {
        pendingExecStarts.clear();
        try {
            httpClient.close(CloseMode.IMMEDIATE);
        } catch (RuntimeException ex) {
            log.warn("Immediate transport shutdown encountered error: {}", ex.getMessage());
        }
    }

    @Override
    public void close() throws IOException {
        pendingExecStarts.clear();
        httpClient.close();
    }

    private static Timeout toPositiveTimeout(Duration duration) {
        long nanos = Math.max(1_000_000L, duration.toNanos());
        return Timeout.of(nanos, TimeUnit.NANOSECONDS);
    }

    private static boolean isExecStartPath(String path) {
        if (path == null) {
            return false;
        }
        int q = path.indexOf('?');
        String cleanPath = q >= 0 ? path.substring(0, q) : path;
        return cleanPath.contains("/exec/") && cleanPath.endsWith("/start");
    }

    private static String extractExecIdFromStartPath(String path) {
        if (path == null) {
            return null;
        }
        int q = path.indexOf('?');
        String cleanPath = q >= 0 ? path.substring(0, q) : path;
        if (!cleanPath.endsWith("/start")) {
            return null;
        }
        String withoutSuffix = cleanPath.substring(0, cleanPath.length() - "/start".length());
        int marker = withoutSuffix.lastIndexOf("/exec/");
        if (marker < 0) {
            return null;
        }
        String execId = withoutSuffix.substring(marker + "/exec/".length());
        return (!execId.isBlank() && execId.indexOf('/') < 0) ? execId : null;
    }

    private static final ThreadLocal<HttpContext> ACTIVE_CONNECT_CONTEXT = new ThreadLocal<>();

    private static HttpClientConnectionOperator buildConnectionOperator(URI dockerHost) {
        String scheme = dockerHost.getScheme().toLowerCase();
        String hostPath = dockerHost.getPath();
        DetachedSocketFactory socketFactory = proxy -> {
            Socket sock = switch (scheme) {
                case "unix" -> UnixSocket.get(hostPath);
                case "npipe" -> new NamedPipeSocket(hostPath);
                case "tcp", "http" -> proxy == null ? new Socket() : new Socket(proxy);
                default -> throw new IllegalArgumentException("Unsupported scheme: " + scheme);
            };
            registerActiveSocket(sock, ACTIVE_CONNECT_CONTEXT.get());
            return sock;
        };
        Lookup<TlsSocketStrategy> noTls = name -> null;
        SchemePortResolver portResolver = DefaultSchemePortResolver.INSTANCE;
        DnsResolver dnsResolver = SystemDefaultDnsResolver.INSTANCE;
        DefaultHttpClientConnectionOperator delegate = new DefaultHttpClientConnectionOperator(
                socketFactory, portResolver, dnsResolver, noTls);
        return new ContextCapturingConnectionOperator(delegate);
    }

    private static void registerActiveSocket(Socket socket, HttpContext context) {
        Object attr = context != null ? context.getAttribute(DeadlineAwareHijackingExecutor.CALL_HANDLE_ATTR) : null;
        if (attr instanceof InFlightHttpCallHandle handle) {
            handle.registerSocket(socket);
        } else {
            CallSpec spec = ACTIVE_CALL_SPEC.get();
            if (spec != null && spec.handle() != null) {
                spec.handle().registerSocket(socket);
            }
        }
    }

    private static final class ContextCapturingConnectionOperator implements HttpClientConnectionOperator {
        private final DefaultHttpClientConnectionOperator delegate;

        private ContextCapturingConnectionOperator(DefaultHttpClientConnectionOperator delegate) {
            this.delegate = delegate;
        }

        @Override
        @SuppressWarnings("deprecation")
        public void connect(
                ManagedHttpClientConnection conn,
                HttpHost host,
                InetSocketAddress localAddress,
                TimeValue connectTimeout,
                SocketConfig socketConfig,
                HttpContext context
        ) throws IOException {
            HttpContext previous = ACTIVE_CONNECT_CONTEXT.get();
            ACTIVE_CONNECT_CONTEXT.set(context);
            try {
                delegate.connect(conn, host, localAddress, connectTimeout, socketConfig, context);
            } finally {
                if (previous == null) {
                    ACTIVE_CONNECT_CONTEXT.remove();
                } else {
                    ACTIVE_CONNECT_CONTEXT.set(previous);
                }
            }
        }

        @Override
        public void connect(
                ManagedHttpClientConnection conn,
                HttpHost host,
                NamedEndpoint endpoint,
                InetSocketAddress localAddress,
                Timeout connectTimeout,
                SocketConfig socketConfig,
                Object attachment,
                HttpContext context
        ) throws IOException {
            HttpContext previous = ACTIVE_CONNECT_CONTEXT.get();
            ACTIVE_CONNECT_CONTEXT.set(context);
            try {
                delegate.connect(conn, host, endpoint, localAddress, connectTimeout, socketConfig, attachment, context);
            } finally {
                if (previous == null) {
                    ACTIVE_CONNECT_CONTEXT.remove();
                } else {
                    ACTIVE_CONNECT_CONTEXT.set(previous);
                }
            }
        }

        @Override
        @SuppressWarnings("deprecation")
        public void upgrade(ManagedHttpClientConnection conn, HttpHost host, HttpContext context) throws IOException {
            delegate.upgrade(conn, host, context);
        }

        @Override
        public void upgrade(
                ManagedHttpClientConnection conn,
                HttpHost host,
                NamedEndpoint endpoint,
                Object attachment,
                HttpContext context
        ) throws IOException {
            delegate.upgrade(conn, host, endpoint, attachment, context);
        }
    }

    private static final class DeadlineApacheResponse implements Response {
        private final HttpUriRequestBase request;
        private final ClassicHttpResponse response;

        private DeadlineApacheResponse(HttpUriRequestBase request, ClassicHttpResponse response) {
            this.request = request;
            this.response = response;
        }

        @Override
        public int getStatusCode() {
            return response.getCode();
        }

        @Override
        public Map<String, List<String>> getHeaders() {
            Map<String, List<String>> headers = new HashMap<>();
            for (Header h : response.getHeaders()) {
                headers.computeIfAbsent(h.getName(), k -> new ArrayList<>()).add(h.getValue());
            }
            return headers;
        }

        @Override
        public String getHeader(String name) {
            Header h = response.getFirstHeader(name);
            return h != null ? h.getValue() : null;
        }

        @Override
        public InputStream getBody() {
            HttpEntity entity = response.getEntity();
            if (entity == null) {
                return InputStream.nullInputStream();
            }
            try {
                return entity.getContent();
            } catch (IOException ex) {
                throw new RuntimeException(ex);
            }
        }

        @Override
        public void close() {
            try {
                request.abort();
            } catch (Exception ex) {
                log.debug("Failed to abort request", ex);
            }
            try {
                response.close();
            } catch (Exception ex) {
                log.debug("Failed to close response", ex);
            }
        }
    }
}
