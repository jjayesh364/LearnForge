package com.assessment.worker.docker;

import com.assessment.worker.docker.DeadlineAwareDockerHttpClient.CallSpec;
import com.github.dockerjava.transport.DockerHttpClient.Request;
import com.github.dockerjava.transport.DockerHttpClient.Response;
import org.apache.hc.client5.http.classic.methods.HttpGet;
import org.apache.hc.client5.http.impl.io.ManagedHttpClientConnectionFactory;
import org.apache.hc.client5.http.io.ManagedHttpClientConnection;
import org.apache.hc.core5.http.protocol.BasicHttpContext;
import org.apache.hc.core5.util.Timeout;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.Closeable;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DeadlineAwareDockerHttpClientTest {

    @Test
    void clearsTcpSocketTimeoutAfterUpgradeOnBothStreamingAndHijackedExecSoQuietStreamSucceeds() throws Exception {
        try (ServerSocket server = new ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"))) {
            CountDownLatch serverFailed = new CountDownLatch(1);
            AtomicReference<Throwable> serverError = new AtomicReference<>();

            Thread serverThread = Thread.ofVirtual().start(() -> {
                try {
                    // 1. Non-hijacked streaming exec (200 OK): pauses silently 600ms (> 200ms handshake timeout) before output.
                    try (Socket s1 = server.accept()) {
                        readUntilBlankLine(s1.getInputStream());
                        OutputStream out = s1.getOutputStream();
                        out.write(("HTTP/1.1 200 OK\r\n"
                                + "Content-Type: application/vnd.docker.raw-stream\r\n"
                                + "Connection: close\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
                        out.flush();
                        Thread.sleep(600);
                        out.write("quiet-ok\n".getBytes(StandardCharsets.UTF_8));
                        out.flush();
                    }

                    // 2. Hijacked exec (101 Switching Protocols): reads stdin, pauses silently 600ms, then replies.
                    try (Socket s2 = server.accept()) {
                        InputStream in = s2.getInputStream();
                        readUntilBlankLine(in);
                        OutputStream out = s2.getOutputStream();
                        out.write(("HTTP/1.1 101 Switching Protocols\r\n"
                                + "Connection: Upgrade\r\n"
                                + "Upgrade: tcp\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
                        out.flush();

                        byte[] buf = in.readNBytes(4);
                        assertEquals("ping", new String(buf, StandardCharsets.US_ASCII));

                        Thread.sleep(600);
                        out.write("hijack-quiet-ok\n".getBytes(StandardCharsets.UTF_8));
                        out.flush();
                    }
                } catch (Throwable t) {
                    serverError.set(t);
                    serverFailed.countDown();
                }
            });

            URI host = URI.create("tcp://127.0.0.1:" + server.getLocalPort());
            try (DeadlineAwareDockerHttpClient client = new DeadlineAwareDockerHttpClient(
                    host, null, 4, Duration.ofSeconds(1), Duration.ofSeconds(5))) {

                // 1. Non-hijacked streaming exec with 200ms handshake timeout: 600ms silent pause MUST succeed.
                InFlightHttpCallHandle handle1 = new InFlightHttpCallHandle();
                Request req1 = Request.builder()
                        .method(Request.Method.POST)
                        .path("/exec/e1/start")
                        .build();
                try (Response resp1 = client.execute(
                        req1, new CallSpec(Duration.ofMillis(200), Duration.ofMillis(200), true, handle1))) {
                    assertEquals(200, resp1.getStatusCode());
                    assertTrue(handle1.isHandshakeCompleted());
                    String body1 = new String(resp1.getBody().readAllBytes(), StandardCharsets.UTF_8);
                    assertEquals("quiet-ok\n", body1);
                }

                // 2. Hijacked exec with 200ms handshake timeout: 600ms silent pause MUST succeed.
                InFlightHttpCallHandle handle2 = new InFlightHttpCallHandle();
                Request req2 = Request.builder()
                        .method(Request.Method.POST)
                        .path("/exec/e2/start")
                        .hijackedInput(new ByteArrayInputStream("ping".getBytes(StandardCharsets.US_ASCII)))
                        .build();
                try (Response resp2 = client.execute(
                        req2, new CallSpec(Duration.ofMillis(200), Duration.ofMillis(200), true, handle2))) {
                    assertEquals(200, resp2.getStatusCode());
                    assertTrue(handle2.isHandshakeCompleted());
                    String body2 = new String(resp2.getBody().readAllBytes(), StandardCharsets.UTF_8);
                    assertEquals("hijack-quiet-ok\n", body2);
                }
            }

            serverThread.join(2_000);
            assertNotEquals(0, serverFailed.getCount(), () -> "Server error: " + serverError.get());
        }
    }

    @Test
    void enforcesShortPerCallResponseTimeoutOnNonStreamingRpcOverLoopbackTcp() throws Exception {
        try (ServerSocket server = new ServerSocket(0, 4, InetAddress.getByName("127.0.0.1"))) {
            CountDownLatch releaseServer = new CountDownLatch(1);
            Thread.ofVirtual().start(() -> {
                try (Socket s = server.accept()) {
                    releaseServer.await(2, TimeUnit.SECONDS);
                } catch (Exception ignored) {
                }
            });

            URI host = URI.create("tcp://127.0.0.1:" + server.getLocalPort());
            try (DeadlineAwareDockerHttpClient client = new DeadlineAwareDockerHttpClient(
                    host, null, 4, Duration.ofSeconds(1), Duration.ofSeconds(5))) {
                InFlightHttpCallHandle handle = new InFlightHttpCallHandle();
                Request rpcReq = Request.builder()
                        .method(Request.Method.GET)
                        .path("/exec/e3/json")
                        .build();

                long start = System.nanoTime();
                assertThrows(RuntimeException.class, () -> client.execute(
                        rpcReq, new CallSpec(Duration.ofMillis(180), Duration.ofMillis(180), false, handle)
                ));
                long elapsedMs = Duration.ofNanos(System.nanoTime() - start).toMillis();
                assertTrue(elapsedMs < 800L, "Expected per-call 180ms timeout, not 5s default; took " + elapsedMs + " ms");
            } finally {
                releaseServer.countDown();
            }
        }
    }

    @Test
    void abortsStalledHandshakeImmediatelyViaWatchdogBeforeDefaultResponseTimeout() throws Exception {
        try (ServerSocket server = new ServerSocket(0, 4, InetAddress.getByName("127.0.0.1"))) {
            CountDownLatch accepted = new CountDownLatch(1);
            CountDownLatch releaseServer = new CountDownLatch(1);
            Thread.ofVirtual().start(() -> {
                try (Socket s = server.accept()) {
                    accepted.countDown();
                    releaseServer.await(2, TimeUnit.SECONDS);
                } catch (Exception ignored) {
                }
            });

            URI host = URI.create("tcp://127.0.0.1:" + server.getLocalPort());
            try (DeadlineAwareDockerHttpClient client = new DeadlineAwareDockerHttpClient(
                    host, null, 4, Duration.ofSeconds(1), Duration.ofSeconds(5))) {
                InFlightHttpCallHandle handle = new InFlightHttpCallHandle();
                Request execStart = Request.builder()
                        .method(Request.Method.POST)
                        .path("/exec/e4/start")
                        .build();

                Thread.ofVirtual().start(() -> {
                    try {
                        accepted.await(1, TimeUnit.SECONDS);
                        Thread.sleep(100);
                        handle.abort();
                    } catch (InterruptedException ignored) {
                        Thread.currentThread().interrupt();
                    }
                });

                long start = System.nanoTime();
                assertThrows(RuntimeException.class, () -> client.execute(
                        execStart, new CallSpec(Duration.ofSeconds(5), Duration.ofSeconds(1), true, handle)
                ));
                long elapsedMs = Duration.ofNanos(System.nanoTime() - start).toMillis();
                assertTrue(handle.isAborted());
                assertFalse(handle.isHandshakeCompleted());
                assertTrue(elapsedMs < 700L, "Aborted handshake must fail fast instead of 5s timeout; took " + elapsedMs);
            } finally {
                releaseServer.countDown();
            }
        }
    }

    @Test
    void clearsEndpointSocketTimeoutSafelyForTcpAndSocketExceptionThrowingLocalWrappers() throws Exception {
        // 1. TCP-style Socket supporting setSoTimeout: endpoint + socket both reset to 0ms.
        try (ServerSocket ss = new ServerSocket(0, 2, InetAddress.getByName("127.0.0.1"));
             Socket clientSide = new Socket("127.0.0.1", ss.getLocalPort());
             Socket ignored = ss.accept()) {
            ManagedHttpClientConnection tcpConn = ManagedHttpClientConnectionFactory.INSTANCE.createConnection(clientSide);
            tcpConn.setSocketTimeout(Timeout.ofMilliseconds(400));
            assertEquals(400, clientSide.getSoTimeout());

            BasicHttpContext ctx = new BasicHttpContext();
            InFlightHttpCallHandle handle = new InFlightHttpCallHandle();
            ctx.setAttribute(DeadlineAwareHijackingExecutor.CALL_HANDLE_ATTR, handle);

            DeadlineAwareHijackingExecutor.clearInactivityTimeoutAfterUpgrade(tcpConn, ctx);
            assertEquals(0, clientSide.getSoTimeout());
            assertTrue(handle.isHandshakeCompleted());
        }

        // 2. NamedPipeSocket / DomainSocket wrapper behavior: setSoTimeout throws SocketException -> gracefully ignored, endpoint cleared.
        Socket unsupportedSoTimeoutSocket = new Socket() {
            @Override
            public void setSoTimeout(int timeout) throws SocketException {
                throw new SocketException("Socket is not connected");
            }
        };
        ManagedHttpClientConnection localConn = ManagedHttpClientConnectionFactory.INSTANCE.createConnection(unsupportedSoTimeoutSocket);
        localConn.setSocketTimeout(Timeout.ofMilliseconds(400));

        BasicHttpContext localCtx = new BasicHttpContext();
        InFlightHttpCallHandle localHandle = new InFlightHttpCallHandle();
        localCtx.setAttribute(DeadlineAwareHijackingExecutor.CALL_HANDLE_ATTR, localHandle);

        DeadlineAwareHijackingExecutor.clearInactivityTimeoutAfterUpgrade(localConn, localCtx);
        assertEquals(Timeout.ZERO_MILLISECONDS, localConn.getSocketTimeout());
        assertTrue(localHandle.isHandshakeCompleted());
    }

    @Test
    void rejectsZeroBudgetAndTlsSslConfig() throws Exception {
        URI host = URI.create("unix:///var/run/docker.sock");
        assertThrows(IllegalArgumentException.class, () -> new DeadlineAwareDockerHttpClient(
                host, () -> null, 4, Duration.ofSeconds(1), Duration.ofSeconds(2)));

        try (DeadlineAwareDockerHttpClient client = new DeadlineAwareDockerHttpClient(
                host, null, 4, Duration.ofSeconds(1), Duration.ofSeconds(2))) {
            InFlightHttpCallHandle handle = new InFlightHttpCallHandle();
            Request req = Request.builder().method(Request.Method.GET).path("/version").build();
            assertThrows(IllegalStateException.class, () -> client.execute(
                    req, new CallSpec(Duration.ZERO, Duration.ZERO, false, handle)));
            assertTrue(handle.isAborted());
        }
    }

    @Test
    void doesNotMarkHandshakeCompletedOrClearTimeoutOnNon2xxStreamingResponseAndClosesHijackedInput() throws Exception {
        try (ServerSocket server = new ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"))) {
            Thread serverThread = Thread.ofVirtual().start(() -> {
                try {
                    // 1. Streaming exec returns 500 Internal Server Error
                    try (Socket s1 = server.accept()) {
                        readUntilBlankLine(s1.getInputStream());
                        OutputStream out = s1.getOutputStream();
                        out.write(("HTTP/1.1 500 Internal Server Error\r\n"
                                + "Content-Length: 4\r\n"
                                + "Connection: close\r\n\r\nfail").getBytes(StandardCharsets.US_ASCII));
                        out.flush();
                    }
                    // 2. Hijacked exec returns 404 Not Found instead of 101 Switching Protocols
                    try (Socket s2 = server.accept()) {
                        readUntilBlankLine(s2.getInputStream());
                        OutputStream out = s2.getOutputStream();
                        out.write(("HTTP/1.1 404 Not Found\r\n"
                                + "Content-Length: 7\r\n"
                                + "Connection: close\r\n\r\nmissing").getBytes(StandardCharsets.US_ASCII));
                        out.flush();
                    }
                } catch (IOException ignored) {
                }
            });

            URI host = URI.create("tcp://127.0.0.1:" + server.getLocalPort());
            try (DeadlineAwareDockerHttpClient client = new DeadlineAwareDockerHttpClient(
                    host, null, 4, Duration.ofSeconds(1), Duration.ofSeconds(2))) {

                InFlightHttpCallHandle errHandle = new InFlightHttpCallHandle();
                Request stream500 = Request.builder().method(Request.Method.POST).path("/exec/e500/start").build();
                try (Response resp = client.execute(
                        stream500, new CallSpec(Duration.ofMillis(400), Duration.ofMillis(400), true, errHandle))) {
                    assertEquals(500, resp.getStatusCode());
                    assertFalse(errHandle.isHandshakeCompleted(), "Non-2xx streaming response must NOT mark handshake completed");
                }

                AtomicBoolean hijackedClosed = new AtomicBoolean(false);
                InputStream trackedHijacked = new ByteArrayInputStream("abc".getBytes(StandardCharsets.US_ASCII)) {
                    @Override
                    public void close() throws IOException {
                        hijackedClosed.set(true);
                        super.close();
                    }
                };
                InFlightHttpCallHandle hijackErrHandle = new InFlightHttpCallHandle();
                Request hijack404 = Request.builder()
                        .method(Request.Method.POST)
                        .path("/exec/e404/start")
                        .hijackedInput(trackedHijacked)
                        .build();
                assertThrows(RuntimeException.class, () -> client.execute(
                        hijack404, new CallSpec(Duration.ofMillis(400), Duration.ofMillis(400), true, hijackErrHandle)));
                assertFalse(hijackErrHandle.isHandshakeCompleted());
                assertTrue(hijackErrHandle.isAborted());
                assertTrue(hijackedClosed.get(), "Hijacked input must be closed on upgrade failure");
            }
            serverThread.join(2_000);
        }
    }

    @Test
    void cancelsPooledKeepAliveReusedConnectionAndClosesMultipleRegisteredResources() throws Exception {
        try (ServerSocket server = new ServerSocket(0, 4, InetAddress.getByName("127.0.0.1"))) {
            AtomicInteger acceptedCount = new AtomicInteger(0);
            CountDownLatch secondRequestRead = new CountDownLatch(1);
            CountDownLatch releaseServer = new CountDownLatch(1);

            Thread serverThread = Thread.ofVirtual().start(() -> {
                try (Socket s = server.accept()) {
                    acceptedCount.incrementAndGet();
                    InputStream in = s.getInputStream();
                    OutputStream out = s.getOutputStream();

                    // First request: keep-alive 200 OK
                    readUntilBlankLine(in);
                    out.write(("HTTP/1.1 200 OK\r\n"
                            + "Content-Length: 2\r\n\r\nok").getBytes(StandardCharsets.US_ASCII));
                    out.flush();

                    // Second request over the SAME keep-alive TCP socket: stall headers indefinitely
                    readUntilBlankLine(in);
                    secondRequestRead.countDown();
                    releaseServer.await(3, TimeUnit.SECONDS);
                } catch (Exception ignored) {
                }
            });

            URI host = URI.create("tcp://127.0.0.1:" + server.getLocalPort());
            try (DeadlineAwareDockerHttpClient client = new DeadlineAwareDockerHttpClient(
                    host, null, 2, Duration.ofSeconds(1), Duration.ofSeconds(5))) {

                // Request 1 returns persistent connection back to pool
                InFlightHttpCallHandle handle1 = new InFlightHttpCallHandle();
                Request req1 = Request.builder().method(Request.Method.GET).path("/version").build();
                try (Response r1 = client.execute(
                        req1, new CallSpec(Duration.ofSeconds(2), Duration.ofSeconds(1), false, handle1))) {
                    assertEquals(200, r1.getStatusCode());
                    assertEquals("ok", new String(r1.getBody().readAllBytes(), StandardCharsets.US_ASCII));
                }
                assertEquals(1, client.poolStats().getAvailable());

                // Request 2 reuses pooled connection, then aborts before headers arrive
                InFlightHttpCallHandle handle2 = new InFlightHttpCallHandle();
                Thread.ofVirtual().start(() -> {
                    try {
                        if (secondRequestRead.await(1, TimeUnit.SECONDS)) {
                            Thread.sleep(50);
                            handle2.abort();
                        }
                    } catch (InterruptedException ignored) {
                        Thread.currentThread().interrupt();
                    }
                });

                Request req2 = Request.builder().method(Request.Method.GET).path("/containers/c1/json").build();
                long start = System.nanoTime();
                assertThrows(RuntimeException.class, () -> client.execute(
                        req2, new CallSpec(Duration.ofSeconds(5), Duration.ofSeconds(1), false, handle2)));
                long elapsedMs = Duration.ofNanos(System.nanoTime() - start).toMillis();

                assertEquals(1, acceptedCount.get(), "Second call must have reused the pooled keep-alive connection");
                assertTrue(handle2.isAborted());
                assertTrue(elapsedMs < 700L, "Aborting pooled keep-alive call must fail fast, took " + elapsedMs + " ms");
            } finally {
                releaseServer.countDown();
            }
            serverThread.join(2_000);
        }

        // Verify InFlightHttpCallHandle closes ALL registered Closeables + HttpRequest + Socket without overwriting
        InFlightHttpCallHandle multiHandle = new InFlightHttpCallHandle();
        HttpGet req = new HttpGet("http://localhost/test");
        AtomicBoolean c1Closed = new AtomicBoolean(false);
        AtomicBoolean c2Closed = new AtomicBoolean(false);
        AtomicBoolean sockClosed = new AtomicBoolean(false);
        Socket mockSocket = new Socket() {
            @Override
            public synchronized void close() {
                sockClosed.set(true);
            }
        };
        multiHandle.registerRequest(req);
        multiHandle.registerSocket(mockSocket);
        multiHandle.registerCloseable((Closeable) () -> c1Closed.set(true));
        multiHandle.registerCloseable((Closeable) () -> c2Closed.set(true));

        assertTrue(multiHandle.abort());
        assertFalse(multiHandle.abort());
        assertTrue(req.isAborted());
        assertTrue(sockClosed.get());
        assertTrue(c1Closed.get());
        assertTrue(c2Closed.get());
    }

    private static void readUntilBlankLine(InputStream in) throws IOException {
        StringBuilder sb = new StringBuilder();
        int b;
        while ((b = in.read()) != -1) {
            sb.append((char) b);
            int len = sb.length();
            if (len >= 4 && sb.substring(len - 4).equals("\r\n\r\n")) {
                return;
            }
        }
    }
}
