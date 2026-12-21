package com.assessment.worker.execution;

import com.assessment.worker.docker.DockerGateway;
import com.assessment.worker.execution.ExecResult.TerminationReason;
import com.github.dockerjava.api.async.ResultCallback;
import com.github.dockerjava.api.command.InspectExecResponse;
import com.github.dockerjava.api.model.Frame;
import com.github.dockerjava.api.model.StreamType;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.io.Closeable;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class DockerExecExecutorTest {

    @Mock
    private DockerGateway dockerGateway;

    @Test
    void deliversBoundedStdinAndCapturesStdoutOnNormalEof() {
        byte[] payload = "tar-stream-bytes".getBytes(StandardCharsets.UTF_8);
        byte[] received = new byte[payload.length];

        when(dockerGateway.createExec("cid-1", "65534:65534", List.of("/bin/tar", "-m", "-xf", "-"), true))
                .thenReturn("exec-1");
        doAnswer(inv -> {
            InputStream stdin = inv.getArgument(1);
            @SuppressWarnings("unchecked")
            ResultCallback<Frame> callback = inv.getArgument(2);
            assertNotNull(stdin);
            assertEquals(payload.length, stdin.readNBytes(received, 0, received.length));
            assertEquals(-1, stdin.read());
            callback.onNext(new Frame(StreamType.STDOUT, "ok\n".getBytes(StandardCharsets.UTF_8)));
            callback.onComplete();
            return null;
        }).when(dockerGateway).startExec(eq("exec-1"), any(), any());

        InspectExecResponse inspect = finishedInspect(0L);
        when(dockerGateway.inspectExec("exec-1")).thenReturn(inspect);

        AtomicBoolean killed = new AtomicBoolean(false);
        DockerExecExecutor executor = new DockerExecExecutor(dockerGateway);
        ExecResult result = executor.execute(
                "cid-1",
                List.of("/bin/tar", "-m", "-xf", "-"),
                payload,
                Duration.ofSeconds(2),
                () -> killed.set(true)
        );

        assertEquals(TerminationReason.COMPLETED, result.terminationReason());
        assertEquals(0, result.exitCode());
        assertArrayEquals(payload, received);
        assertEquals("ok\n", result.stdoutExcerpt());
        assertFalse(killed.get());
    }

    @Test
    void treatsWindowsNamedPipeEofAsCompletedOnlyWhenExecInspectConfirmsExitZero() {
        byte[] payload = "tar-stream-bytes".getBytes(StandardCharsets.UTF_8);
        byte[] received = new byte[payload.length];

        when(dockerGateway.createExec("cid-npipe-ok", "65534:65534", List.of("/bin/tar", "-m", "-xf", "-"), true))
                .thenReturn("exec-npipe-ok");
        doAnswer(inv -> {
            InputStream stdin = inv.getArgument(1);
            @SuppressWarnings("unchecked")
            ResultCallback<Frame> callback = inv.getArgument(2);
            assertNotNull(stdin);
            assertEquals(payload.length, stdin.readNBytes(received, 0, received.length));
            callback.onNext(new Frame(StreamType.STDOUT, "extracted\n".getBytes(StandardCharsets.UTF_8)));
            callback.onError(new IOException(new IOException("The pipe has been ended")));
            return null;
        }).when(dockerGateway).startExec(eq("exec-npipe-ok"), any(), any());

        InspectExecResponse inspect = finishedInspect(0L);
        when(dockerGateway.inspectExec("exec-npipe-ok")).thenReturn(inspect);

        AtomicBoolean killed = new AtomicBoolean(false);
        DockerExecExecutor executor = new DockerExecExecutor(dockerGateway);
        ExecResult result = executor.execute(
                "cid-npipe-ok",
                List.of("/bin/tar", "-m", "-xf", "-"),
                payload,
                Duration.ofSeconds(2),
                () -> killed.set(true)
        );

        assertEquals(TerminationReason.COMPLETED, result.terminationReason());
        assertEquals(0, result.exitCode());
        assertEquals("extracted\n", result.stdoutExcerpt());
        assertArrayEquals(payload, received);
        assertFalse(killed.get());
    }

    @Test
    void doesNotTreatWindowsNamedPipeEofAsSuccessWhenExecExitCodeIsNonZero() {
        when(dockerGateway.createExec("cid-npipe-nonzero", "65534:65534", List.of("/bin/tar", "-m", "-xf", "-"), true))
                .thenReturn("exec-npipe-nonzero");
        doAnswer(inv -> {
            @SuppressWarnings("unchecked")
            ResultCallback<Frame> callback = inv.getArgument(2);
            callback.onNext(new Frame(StreamType.STDERR, "tar: bad header\n".getBytes(StandardCharsets.UTF_8)));
            callback.onError(new IOException(new IOException("The pipe has been ended")));
            return null;
        }).when(dockerGateway).startExec(eq("exec-npipe-nonzero"), any(), any());

        InspectExecResponse inspect = finishedInspect(2L);
        when(dockerGateway.inspectExec("exec-npipe-nonzero")).thenReturn(inspect);

        AtomicBoolean killed = new AtomicBoolean(false);
        DockerExecExecutor executor = new DockerExecExecutor(dockerGateway);
        ExecResult result = executor.execute(
                "cid-npipe-nonzero",
                List.of("/bin/tar", "-m", "-xf", "-"),
                new byte[]{1, 2, 3},
                Duration.ofSeconds(2),
                () -> killed.set(true)
        );

        assertEquals(TerminationReason.COMPLETED, result.terminationReason());
        assertEquals(2, result.exitCode());
        assertEquals("tar: bad header\n", result.stderrExcerpt());
    }

    @Test
    void failsClosedWhenExecInspectionThrowsAfterWindowsNamedPipeEof() {
        when(dockerGateway.createExec("cid-inspect-err", "65534:65534", List.of("/bin/tar", "-m", "-xf", "-"), true))
                .thenReturn("exec-inspect-err");
        doAnswer(inv -> {
            @SuppressWarnings("unchecked")
            ResultCallback<Frame> callback = inv.getArgument(2);
            callback.onError(new IOException("The pipe has been ended"));
            return null;
        }).when(dockerGateway).startExec(eq("exec-inspect-err"), any(), any());
        when(dockerGateway.inspectExec("exec-inspect-err")).thenThrow(new IllegalStateException("daemon unavailable"));

        AtomicBoolean killed = new AtomicBoolean(false);
        DockerExecExecutor executor = new DockerExecExecutor(dockerGateway);
        ExecResult result = executor.execute(
                "cid-inspect-err",
                List.of("/bin/tar", "-m", "-xf", "-"),
                new byte[]{1, 2, 3},
                Duration.ofSeconds(2),
                () -> killed.set(true)
        );

        assertEquals(TerminationReason.EXEC_FAILED, result.terminationReason());
        assertEquals(-1, result.exitCode());
        assertTrue(killed.get());
    }

    @Test
    void failsClosedWhenExecStateIsUnknownAfterWindowsNamedPipeEof() {
        when(dockerGateway.createExec("cid-inspect-unknown", "65534:65534", List.of("/bin/tar", "-m", "-xf", "-"), true))
                .thenReturn("exec-inspect-unknown");
        doAnswer(inv -> {
            @SuppressWarnings("unchecked")
            ResultCallback<Frame> callback = inv.getArgument(2);
            callback.onError(new IOException("The pipe has been ended"));
            return null;
        }).when(dockerGateway).startExec(eq("exec-inspect-unknown"), any(), any());

        InspectExecResponse unknownState = mock(InspectExecResponse.class);
        when(unknownState.isRunning()).thenReturn(null);
        when(dockerGateway.inspectExec("exec-inspect-unknown")).thenReturn(unknownState);

        AtomicBoolean killed = new AtomicBoolean(false);
        DockerExecExecutor executor = new DockerExecExecutor(dockerGateway);
        ExecResult result = executor.execute(
                "cid-inspect-unknown",
                List.of("/bin/tar", "-m", "-xf", "-"),
                new byte[]{1, 2, 3},
                Duration.ofSeconds(2),
                () -> killed.set(true)
        );

        assertEquals(TerminationReason.EXEC_FAILED, result.terminationReason());
        assertEquals(-1, result.exitCode());
        assertTrue(killed.get());
    }

    @Test
    void abortsPartialStdinAndInvokesKillOnGenuineTransportFailureWithoutInspecting() {
        byte[] payload = new byte[1024];
        AtomicBoolean killed = new AtomicBoolean(false);
        AtomicReference<InputStream> capturedStdin = new AtomicReference<>();

        when(dockerGateway.createExec("cid-2", "65534:65534", List.of("/bin/tar", "-m", "-xf", "-"), true))
                .thenReturn("exec-2");
        doAnswer(inv -> {
            InputStream stdin = inv.getArgument(1);
            capturedStdin.set(stdin);
            @SuppressWarnings("unchecked")
            ResultCallback<Frame> callback = inv.getArgument(2);
            assertEquals(payload[0] & 0xFF, stdin.read());
            callback.onError(new IOException("broken pipe during partial write"));
            return null;
        }).when(dockerGateway).startExec(eq("exec-2"), any(), any());

        DockerExecExecutor executor = new DockerExecExecutor(dockerGateway);
        ExecResult result = executor.execute(
                "cid-2",
                List.of("/bin/tar", "-m", "-xf", "-"),
                payload,
                Duration.ofSeconds(2),
                () -> killed.set(true)
        );

        assertEquals(TerminationReason.EXEC_FAILED, result.terminationReason());
        assertEquals(-1, result.exitCode());
        assertTrue(killed.get());
        verify(dockerGateway, never()).inspectExec("exec-2");
        IOException abortedEx = org.junit.jupiter.api.Assertions.assertThrows(
                IOException.class,
                () -> capturedStdin.get().read()
        );
        assertEquals("Stdin delivery aborted", abortedEx.getMessage());
    }

    @Test
    void closesStdinAndCallbackAndEscalatesKillOnTimeout() {
        byte[] payload = "blocked-stdin".getBytes(StandardCharsets.UTF_8);
        AtomicBoolean killed = new AtomicBoolean(false);
        AtomicBoolean callbackClosed = new AtomicBoolean(false);
        AtomicReference<InputStream> capturedStdin = new AtomicReference<>();

        when(dockerGateway.createExec("cid-3", "65534:65534", List.of("/bin/tar", "-m", "-xf", "-"), true))
                .thenReturn("exec-3");
        doAnswer(inv -> {
            capturedStdin.set(inv.getArgument(1));
            @SuppressWarnings("unchecked")
            ResultCallback<Frame> callback = inv.getArgument(2);
            callback.onStart((Closeable) () -> callbackClosed.set(true));
            return null;
        }).when(dockerGateway).startExec(eq("exec-3"), any(), any());

        DockerExecExecutor executor = new DockerExecExecutor(dockerGateway);
        ExecResult result = executor.execute(
                "cid-3",
                List.of("/bin/tar", "-m", "-xf", "-"),
                payload,
                Duration.ofMillis(80),
                () -> killed.set(true)
        );

        assertEquals(TerminationReason.TIMED_OUT, result.terminationReason());
        assertEquals(-1, result.exitCode());
        assertTrue(killed.get());
        assertTrue(callbackClosed.get());
        IOException abortedEx = org.junit.jupiter.api.Assertions.assertThrows(
                IOException.class,
                () -> capturedStdin.get().read()
        );
        assertEquals("Stdin delivery aborted", abortedEx.getMessage());
    }

    @Test
    void handlesStartExecRuntimeFailureAndStillRunsKillWithoutBlocking() {
        AtomicBoolean killed = new AtomicBoolean(false);
        when(dockerGateway.createExec("cid-4", "65534:65534", List.of("/bin/tar", "-m", "-xf", "-"), true))
                .thenReturn("exec-4");
        doAnswer(inv -> {
            throw new IllegalStateException("transport write failed");
        }).when(dockerGateway).startExec(eq("exec-4"), any(), any());

        DockerExecExecutor executor = new DockerExecExecutor(dockerGateway);
        ExecResult result = executor.execute(
                "cid-4",
                List.of("/bin/tar", "-m", "-xf", "-"),
                new byte[]{1, 2, 3},
                Duration.ofSeconds(2),
                () -> killed.set(true)
        );

        assertEquals(TerminationReason.EXEC_FAILED, result.terminationReason());
        assertEquals(-1, result.exitCode());
        assertTrue(killed.get());
    }

    @Test
    void handlesInterruptedAwaitWithoutBlockingCleanup() {
        AtomicBoolean killed = new AtomicBoolean(false);
        AtomicBoolean callbackClosed = new AtomicBoolean(false);
        AtomicReference<InputStream> capturedStdin = new AtomicReference<>();

        when(dockerGateway.createExec("cid-5", "65534:65534", List.of("/bin/tar", "-m", "-xf", "-"), true))
                .thenReturn("exec-5");
        doAnswer(inv -> {
            capturedStdin.set(inv.getArgument(1));
            @SuppressWarnings("unchecked")
            ResultCallback<Frame> callback = inv.getArgument(2);
            callback.onStart((Closeable) () -> callbackClosed.set(true));
            Thread.currentThread().interrupt();
            return null;
        }).when(dockerGateway).startExec(eq("exec-5"), any(), any());

        try {
            DockerExecExecutor executor = new DockerExecExecutor(dockerGateway);
            ExecResult result = executor.execute(
                    "cid-5",
                    List.of("/bin/tar", "-m", "-xf", "-"),
                    new byte[]{1, 2, 3},
                    Duration.ofSeconds(5),
                    () -> killed.set(true)
            );

            assertEquals(TerminationReason.EXEC_FAILED, result.terminationReason());
            assertTrue(Thread.currentThread().isInterrupted());
            assertTrue(killed.get());
            assertTrue(callbackClosed.get());
            IOException abortedEx = org.junit.jupiter.api.Assertions.assertThrows(
                    IOException.class,
                    () -> capturedStdin.get().read()
            );
            assertEquals("Stdin delivery aborted", abortedEx.getMessage());
        } finally {
            Thread.interrupted();
        }
    }

    @Test
    void abortsOnOutputLimitExceededEvenIfCallbackNeverCompletesOrEndsWithPipeEof() {
        byte[] floodChunk = new byte[70_000];
        AtomicBoolean killed = new AtomicBoolean(false);
        AtomicBoolean callbackClosed = new AtomicBoolean(false);
        AtomicReference<InputStream> capturedStdin = new AtomicReference<>();

        when(dockerGateway.createExec("cid-6", "65534:65534", List.of("/bin/tar", "-m", "-xf", "-"), true))
                .thenReturn("exec-6");
        doAnswer(inv -> {
            capturedStdin.set(inv.getArgument(1));
            @SuppressWarnings("unchecked")
            ResultCallback<Frame> callback = inv.getArgument(2);
            callback.onStart((Closeable) () -> callbackClosed.set(true));
            for (int i = 0; i < 4; i++) {
                callback.onNext(new Frame(StreamType.STDOUT, floodChunk));
            }
            callback.onError(new IOException("The pipe has been ended"));
            return null;
        }).when(dockerGateway).startExec(eq("exec-6"), any(), any());

        DockerExecExecutor executor = new DockerExecExecutor(dockerGateway);
        ExecResult result = executor.execute(
                "cid-6",
                List.of("/bin/tar", "-m", "-xf", "-"),
                new byte[]{1, 2, 3},
                Duration.ofSeconds(2),
                () -> killed.set(true)
        );

        assertEquals(TerminationReason.OUTPUT_LIMIT_EXCEEDED, result.terminationReason());
        assertEquals(-1, result.exitCode());
        assertTrue(killed.get());
        assertTrue(callbackClosed.get());
        verify(dockerGateway, never()).inspectExec("exec-6");
        IOException abortedEx = org.junit.jupiter.api.Assertions.assertThrows(
                IOException.class,
                () -> capturedStdin.get().read()
        );
        assertEquals("Stdin delivery aborted", abortedEx.getMessage());
    }

    @Test
    void forwardsExplicitWorkingDirectoryWhenProvided() {
        when(dockerGateway.createExec("cid-wd", "65534:65534", "/workspace/out", List.of("java", "Main"), false))
                .thenReturn("exec-wd");
        doAnswer(inv -> {
            @SuppressWarnings("unchecked")
            ResultCallback<Frame> callback = inv.getArgument(2);
            callback.onNext(new Frame(StreamType.STDOUT, "ok\n".getBytes(StandardCharsets.UTF_8)));
            callback.onComplete();
            return null;
        }).when(dockerGateway).startExec(eq("exec-wd"), any(), any());

        InspectExecResponse inspect = finishedInspect(0L);
        when(dockerGateway.inspectExec("exec-wd")).thenReturn(inspect);

        DockerExecExecutor executor = new DockerExecExecutor(dockerGateway);
        ExecResult result = executor.execute(
                "cid-wd",
                List.of("java", "Main"),
                "/workspace/out",
                null,
                Duration.ofSeconds(2),
                () -> {}
        );

        assertEquals(TerminationReason.COMPLETED, result.terminationReason());
        assertEquals(0, result.exitCode());
        assertEquals("ok\n", result.stdoutExcerpt());
        verify(dockerGateway).createExec("cid-wd", "65534:65534", "/workspace/out", List.of("java", "Main"), false);
    }

    @Test
    void rejectsSubMillisecondTimeoutWithoutCallingCreateExec() {
        AtomicBoolean killed = new AtomicBoolean(false);
        DockerExecExecutor executor = new DockerExecExecutor(dockerGateway);

        ExecResult result = executor.execute(
                "cid-subms",
                List.of("java", "Main"),
                null,
                null,
                Duration.ofNanos(500_000L),
                () -> killed.set(true)
        );

        assertEquals(TerminationReason.TIMED_OUT, result.terminationReason());
        assertEquals(-1, result.exitCode());
        assertTrue(killed.get());
        verify(dockerGateway, never()).createExec(any(), any(), any(), anyBoolean());
        verify(dockerGateway, never()).createExec(any(), any(), any(), any(), anyBoolean());
        verify(dockerGateway, never()).startExec(any(), any(), any());
    }

    @Test
    void countsCreateExecLatencyAgainstOperationTimeoutAndAbortsBeforeStartExec() {
        AtomicLong monotonicNanos = new AtomicLong(1_000_000_000L);
        AtomicBoolean killed = new AtomicBoolean(false);

        when(dockerGateway.createExec("cid-lat-create", "65534:65534", List.of("java", "Main"), false))
                .thenAnswer(inv -> {
                    monotonicNanos.addAndGet(Duration.ofMillis(2_000).toNanos());
                    return "exec-lat-create";
                });

        DockerExecExecutor executor = new DockerExecExecutor(dockerGateway, monotonicNanos::get);
        ExecResult result = executor.execute(
                "cid-lat-create",
                List.of("java", "Main"),
                null,
                null,
                Duration.ofSeconds(2),
                () -> killed.set(true)
        );

        assertEquals(TerminationReason.TIMED_OUT, result.terminationReason());
        assertTrue(killed.get());
        verify(dockerGateway, never()).startExec(any(), any(), any());
    }

    @Test
    void countsStartExecLatencyAgainstOperationTimeoutBeforeWaiting() {
        AtomicLong monotonicNanos = new AtomicLong(1_000_000_000L);
        AtomicBoolean killed = new AtomicBoolean(false);
        AtomicBoolean callbackClosed = new AtomicBoolean(false);

        when(dockerGateway.createExec("cid-lat-start", "65534:65534", List.of("java", "Main"), false))
                .thenAnswer(inv -> {
                    monotonicNanos.addAndGet(Duration.ofMillis(400).toNanos());
                    return "exec-lat-start";
                });
        doAnswer(inv -> {
            @SuppressWarnings("unchecked")
            ResultCallback<Frame> callback = inv.getArgument(2);
            callback.onStart((Closeable) () -> callbackClosed.set(true));
            monotonicNanos.addAndGet(Duration.ofMillis(1_600).toNanos());
            return null;
        }).when(dockerGateway).startExec(eq("exec-lat-start"), any(), any());

        DockerExecExecutor executor = new DockerExecExecutor(dockerGateway, monotonicNanos::get);
        ExecResult result = executor.execute(
                "cid-lat-start",
                List.of("java", "Main"),
                null,
                null,
                Duration.ofSeconds(2),
                () -> killed.set(true)
        );

        assertEquals(TerminationReason.TIMED_OUT, result.terminationReason());
        assertTrue(killed.get());
        assertTrue(callbackClosed.get());
    }

    @Test
    void doesNotAttachStdinForEmptyByteArray() {
        when(dockerGateway.createExec("cid-empty-stdin", "65534:65534", List.of("java", "Main"), false))
                .thenReturn("exec-empty-stdin");
        doAnswer(inv -> {
            @SuppressWarnings("unchecked")
            ResultCallback<Frame> callback = inv.getArgument(2);
            callback.onComplete();
            return null;
        }).when(dockerGateway).startExec(eq("exec-empty-stdin"), any(), any());
        InspectExecResponse inspect = finishedInspect(0L);
        when(dockerGateway.inspectExec("exec-empty-stdin")).thenReturn(inspect);

        DockerExecExecutor executor = new DockerExecExecutor(dockerGateway);
        ExecResult result = executor.execute(
                "cid-empty-stdin",
                List.of("java", "Main"),
                new byte[0],
                Duration.ofSeconds(2),
                JobDeadline.startNow(),
                () -> {}
        );

        assertEquals(TerminationReason.COMPLETED, result.terminationReason());
        verify(dockerGateway).createExec("cid-empty-stdin", "65534:65534", List.of("java", "Main"), false);
    }

    @Test
    void boundsSlowInspectExecAndPollWaitToRemainingExecutionCutoff() {
        AtomicLong clock = new AtomicLong(10_000_000_000L);
        JobDeadline nearExecCutoff = JobDeadline.startWith(clock::get, Duration.ofSeconds(40), Duration.ofSeconds(45));
        // Advance to 39.94s -> only 60ms execution budget remains (preserving the full 5s cleanup reserve!).
        clock.addAndGet(Duration.ofSeconds(39).plusMillis(940).toNanos());

        when(dockerGateway.createExec("cid-near-abs", "65534:65534", List.of("java", "Main"), false))
                .thenReturn("exec-near-abs");
        doAnswer(inv -> {
            @SuppressWarnings("unchecked")
            ResultCallback<Frame> callback = inv.getArgument(2);
            callback.onNext(new Frame(StreamType.STDOUT, "ok\n".getBytes(StandardCharsets.UTF_8)));
            callback.onComplete();
            return null;
        }).when(dockerGateway).startExec(eq("exec-near-abs"), any(), any());

        when(dockerGateway.inspectExec("exec-near-abs")).thenAnswer(inv -> {
            try {
                Thread.sleep(2_000);
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            }
            return finishedInspect(0L);
        });

        AtomicBoolean killed = new AtomicBoolean(false);
        DockerExecExecutor executor = new DockerExecExecutor(dockerGateway, clock::get);
        long startWall = System.nanoTime();
        ExecResult result = executor.execute(
                "cid-near-abs",
                List.of("java", "Main"),
                null,
                Duration.ofSeconds(2),
                nearExecCutoff,
                () -> killed.set(true)
        );
        long elapsedMs = Duration.ofNanos(System.nanoTime() - startWall).toMillis();

        assertEquals(TerminationReason.EXEC_FAILED, result.terminationReason());
        assertTrue(killed.get());
        assertTrue(elapsedMs < 400L, "Slow inspectExec must stay within ~60ms remaining execution cutoff, took " + elapsedMs + " ms");
        assertTrue(nearExecCutoff.remainingAbsoluteBudget().compareTo(Duration.ofSeconds(4)) > 0,
                "5s cleanup reserve must remain preserved");
    }

    @Test
    void enforces40SecondExecutionCutoffLocallyEvenWhenCallerPassesUncappedTimeout() {
        AtomicLong clock = new AtomicLong(15_000_000_000L);
        JobDeadline deadline = JobDeadline.startWith(clock::get, Duration.ofSeconds(40), Duration.ofSeconds(45));

        // 1. Exactly at 40.00s cutoff (full 5s cleanup reserve remains) -> immediate TIMED_OUT without createExec!
        clock.addAndGet(Duration.ofSeconds(40).toNanos());
        AtomicBoolean killedAtCutoff = new AtomicBoolean(false);
        DockerExecExecutor executor = new DockerExecExecutor(dockerGateway, clock::get);
        ExecResult atCutoff = executor.execute(
                "cid-cutoff-exact",
                List.of("java", "Main"),
                null,
                Duration.ofSeconds(10),
                deadline,
                () -> killedAtCutoff.set(true)
        );
        assertEquals(TerminationReason.TIMED_OUT, atCutoff.terminationReason());
        assertTrue(killedAtCutoff.get());
        verify(dockerGateway, never()).createExec(eq("cid-cutoff-exact"), any(), any(), anyBoolean());

        // 2. At 39.85s (150ms execution budget remains) with uncapped 10s requested timeout -> clamped to ~150ms!
        AtomicLong clock2 = new AtomicLong(25_000_000_000L);
        JobDeadline deadline2 = JobDeadline.startWith(clock2::get, Duration.ofSeconds(40), Duration.ofSeconds(45));
        clock2.addAndGet(Duration.ofSeconds(39).plusMillis(850).toNanos());

        when(dockerGateway.createExec("cid-clamp-local", "65534:65534", List.of("java", "Main"), false))
                .thenReturn("exec-clamp-local");
        doAnswer(inv -> {
            @SuppressWarnings("unchecked")
            ResultCallback<Frame> callback = inv.getArgument(2);
            callback.onStart(() -> {});
            return null;
        }).when(dockerGateway).startExec(eq("exec-clamp-local"), any(), any());

        AtomicBoolean killedClamped = new AtomicBoolean(false);
        DockerExecExecutor executor2 = new DockerExecExecutor(dockerGateway, clock2::get);
        long startWall = System.nanoTime();
        ExecResult clamped = executor2.execute(
                "cid-clamp-local",
                List.of("java", "Main"),
                null,
                Duration.ofSeconds(10),
                deadline2,
                () -> killedClamped.set(true)
        );
        long elapsedMs = Duration.ofNanos(System.nanoTime() - startWall).toMillis();

        assertEquals(TerminationReason.TIMED_OUT, clamped.terminationReason());
        assertTrue(killedClamped.get());
        assertTrue(elapsedMs < 600L, "Uncapped 10s timeout must be clamped locally to ~150ms before 40s cutoff, took " + elapsedMs + " ms");
    }

    @Test
    void boundsAwaitOutputLimitKillWaitToRemainingJobDeadlineInsteadOfWaiting5Seconds() {
        AtomicLong clock = new AtomicLong(20_000_000_000L);
        JobDeadline nearHardDeadline = JobDeadline.startWith(clock::get, Duration.ofSeconds(40), Duration.ofSeconds(45));
        // Start inside execution cutoff (39.90s), then advance to 44.95s when stream floods -> 50ms left before 45s hard deadline.
        clock.addAndGet(Duration.ofSeconds(39).plusMillis(900).toNanos());

        byte[] floodChunk = new byte[70_000];
        AtomicBoolean killStarted = new AtomicBoolean(false);
        when(dockerGateway.createExec("cid-ole-abs", "65534:65534", List.of("java", "Main"), false))
                .thenReturn("exec-ole-abs");
        doAnswer(inv -> {
            clock.addAndGet(Duration.ofSeconds(5).plusMillis(50).toNanos());
            @SuppressWarnings("unchecked")
            ResultCallback<Frame> callback = inv.getArgument(2);
            callback.onStart(() -> {});
            for (int i = 0; i < 4; i++) {
                callback.onNext(new Frame(StreamType.STDOUT, floodChunk));
            }
            callback.onComplete();
            return null;
        }).when(dockerGateway).startExec(eq("exec-ole-abs"), any(), any());

        DockerExecExecutor executor = new DockerExecExecutor(dockerGateway, clock::get);
        long startWall = System.nanoTime();
        ExecResult result = executor.execute(
                "cid-ole-abs",
                List.of("java", "Main"),
                null,
                Duration.ofSeconds(2),
                nearHardDeadline,
                () -> {
                    killStarted.set(true);
                    try {
                        Thread.sleep(3_000);
                    } catch (InterruptedException ignored) {
                        Thread.currentThread().interrupt();
                    }
                }
        );
        long elapsedMs = Duration.ofNanos(System.nanoTime() - startWall).toMillis();

        assertEquals(TerminationReason.OUTPUT_LIMIT_EXCEEDED, result.terminationReason());
        assertTrue(killStarted.get());
        assertTrue(elapsedMs < 500L, "Output-limit kill wait must stay within ~50ms remaining budget, not wait 3-5s; took " + elapsedMs + " ms");
    }

    @Test
    void skipsSleepInAwaitAndSnapshotWhenRemainingAbsoluteBudgetIsZero() {
        AtomicLong clock = new AtomicLong(30_000_000_000L);
        JobDeadline expiredAbsolute = JobDeadline.startWith(clock::get, Duration.ofSeconds(40), Duration.ofSeconds(45));
        clock.addAndGet(Duration.ofSeconds(45).toNanos());

        try (BoundedOutputCollector collector = new BoundedOutputCollector(() -> {})) {
            collector.acceptStdout("partial\n".getBytes(StandardCharsets.UTF_8));
            long startWall = System.nanoTime();
            BoundedOutputCollector.Snapshot snap = collector.awaitAndSnapshot(250, expiredAbsolute);
            long elapsedMs = Duration.ofNanos(System.nanoTime() - startWall).toMillis();

            assertTrue(elapsedMs < 100L, "Expired deadline must not sleep 50ms+ in awaitAndSnapshot: " + elapsedMs);
            assertEquals(8L, snap.rawStdoutBytes());
        }
    }

    @Test
    void executeAsUserForwardsExplicitStagingUidGidToDockerGateway() {
        when(dockerGateway.createExec("cid-stage-user", "65533:65533", List.of("/bin/rm", "-f", "/sandbox-io/in"), false))
                .thenReturn("exec-stage-user");
        doAnswer(inv -> {
            @SuppressWarnings("unchecked")
            ResultCallback<Frame> callback = inv.getArgument(2);
            callback.onStart(() -> {});
            callback.onComplete();
            return null;
        }).when(dockerGateway).startExec(eq("exec-stage-user"), any(), any());
        InspectExecResponse inspect = finishedInspect(0L);
        when(dockerGateway.inspectExec("exec-stage-user")).thenReturn(inspect);

        DockerExecExecutor executor = new DockerExecExecutor(dockerGateway);
        ExecResult res = executor.executeAsUser(
                "cid-stage-user",
                DockerExecExecutor.TRUSTED_STAGING_USER,
                List.of("/bin/rm", "-f", "/sandbox-io/in"),
                null,
                null,
                Duration.ofSeconds(2),
                JobDeadline.startNow(),
                () -> {}
        );

        assertEquals(TerminationReason.COMPLETED, res.terminationReason());
        assertEquals(0, res.exitCode());
        verify(dockerGateway).createExec("cid-stage-user", "65533:65533", List.of("/bin/rm", "-f", "/sandbox-io/in"), false);
    }

    @Test
    void capturesFull20KbComparisonStdoutIndependentlyOf16KbExcerptAndTracksKillReasons() {
        String full20Kb = "Z".repeat(20_480) + "\n";
        byte[] payloadBytes = full20Kb.getBytes(StandardCharsets.UTF_8);

        when(dockerGateway.createExec("cid-comp-20kb", "65534:65534", "/workspace/out", List.of("java", "Main"), false))
                .thenReturn("exec-comp-20kb");
        doAnswer(inv -> {
            @SuppressWarnings("unchecked")
            ResultCallback<Frame> callback = inv.getArgument(2);
            callback.onStart(() -> {});
            callback.onNext(new Frame(StreamType.STDOUT, payloadBytes));
            callback.onComplete();
            return null;
        }).when(dockerGateway).startExec(eq("exec-comp-20kb"), any(), any());
        InspectExecResponse compInspect = finishedInspect(0L);
        when(dockerGateway.inspectExec("exec-comp-20kb")).thenReturn(compInspect);

        DockerExecExecutor executor = new DockerExecExecutor(dockerGateway);
        ExecResult res = executor.executeWithComparisonCapture(
                "cid-comp-20kb",
                List.of("java", "Main"),
                "/workspace/out",
                null,
                Duration.ofSeconds(2),
                JobDeadline.startNow(),
                () -> {}
        );

        assertEquals(TerminationReason.COMPLETED, res.terminationReason());
        assertEquals(WorkerKillReason.NONE, res.workerKillReason());
        assertTrue(res.outputDiagnosticsStatus().diagnosticExcerptTruncated());
        assertEquals(false, res.outputDiagnosticsStatus().rawOutputLimitExceeded());
        assertEquals(false, res.outputDiagnosticsStatus().comparisonDataIncomplete());
        assertEquals(full20Kb, res.transientComparisonStdout());
        assertTrue(res.stdoutExcerpt().getBytes(StandardCharsets.UTF_8).length <= BoundedOutputCollector.MAX_COMBINED_PERSISTED_BYTES);
    }

    @Test
    void doesNotEmitResultCallbackTemplateErrorLogOnExpectedWindowsNamedPipeEofWhileStillLoggingGenuineErrors() {
        ch.qos.logback.classic.Logger templateLogger =
                (ch.qos.logback.classic.Logger) org.slf4j.LoggerFactory.getLogger(com.github.dockerjava.api.async.ResultCallbackTemplate.class);
        ch.qos.logback.core.read.ListAppender<ch.qos.logback.classic.spi.ILoggingEvent> appender = new ch.qos.logback.core.read.ListAppender<>();
        appender.start();
        templateLogger.addAppender(appender);
        try {
            when(dockerGateway.createExec("cid-pipe-quiet", "65534:65534", List.of("java", "Main"), false))
                    .thenReturn("exec-pipe-quiet");
            doAnswer(inv -> {
                @SuppressWarnings("unchecked")
                ResultCallback<Frame> callback = inv.getArgument(2);
                callback.onStart(() -> {});
                callback.onNext(new Frame(StreamType.STDOUT, "ok\n".getBytes(StandardCharsets.UTF_8)));
                callback.onError(new IOException(new IOException("The pipe has been ended")));
                return null;
            }).when(dockerGateway).startExec(eq("exec-pipe-quiet"), any(), any());
            InspectExecResponse okInspect = finishedInspect(0L);
            when(dockerGateway.inspectExec("exec-pipe-quiet")).thenReturn(okInspect);

            DockerExecExecutor executor = new DockerExecExecutor(dockerGateway);
            ExecResult okRes = executor.execute(
                    "cid-pipe-quiet",
                    List.of("java", "Main"),
                    null,
                    Duration.ofSeconds(2),
                    () -> {}
            );
            assertEquals(TerminationReason.COMPLETED, okRes.terminationReason());
            assertEquals(0, okRes.exitCode());
            assertEquals("ok\n", okRes.stdoutExcerpt());
            assertEquals(0L, appender.list.stream()
                    .filter(e -> e.getLevel() == ch.qos.logback.classic.Level.ERROR)
                    .count());

            // Genuine Docker transport failures MUST still call super.onError and fail closed
            when(dockerGateway.createExec("cid-real-err", "65534:65534", List.of("java", "Main"), false))
                    .thenReturn("exec-real-err");
            doAnswer(inv -> {
                @SuppressWarnings("unchecked")
                ResultCallback<Frame> callback = inv.getArgument(2);
                callback.onStart(() -> {});
                callback.onError(new IOException("connection reset by peer"));
                return null;
            }).when(dockerGateway).startExec(eq("exec-real-err"), any(), any());

            AtomicBoolean killed = new AtomicBoolean(false);
            ExecResult failRes = executor.execute(
                    "cid-real-err",
                    List.of("java", "Main"),
                    null,
                    Duration.ofSeconds(2),
                    () -> killed.set(true)
            );
            assertEquals(TerminationReason.EXEC_FAILED, failRes.terminationReason());
            assertEquals(-1, failRes.exitCode());
            assertTrue(killed.get());
            verify(dockerGateway, never()).inspectExec("exec-real-err");
            assertEquals(1L, appender.list.stream()
                    .filter(e -> e.getLevel() == ch.qos.logback.classic.Level.ERROR)
                    .count());
        } finally {
            templateLogger.detachAppender(appender);
        }
    }

    private static InspectExecResponse finishedInspect(long exitCode) {
        InspectExecResponse inspect = mock(InspectExecResponse.class);
        when(inspect.isRunning()).thenReturn(false);
        when(inspect.getExitCodeLong()).thenReturn(exitCode);
        return inspect;
    }
}
