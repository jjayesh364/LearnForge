package com.assessment.worker.execution;

import com.assessment.worker.config.AppArmorMode;
import com.assessment.worker.config.DockerConnectionConfig;
import com.assessment.worker.config.DockerConnectionConfig.ApiNegotiationMode;
import com.assessment.worker.config.SandboxLimitsConfig;
import com.assessment.worker.config.SeccompProfileLoader;
import com.assessment.worker.docker.DeadlineAwareDockerHttpClient;
import com.assessment.worker.docker.DeadlineAwareDockerHttpClient.CallScope;
import com.assessment.worker.docker.DeadlineAwareDockerHttpClient.CallSpec;
import com.assessment.worker.docker.DockerClientFactory;
import com.assessment.worker.docker.DockerGateway;
import com.assessment.worker.docker.DockerJavaGateway;
import com.assessment.worker.docker.DockerLifecycleException;
import com.assessment.worker.docker.DockerLifecycleException.Reason;
import com.assessment.worker.docker.HardenedSandboxConfigFactory;
import com.assessment.worker.docker.InFlightHttpCallHandle;
import com.assessment.worker.docker.SandboxContainerLifecycle;
import com.assessment.worker.docker.WorkerExecBulkhead;
import com.assessment.worker.docker.WorkerExecBulkhead.PermitLease;
import com.assessment.worker.docker.WorkerExecBulkhead.WorkerHealthStatus;
import com.assessment.worker.execution.ExecResult.TerminationReason;
import com.github.dockerjava.api.DockerClient;
import com.github.dockerjava.core.DefaultDockerClientConfig;
import com.github.dockerjava.core.DockerClientConfig;
import com.github.dockerjava.core.DockerClientImpl;
import com.github.dockerjava.core.RemoteApiVersion;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class Stage52TransportBulkheadTest {

    @Test
    void sharesSingleWorkerBulkheadAcrossJobsRejectsOverflowZeroWaitAndKeepsCleanupIsolated() throws Exception {
        CountDownLatch twoStreamsActive = new CountDownLatch(2);
        CountDownLatch releaseStreams = new CountDownLatch(1);
        AtomicInteger cleanupStopCalls = new AtomicInteger();
        AtomicInteger cleanupKillCalls = new AtomicInteger();
        AtomicInteger cleanupRemoveCalls = new AtomicInteger();
        AtomicInteger cleanupListCalls = new AtomicInteger();

        try (var serverPool = Executors.newVirtualThreadPerTaskExecutor();
             ServerSocket execServer = new ServerSocket(0, 16, InetAddress.getByName("127.0.0.1"));
             ServerSocket cleanupServer = new ServerSocket(0, 16, InetAddress.getByName("127.0.0.1"))) {

            serverPool.submit(() -> acceptLoop(execServer, s -> handleHungExecServer(s, twoStreamsActive, releaseStreams)));
            serverPool.submit(() -> acceptLoop(cleanupServer, s -> handleCleanupServer(
                    s, cleanupStopCalls, cleanupKillCalls, cleanupRemoveCalls, cleanupListCalls)));

            DockerConnectionConfig dummyCfg = loopbackDummyConfig("worker-shared-stage52", Duration.ofSeconds(4));
            DockerClientConfig clientCfg = DefaultDockerClientConfig.createDefaultConfigBuilder()
                    .withDockerHost(URI_TCP(execServer).toString())
                    .withApiVersion(RemoteApiVersion.VERSION_1_44)
                    .build();

            try (DeadlineAwareDockerHttpClient execHttp = new DeadlineAwareDockerHttpClient(
                    URI_TCP(execServer), null, 4, Duration.ofSeconds(1), Duration.ofSeconds(4));
                 DeadlineAwareDockerHttpClient cleanupHttp = new DeadlineAwareDockerHttpClient(
                         URI_TCP(cleanupServer), null, 4, Duration.ofSeconds(1), Duration.ofSeconds(2));
                 DockerClient execClient = DockerClientImpl.getInstance(clientCfg, execHttp);
                 DockerClient cleanupClient = DockerClientImpl.getInstance(clientCfg, cleanupHttp);
                 DockerJavaGateway sharedGateway = new DockerJavaGateway(
                         execClient, cleanupClient, new WorkerExecBulkhead(2), execHttp, cleanupHttp);
                 SandboxContainerLifecycle sharedLifecycle = new SandboxContainerLifecycle(
                         sharedGateway,
                         dummyCfg,
                         SandboxLimitsConfig.standardM2Defaults(),
                         AppArmorMode.WSL2_DEV_DISABLED,
                         new HardenedSandboxConfigFactory(
                                 dummyCfg,
                                 SandboxLimitsConfig.standardM2Defaults(),
                                 AppArmorMode.WSL2_DEV_DISABLED,
                                 SeccompProfileLoader.loadFromEnvironment(Map.of())
                         )
                 )) {

                DockerExecExecutor job1Executor = new DockerExecExecutor(sharedGateway);
                DockerExecExecutor job2Executor = new DockerExecExecutor(sharedGateway);
                DockerExecExecutor job3Executor = new DockerExecExecutor(sharedGateway);

                Future<ExecResult> f1 = serverPool.submit(() -> job1Executor.execute(
                        "cid-1", List.of("/bin/echo", "1"), null, Duration.ofSeconds(6), () -> {}));
                Future<ExecResult> f2 = serverPool.submit(() -> job2Executor.execute(
                        "cid-2", List.of("/bin/echo", "2"), null, Duration.ofSeconds(6), () -> {}));

                assertTrue(twoStreamsActive.await(3, TimeUnit.SECONDS), "Both concurrent streams should start");
                assertEquals(2, sharedGateway.execBulkhead().healthSnapshot().activePermits());
                assertEquals(0, sharedGateway.execBulkhead().healthSnapshot().availablePermits());

                // 3rd job fails fast with zero queuing on both exec and container create
                AtomicBoolean job3KillCalled = new AtomicBoolean(false);
                long overflowStart = System.nanoTime();
                ExecResult overflowResult = job3Executor.execute(
                        "cid-3", List.of("/bin/echo", "3"), null, Duration.ofSeconds(5), () -> job3KillCalled.set(true));
                long overflowMs = Duration.ofNanos(System.nanoTime() - overflowStart).toMillis();

                assertEquals(TerminationReason.EXEC_FAILED, overflowResult.terminationReason());
                assertTrue(job3KillCalled.get());
                assertTrue(overflowMs < 250L, "Bulkhead saturation must reject immediately, took " + overflowMs + " ms");

                assertThrows(DockerLifecycleException.class, () -> sharedLifecycle.create(UUID.randomUUID(), 9L));

                // Cleanup & orphan listing STILL bypass WorkerExecBulkhead and use isolated cleanupClient pool
                sharedLifecycle.destroySafely("cid-clean");
                assertTrue(sharedGateway.listSandboxContainers().isEmpty());
                assertEquals(1, cleanupStopCalls.get());
                assertEquals(1, cleanupRemoveCalls.get());
                assertEquals(1, cleanupListCalls.get());
                assertEquals(0, cleanupKillCalls.get());

                releaseStreams.countDown();
                assertEquals(TerminationReason.COMPLETED, f1.get(3, TimeUnit.SECONDS).terminationReason());
                assertEquals(TerminationReason.COMPLETED, f2.get(3, TimeUnit.SECONDS).terminationReason());
                assertEquals(0, sharedGateway.execBulkhead().healthSnapshot().activePermits());
                assertEquals(2, sharedGateway.execBulkhead().healthSnapshot().availablePermits());
            } finally {
                releaseStreams.countDown();
            }
        }
    }

    @Test
    void holdsPermitUntilIoUnwindsAfterCallerTimeoutAndTransitionsToUnhealthyIfStuck() throws Exception {
        AtomicLong clock = new AtomicLong(50_000_000_000L);
        WorkerExecBulkhead bulkhead = new WorkerExecBulkhead(
                1,
                Duration.ofMillis(200),
                1,
                1,
                clock::get
        );
        DockerGateway mockGateway = mock(DockerGateway.class);
        when(mockGateway.execBulkhead()).thenReturn(bulkhead);
        when(mockGateway.executionConnectTimeout()).thenReturn(Duration.ofSeconds(1));
        when(mockGateway.executionResponseTimeout()).thenReturn(Duration.ofSeconds(2));

        CountDownLatch createEntered = new CountDownLatch(1);
        CountDownLatch releaseStuckIo = new CountDownLatch(1);
        AtomicInteger createCalls = new AtomicInteger();

        when(mockGateway.createExec("cid-stuck", "65534:65534", List.of("/bin/sleep", "10"), false))
                .thenAnswer(inv -> {
                    createCalls.incrementAndGet();
                    createEntered.countDown();
                    try {
                        releaseStuckIo.await(5, TimeUnit.SECONDS);
                    } catch (InterruptedException ignored) {
                        // Simulate stubborn transport still unwinding past interrupt until gate releases
                        releaseStuckIo.await(5, TimeUnit.SECONDS);
                    }
                    return "exec-never-used";
                });

        DockerExecExecutor executor = new DockerExecExecutor(mockGateway, bulkhead, clock::get);

        long startWall = System.nanoTime();
        ExecResult timedOut = executor.execute(
                "cid-stuck", List.of("/bin/sleep", "10"), null, Duration.ofMillis(120), () -> {});
        long callerElapsedMs = Duration.ofNanos(System.nanoTime() - startWall).toMillis();

        assertTrue(createEntered.await(1, TimeUnit.SECONDS));
        assertEquals(TerminationReason.TIMED_OUT, timedOut.terminationReason());
        assertTrue(callerElapsedMs < 500L);

        // Permit MUST remain held while I/O has NOT unwound yet
        assertEquals(1, bulkhead.healthSnapshot().activePermits());
        assertEquals(0, bulkhead.healthSnapshot().availablePermits());

        // Advance monotonic clock past stuck grace -> UNHEALTHY & rejects new jobs immediately without calling Docker
        clock.addAndGet(Duration.ofMillis(250).toNanos());
        assertEquals(WorkerHealthStatus.UNHEALTHY, bulkhead.healthSnapshot().status());
        assertFalse(bulkhead.isAcceptingNewJobs());

        AtomicBoolean rejectedKill = new AtomicBoolean(false);
        ExecResult rejected = executor.execute(
                "cid-new", List.of("/bin/true"), null, Duration.ofSeconds(2), () -> rejectedKill.set(true));
        assertEquals(TerminationReason.EXEC_FAILED, rejected.terminationReason());
        assertTrue(rejectedKill.get());
        assertEquals(1, createCalls.get(), "Unhealthy worker must reject before invoking Docker createExec");

        // Once underlying HTTP task unwinds, permit returns cleanly (availablePermits=1)
        releaseStuckIo.countDown();
        long deadline = System.nanoTime() + Duration.ofSeconds(2).toNanos();
        while (bulkhead.healthSnapshot().activePermits() > 0 && System.nanoTime() < deadline) {
            Thread.sleep(10);
        }
        assertEquals(0, bulkhead.healthSnapshot().activePermits());
        assertEquals(1, bulkhead.healthSnapshot().availablePermits());
    }

    @Test
    void enforcesSingleMonotonicDeadlineAcrossHandshakeAndQuietStreamingOverLoopbackTcp() throws Exception {
        // Case A: slow handshake (400ms) leaves only ~500ms of 900ms total budget (NOT a fresh 900ms) -> TIMED_OUT around ~900ms.
        // Case B: fast handshake (60ms) + 550ms quiet stream pause > 200ms responseTimeout still completes cleanly within 1400ms test budget.
        try (var pool = Executors.newVirtualThreadPerTaskExecutor();
             ServerSocket slowHandshakeServer = new ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"));
             ServerSocket quietStreamServer = new ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"))) {

            pool.submit(() -> acceptLoop(slowHandshakeServer, Stage52TransportBulkheadTest::handleSlowHandshakeThenLongQuietStream));
            pool.submit(() -> acceptLoop(quietStreamServer, Stage52TransportBulkheadTest::handleFastHandshakeThenQuietOkStream));

            DockerConnectionConfig dummyCfg = loopbackDummyConfig("worker-deadline-continuity", Duration.ofMillis(200));
            DockerClientConfig clientCfg = DefaultDockerClientConfig.createDefaultConfigBuilder()
                    .withDockerHost(URI_TCP(slowHandshakeServer).toString())
                    .withApiVersion(RemoteApiVersion.VERSION_1_44)
                    .build();

            // Case A
            try (DeadlineAwareDockerHttpClient execHttp = new DeadlineAwareDockerHttpClient(
                    URI_TCP(slowHandshakeServer), null, 4, Duration.ofSeconds(1), Duration.ofSeconds(2));
                 DeadlineAwareDockerHttpClient cleanupHttp = new DeadlineAwareDockerHttpClient(
                         URI_TCP(slowHandshakeServer), null, 2, Duration.ofSeconds(1), Duration.ofSeconds(1));
                 DockerClient execClient = DockerClientImpl.getInstance(clientCfg, execHttp);
                 DockerClient cleanupClient = DockerClientImpl.getInstance(clientCfg, cleanupHttp);
                 DockerJavaGateway gateway = new DockerJavaGateway(
                         execClient, cleanupClient, new WorkerExecBulkhead(4), execHttp, cleanupHttp)) {

                DockerExecExecutor executor = new DockerExecExecutor(gateway);
                AtomicBoolean killed = new AtomicBoolean(false);
                long start = System.nanoTime();
                ExecResult res = executor.execute(
                        "cid-slow-hs", List.of("/bin/sleep", "2"), null, Duration.ofMillis(900), () -> killed.set(true));
                long elapsedMs = Duration.ofNanos(System.nanoTime() - start).toMillis();

                assertEquals(TerminationReason.TIMED_OUT, res.terminationReason());
                assertTrue(killed.get());
                assertTrue(elapsedMs < 1_350L, "Slow handshake + stream must share ONE 900ms deadline; took " + elapsedMs + " ms");

                long waitPermitEnd = System.nanoTime() + Duration.ofSeconds(2).toNanos();
                while (gateway.execBulkhead().healthSnapshot().activePermits() > 0 && System.nanoTime() < waitPermitEnd) {
                    Thread.sleep(10);
                }
                assertEquals(0, gateway.execBulkhead().healthSnapshot().activePermits());
            }

            // Case B: responseTimeout=200ms, quiet pause=550ms (> 200ms!), testBudget=1800ms -> MUST succeed!
            try (DeadlineAwareDockerHttpClient execHttp = new DeadlineAwareDockerHttpClient(
                    URI_TCP(quietStreamServer), null, 4, Duration.ofSeconds(1), Duration.ofMillis(200));
                 DeadlineAwareDockerHttpClient cleanupHttp = new DeadlineAwareDockerHttpClient(
                         URI_TCP(quietStreamServer), null, 2, Duration.ofSeconds(1), Duration.ofSeconds(1));
                 DockerClient execClient = DockerClientImpl.getInstance(clientCfg, execHttp);
                 DockerClient cleanupClient = DockerClientImpl.getInstance(clientCfg, cleanupHttp);
                 DockerJavaGateway gateway = new DockerJavaGateway(
                         execClient, cleanupClient, new WorkerExecBulkhead(4), execHttp, cleanupHttp)) {

                DockerExecExecutor executor = new DockerExecExecutor(gateway);
                ExecResult res = executor.execute(
                        "cid-quiet-ok", List.of("/bin/quiet"), null, Duration.ofMillis(1_800), () -> {});

                assertEquals(TerminationReason.COMPLETED, res.terminationReason());
                assertEquals(0, res.exitCode());
                assertEquals("quiet-stage52\n", res.stdoutExcerpt());
                assertEquals(0, gateway.execBulkhead().healthSnapshot().activePermits());
            }
        }
    }

    @Test
    void enforcesSingleSharedMonotonicCleanupDeadlineAcrossStopKillRemoveSequence() {
        DockerConnectionConfig cfg = new DockerConnectionConfig(
                java.net.URI.create("unix:///var/run/docker.sock"),
                ApiNegotiationMode.EXPLICIT_1_44,
                DockerConnectionConfig.DEFAULT_PINNED_IMAGE,
                "linux",
                "amd64",
                Duration.ofSeconds(1),
                Duration.ofSeconds(2),
                Duration.ofMillis(400),
                4,
                "worker-seq-cleanup"
        );
        DockerGateway mockGateway = mock(DockerGateway.class);
        when(mockGateway.cleanupConnectTimeout()).thenReturn(Duration.ofSeconds(1));
        when(mockGateway.cleanupResponseTimeout()).thenReturn(Duration.ofMillis(400));

        // sequenceCap = 400ms * 2 + 1000ms = 1800ms shared across stop -> kill -> remove
        doAnswer(inv -> {
            Thread.sleep(900);
            throw new RuntimeException("stop timeout");
        }).when(mockGateway).stopContainer(eq("cid-seq"), anyInt());
        doAnswer(inv -> {
            Thread.sleep(500);
            return null;
        }).when(mockGateway).killContainer("cid-seq");
        doAnswer(inv -> {
            Thread.sleep(1_200);
            return null;
        }).when(mockGateway).removeContainer("cid-seq", true, true);

        HardenedSandboxConfigFactory configFactory = new HardenedSandboxConfigFactory(
                cfg,
                SandboxLimitsConfig.standardM2Defaults(),
                AppArmorMode.WSL2_DEV_DISABLED,
                SeccompProfileLoader.loadFromEnvironment(Map.of())
        );

        try (SandboxContainerLifecycle lifecycle = new SandboxContainerLifecycle(
                mockGateway, cfg, SandboxLimitsConfig.standardM2Defaults(), AppArmorMode.WSL2_DEV_DISABLED, configFactory)) {
            long start = System.nanoTime();
            DockerLifecycleException ex = assertThrows(
                    DockerLifecycleException.class,
                    () -> lifecycle.destroySafely("cid-seq")
            );
            long elapsedMs = Duration.ofNanos(System.nanoTime() - start).toMillis();

            assertEquals(Reason.LIFECYCLE_TIMEOUT, ex.getReason());
            assertTrue(elapsedMs < 2_250L,
                    "Stop(900) + Kill(500) + Remove must be bounded by single ~1800ms sequence cap, took " + elapsedMs + " ms");
            verify(mockGateway).removeContainer("cid-seq", true, true);
        }
    }

    @Test
    void newlyCreatedVirtualThreadDuringActiveCallScopeDoesNotInheritCallSpec() throws Exception {
        InFlightHttpCallHandle handle = new InFlightHttpCallHandle();
        CallSpec spec = new CallSpec(Duration.ofSeconds(2), Duration.ofSeconds(1), true, handle);
        AtomicReference<CallSpec> childObservedSpec = new AtomicReference<>(spec);

        try (CallScope ignored = DeadlineAwareDockerHttpClient.enterCallScope(spec)) {
            assertNotNull(DeadlineAwareDockerHttpClient.currentCallSpec());
            Thread child = Thread.ofVirtual().start(() -> childObservedSpec.set(DeadlineAwareDockerHttpClient.currentCallSpec()));
            child.join(2_000);
        }

        assertNull(childObservedSpec.get(), "Child virtual thread must NOT inherit caller CallSpec");
        assertNull(DeadlineAwareDockerHttpClient.currentCallSpec(), "Caller CallSpec must be cleared after CallScope exit");
    }

    @Test
    void outputLimitExceededAndAbortedHandleNeverPolluteCleanupOrReusedExecutorThreads() throws Exception {
        AtomicInteger cleanupKillCount = new AtomicInteger();
        CountDownLatch jobACallStalled = new CountDownLatch(1);
        CountDownLatch releaseStall = new CountDownLatch(1);

        try (ExecutorService reusedExecutor = Executors.newSingleThreadExecutor();
             var serverPool = Executors.newVirtualThreadPerTaskExecutor();
             ServerSocket execServer = new ServerSocket(0, 16, InetAddress.getByName("127.0.0.1"));
             ServerSocket cleanupServer = new ServerSocket(0, 16, InetAddress.getByName("127.0.0.1"))) {

            serverPool.submit(() -> acceptLoop(execServer, s -> handleMixedCallScopeScenariosServer(
                    s, jobACallStalled, releaseStall)));
            serverPool.submit(() -> acceptLoop(cleanupServer, s -> handleCleanupServer(
                    s, new AtomicInteger(), cleanupKillCount, new AtomicInteger(), new AtomicInteger())));

            DockerConnectionConfig dummyCfg = loopbackDummyConfig("worker-scope-regression", Duration.ofSeconds(3));
            DockerClientConfig execCfg = DefaultDockerClientConfig.createDefaultConfigBuilder()
                    .withDockerHost(URI_TCP(execServer).toString())
                    .withApiVersion(RemoteApiVersion.VERSION_1_44)
                    .build();
            DockerClientConfig cleanupCfg = DefaultDockerClientConfig.createDefaultConfigBuilder()
                    .withDockerHost(URI_TCP(cleanupServer).toString())
                    .withApiVersion(RemoteApiVersion.VERSION_1_44)
                    .build();

            try (DeadlineAwareDockerHttpClient execHttp = new DeadlineAwareDockerHttpClient(
                    URI_TCP(execServer), null, 6, Duration.ofSeconds(1), Duration.ofSeconds(3));
                 DeadlineAwareDockerHttpClient cleanupHttp = new DeadlineAwareDockerHttpClient(
                         URI_TCP(cleanupServer), null, 4, Duration.ofSeconds(1), Duration.ofSeconds(2));
                 DockerClient execClient = DockerClientImpl.getInstance(execCfg, execHttp);
                 DockerClient cleanupClient = DockerClientImpl.getInstance(cleanupCfg, cleanupHttp);
                 DockerJavaGateway gateway = new DockerJavaGateway(
                         execClient, cleanupClient, new WorkerExecBulkhead(4), execHttp, cleanupHttp)) {

                DockerExecExecutor executor = new DockerExecExecutor(gateway);

                // 1. OUTPUT_LIMIT_EXCEEDED: direct gateway.killContainer inside sandbox-limit-kill must NOT inherit aborted startHandle!
                AtomicBoolean cleanupThrew = new AtomicBoolean(false);
                ExecResult ole = executor.execute(
                        "cid-ole-scope",
                        List.of("/bin/flood"),
                        null,
                        Duration.ofSeconds(3),
                        () -> {
                            try {
                                gateway.killContainer("cid-ole-scope");
                            } catch (RuntimeException ex) {
                                cleanupThrew.set(true);
                            }
                        }
                );
                assertEquals(TerminationReason.OUTPUT_LIMIT_EXCEEDED, ole.terminationReason());
                assertFalse(cleanupThrew.get(), "Kill callback on sandbox-limit-kill must not inherit aborted startHandle");
                assertEquals(1, cleanupKillCount.get());
                assertNull(DeadlineAwareDockerHttpClient.currentCallSpec());

                // 2. Reused single thread: Job A stalls & times out (aborted handle), Job B is interrupted, Job C succeeds cleanly!
                ExecResult jobA = reusedExecutor.submit(() -> executor.execute(
                        "cid-stall-a", List.of("/bin/stall"), null, Duration.ofMillis(180), () -> {})).get(3, TimeUnit.SECONDS);
                assertEquals(TerminationReason.TIMED_OUT, jobA.terminationReason());

                // Aborted handle followed immediately by cleanup call on the same thread succeeds cleanly
                gateway.killContainer("cid-after-abort");
                assertEquals(2, cleanupKillCount.get());

                // Job B: interrupted mid-stream on reused thread -> leaves CallSpec null and clears resources
                CountDownLatch bStarted = new CountDownLatch(1);
                Future<ExecResult> bFuture = reusedExecutor.submit(() -> {
                    bStarted.countDown();
                    return executor.execute("cid-int-b", List.of("/bin/stall"), null, Duration.ofSeconds(2), () -> {});
                });
                assertTrue(bStarted.await(1, TimeUnit.SECONDS));
                Thread.sleep(60);
                // Interrupt the single worker thread by cancelling or letting Thread interrupt inside task
                reusedExecutor.submit(() -> assertNull(DeadlineAwareDockerHttpClient.currentCallSpec())).get(2, TimeUnit.SECONDS);
                ExecResult bRes = bFuture.get(3, TimeUnit.SECONDS);
                assertEquals(TerminationReason.TIMED_OUT, bRes.terminationReason());

                // Job C on the EXACT same reused thread succeeds with clean timeout/handle
                ExecResult jobC = reusedExecutor.submit(() -> executor.execute(
                        "cid-ok-c", List.of("/bin/ok"), null, Duration.ofSeconds(2), () -> {})).get(3, TimeUnit.SECONDS);
                assertEquals(TerminationReason.COMPLETED, jobC.terminationReason());
                assertEquals(0, jobC.exitCode());
                assertEquals("reused-thread-ok\n", jobC.stdoutExcerpt());

                // Verify direct interrupt path on a streaming thread clears CallSpec & releases permit
                AtomicReference<CallSpec> afterInterruptSpec = new AtomicReference<>();
                CountDownLatch waitInterruptTarget = new CountDownLatch(1);
                AtomicReference<ExecResult> interruptedResult = new AtomicReference<>();
                Thread intThread = Thread.ofPlatform().start(() -> {
                    waitInterruptTarget.countDown();
                    interruptedResult.set(executor.execute(
                            "cid-int-direct", List.of("/bin/stall"), null, Duration.ofSeconds(3), () -> {}));
                    afterInterruptSpec.set(DeadlineAwareDockerHttpClient.currentCallSpec());
                });
                assertTrue(waitInterruptTarget.await(1, TimeUnit.SECONDS));
                Thread.sleep(80);
                intThread.interrupt();
                intThread.join(2_000);
                assertEquals(TerminationReason.EXEC_FAILED, interruptedResult.get().terminationReason());
                assertNull(afterInterruptSpec.get());

                releaseStall.countDown();
                long waitPermits = System.nanoTime() + Duration.ofSeconds(2).toNanos();
                while (gateway.execBulkhead().healthSnapshot().activePermits() > 0 && System.nanoTime() < waitPermits) {
                    Thread.sleep(10);
                }
                assertEquals(0, gateway.execBulkhead().healthSnapshot().activePermits());
            } finally {
                releaseStall.countDown();
            }
        }
    }

    @Test
    void lateCreateRecoveryReleasesExecutionPermitAndCallScopeBeforeReclaimCleanup() throws Exception {
        DockerConnectionConfig cfg = new DockerConnectionConfig(
                java.net.URI.create("unix:///var/run/docker.sock"),
                ApiNegotiationMode.EXPLICIT_1_44,
                DockerConnectionConfig.DEFAULT_PINNED_IMAGE,
                "linux",
                "amd64",
                Duration.ofSeconds(1),
                Duration.ofMillis(120),
                Duration.ofSeconds(2),
                4,
                "worker-late-create-reclaim"
        );
        WorkerExecBulkhead bulkhead = new WorkerExecBulkhead(1);
        DockerGateway mockGateway = mock(DockerGateway.class);
        when(mockGateway.execBulkhead()).thenReturn(bulkhead);
        when(mockGateway.executionConnectTimeout()).thenReturn(Duration.ofSeconds(1));
        when(mockGateway.executionResponseTimeout()).thenReturn(Duration.ofMillis(120));
        when(mockGateway.cleanupConnectTimeout()).thenReturn(Duration.ofSeconds(1));
        when(mockGateway.cleanupResponseTimeout()).thenReturn(Duration.ofSeconds(2));
        when(mockGateway.enterExecutionCallScope(any())).thenCallRealMethod();
        when(mockGateway.enterCleanupCallScope(any())).thenCallRealMethod();

        CountDownLatch allowLateCreateReturn = new CountDownLatch(1);
        CountDownLatch reclaimKillObserved = new CountDownLatch(1);
        CountDownLatch reclaimRemoveDone = new CountDownLatch(1);
        AtomicInteger permitsActiveDuringKill = new AtomicInteger(-1);
        AtomicReference<CallSpec> scopeDuringKill = new AtomicReference<>();

        when(mockGateway.createContainer(eq(cfg.pinnedImage()), any())).thenAnswer(inv -> {
            try {
                allowLateCreateReturn.await(3, TimeUnit.SECONDS);
            } catch (InterruptedException ignored) {
                allowLateCreateReturn.await(3, TimeUnit.SECONDS);
            }
            return "cid-late-released";
        });
        when(mockGateway.listSandboxContainers()).thenReturn(List.of());
        doAnswer(inv -> {
            permitsActiveDuringKill.set(bulkhead.healthSnapshot().activePermits());
            scopeDuringKill.set(DeadlineAwareDockerHttpClient.currentCallSpec());
            // Prove cleanup STILL succeeds even when the sole execution permit is immediately grabbed externally
            try (PermitLease external = bulkhead.tryAcquire("other-job", new InFlightHttpCallHandle()).orElseThrow()) {
                assertEquals(0, bulkhead.healthSnapshot().availablePermits());
            }
            reclaimKillObserved.countDown();
            return null;
        }).when(mockGateway).killContainer("cid-late-released");
        doAnswer(inv -> {
            reclaimRemoveDone.countDown();
            return null;
        }).when(mockGateway).removeContainer("cid-late-released", true, true);

        HardenedSandboxConfigFactory configFactory = new HardenedSandboxConfigFactory(
                cfg,
                SandboxLimitsConfig.standardM2Defaults(),
                AppArmorMode.WSL2_DEV_DISABLED,
                SeccompProfileLoader.loadFromEnvironment(Map.of())
        );

        try (SandboxContainerLifecycle lifecycle = new SandboxContainerLifecycle(
                mockGateway, cfg, SandboxLimitsConfig.standardM2Defaults(), AppArmorMode.WSL2_DEV_DISABLED, configFactory)) {
            Thread.ofVirtual().start(() -> {
                try {
                    Thread.sleep(220);
                } catch (InterruptedException ignored) {
                    Thread.currentThread().interrupt();
                } finally {
                    allowLateCreateReturn.countDown();
                }
            });

            DockerLifecycleException ex = assertThrows(
                    DockerLifecycleException.class,
                    () -> lifecycle.create(UUID.randomUUID(), 42L)
            );
            assertEquals(Reason.LIFECYCLE_TIMEOUT, ex.getReason());
            assertTrue(reclaimKillObserved.await(2, TimeUnit.SECONDS));
            assertTrue(reclaimRemoveDone.await(2, TimeUnit.SECONDS));
            assertEquals(0, permitsActiveDuringKill.get(),
                    "Execution PermitLease MUST be released before late-create reclamation starts");
            assertNotNull(scopeDuringKill.get());
            assertEquals(Duration.ofSeconds(2), scopeDuringKill.get().handshakeOrResponseTimeout());
            assertEquals(0, bulkhead.healthSnapshot().activePermits());
            assertEquals(1, bulkhead.healthSnapshot().availablePermits());
            verify(mockGateway).killContainer("cid-late-released");
            verify(mockGateway).removeContainer("cid-late-released", true, true);
        }
    }

    private static java.net.URI URI_TCP(ServerSocket server) {
        return java.net.URI.create("tcp://127.0.0.1:" + server.getLocalPort());
    }

    private static DockerConnectionConfig loopbackDummyConfig(String workerId, Duration responseTimeout) {
        return new DockerConnectionConfig(
                java.net.URI.create("unix:///var/run/docker.sock"),
                ApiNegotiationMode.EXPLICIT_1_44,
                DockerConnectionConfig.DEFAULT_PINNED_IMAGE,
                "linux",
                "amd64",
                Duration.ofSeconds(1),
                responseTimeout,
                Duration.ofSeconds(2),
                4,
                workerId
        );
    }

    private interface SocketHandler {
        void handle(Socket socket) throws Exception;
    }

    private static void acceptLoop(ServerSocket server, SocketHandler handler) {
        while (!server.isClosed()) {
            try {
                Socket s = server.accept();
                Thread.ofVirtual().start(() -> {
                    try (s) {
                        handler.handle(s);
                    } catch (Exception ignored) {
                    }
                });
            } catch (IOException ex) {
                return;
            }
        }
    }

    private static void handleHungExecServer(
            Socket s,
            CountDownLatch twoStreamsActive,
            CountDownLatch releaseStreams
    ) throws Exception {
        InputStream in = s.getInputStream();
        OutputStream out = s.getOutputStream();
        String reqLine = readRequestHeadAndDiscardBody(in);
        if (reqLine.contains("/exec ") || reqLine.endsWith("/exec HTTP/1.1")) {
            writeJsonResponse(out, 201, "{\"Id\":\"exec-shared\"}");
        } else if (reqLine.contains("/exec/") && reqLine.contains("/start")) {
            out.write(("HTTP/1.1 200 OK\r\n"
                    + "Content-Type: application/vnd.docker.raw-stream\r\n"
                    + "Connection: close\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
            out.flush();
            twoStreamsActive.countDown();
            releaseStreams.await(10, TimeUnit.SECONDS);
            out.write(dockerStdoutFrame("ok\n"));
            out.flush();
        } else if (reqLine.contains("/exec/") && reqLine.contains("/json")) {
            writeJsonResponse(out, 200, "{\"ID\":\"exec-shared\",\"Running\":false,\"ExitCode\":0}");
        } else {
            writeJsonResponse(out, 404, "{}");
        }
    }

    private static void handleCleanupServer(
            Socket s,
            AtomicInteger stopCalls,
            AtomicInteger killCalls,
            AtomicInteger removeCalls,
            AtomicInteger listCalls
    ) throws Exception {
        InputStream in = s.getInputStream();
        OutputStream out = s.getOutputStream();
        String reqLine = readRequestHeadAndDiscardBody(in);
        if (reqLine.contains("/stop")) {
            stopCalls.incrementAndGet();
            out.write("HTTP/1.1 204 No Content\r\nConnection: close\r\n\r\n".getBytes(StandardCharsets.US_ASCII));
            out.flush();
        } else if (reqLine.contains("/kill")) {
            killCalls.incrementAndGet();
            out.write("HTTP/1.1 204 No Content\r\nConnection: close\r\n\r\n".getBytes(StandardCharsets.US_ASCII));
            out.flush();
        } else if (reqLine.startsWith("DELETE ")) {
            removeCalls.incrementAndGet();
            out.write("HTTP/1.1 204 No Content\r\nConnection: close\r\n\r\n".getBytes(StandardCharsets.US_ASCII));
            out.flush();
        } else if (reqLine.contains("/containers/json")) {
            listCalls.incrementAndGet();
            writeJsonResponse(out, 200, "[]");
        } else {
            writeJsonResponse(out, 404, "{}");
        }
    }

    private static void handleSlowHandshakeThenLongQuietStream(Socket s) throws Exception {
        InputStream in = s.getInputStream();
        OutputStream out = s.getOutputStream();
        String reqLine = readRequestHeadAndDiscardBody(in);
        if (reqLine.endsWith("/exec HTTP/1.1") || reqLine.contains("/containers/")) {
            writeJsonResponse(out, 201, "{\"Id\":\"exec-slow-hs\"}");
        } else if (reqLine.contains("/start")) {
            Thread.sleep(400);
            out.write(("HTTP/1.1 200 OK\r\n"
                    + "Content-Type: application/vnd.docker.raw-stream\r\n"
                    + "Connection: close\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
            out.flush();
            Thread.sleep(2_000);
        } else {
            writeJsonResponse(out, 200, "{\"ID\":\"exec-slow-hs\",\"Running\":false,\"ExitCode\":0}");
        }
    }

    private static void handleFastHandshakeThenQuietOkStream(Socket s) throws Exception {
        InputStream in = s.getInputStream();
        OutputStream out = s.getOutputStream();
        String reqLine = readRequestHeadAndDiscardBody(in);
        if (reqLine.contains("/containers/") && reqLine.contains("/exec")) {
            writeJsonResponse(out, 201, "{\"Id\":\"exec-quiet\"}");
        } else if (reqLine.contains("/start")) {
            Thread.sleep(60);
            out.write(("HTTP/1.1 200 OK\r\n"
                    + "Content-Type: application/vnd.docker.raw-stream\r\n"
                    + "Connection: close\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
            out.flush();
            // Longer than 200ms responseTimeout; succeeds ONLY because SO_TIMEOUT cleared after upgrade
            Thread.sleep(550);
            out.write(dockerStdoutFrame("quiet-stage52\n"));
            out.flush();
        } else if (reqLine.contains("/exec/") && reqLine.contains("/json")) {
            writeJsonResponse(out, 200, "{\"ID\":\"exec-quiet\",\"Running\":false,\"ExitCode\":0}");
        } else {
            writeJsonResponse(out, 404, "{}");
        }
    }

    private static void handleMixedCallScopeScenariosServer(
            Socket s,
            CountDownLatch jobACallStalled,
            CountDownLatch releaseStall
    ) throws Exception {
        InputStream in = s.getInputStream();
        OutputStream out = s.getOutputStream();
        String reqLine = readRequestHeadAndDiscardBody(in);
        if (reqLine.contains("/cid-ole-scope/exec")) {
            writeJsonResponse(out, 201, "{\"Id\":\"exec-ole\"}");
        } else if (reqLine.contains("/exec-ole/start")) {
            out.write(("HTTP/1.1 200 OK\r\n"
                    + "Content-Type: application/vnd.docker.raw-stream\r\n"
                    + "Connection: close\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
            byte[] chunk = dockerStdoutFrame("A".repeat(70_000));
            for (int i = 0; i < 5; i++) {
                out.write(chunk);
            }
            out.flush();
        } else if (reqLine.contains("/cid-ok-c/exec")) {
            writeJsonResponse(out, 201, "{\"Id\":\"exec-ok-c\"}");
        } else if (reqLine.contains("/exec-ok-c/start")) {
            out.write(("HTTP/1.1 200 OK\r\n"
                    + "Content-Type: application/vnd.docker.raw-stream\r\n"
                    + "Connection: close\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
            out.flush();
            out.write(dockerStdoutFrame("reused-thread-ok\n"));
            out.flush();
        } else if (reqLine.contains("/exec-ok-c/json")) {
            writeJsonResponse(out, 200, "{\"ID\":\"exec-ok-c\",\"Running\":false,\"ExitCode\":0}");
        } else if (reqLine.contains("/containers/") && reqLine.endsWith("/exec HTTP/1.1")) {
            writeJsonResponse(out, 201, "{\"Id\":\"exec-stall\"}");
        } else if (reqLine.contains("/exec-stall/start")) {
            jobACallStalled.countDown();
            releaseStall.await(5, TimeUnit.SECONDS);
        } else {
            writeJsonResponse(out, 404, "{}");
        }
    }

    private static byte[] dockerStdoutFrame(String text) {
        byte[] payload = text.getBytes(StandardCharsets.UTF_8);
        ByteBuffer buf = ByteBuffer.allocate(8 + payload.length);
        buf.put((byte) 1); // STDOUT
        buf.put((byte) 0);
        buf.put((byte) 0);
        buf.put((byte) 0);
        buf.putInt(payload.length);
        buf.put(payload);
        return buf.array();
    }

    private static void writeJsonResponse(OutputStream out, int status, String json) throws IOException {
        byte[] body = json.getBytes(StandardCharsets.UTF_8);
        String reason = status == 201 ? "Created" : (status == 200 ? "OK" : "Not Found");
        String head = "HTTP/1.1 " + status + " " + reason + "\r\n"
                + "Content-Type: application/json\r\n"
                + "Content-Length: " + body.length + "\r\n"
                + "Connection: close\r\n\r\n";
        out.write(head.getBytes(StandardCharsets.US_ASCII));
        out.write(body);
        out.flush();
    }

    private static String readRequestHeadAndDiscardBody(InputStream in) throws IOException {
        StringBuilder head = new StringBuilder();
        int prev3 = -1, prev2 = -1, prev1 = -1;
        int b;
        while ((b = in.read()) != -1) {
            head.append((char) b);
            if (prev3 == '\r' && prev2 == '\n' && prev1 == '\r' && b == '\n') {
                break;
            }
            prev3 = prev2;
            prev2 = prev1;
            prev1 = b;
        }
        String headStr = head.toString();
        int contentLength = 0;
        for (String line : headStr.split("\r\n")) {
            int colon = line.indexOf(':');
            if (colon > 0 && line.substring(0, colon).trim().equalsIgnoreCase("Content-Length")) {
                contentLength = Integer.parseInt(line.substring(colon + 1).trim());
            }
        }
        if (contentLength > 0) {
            in.readNBytes(contentLength);
        }
        int nl = headStr.indexOf("\r\n");
        return nl >= 0 ? headStr.substring(0, nl) : headStr;
    }
}
