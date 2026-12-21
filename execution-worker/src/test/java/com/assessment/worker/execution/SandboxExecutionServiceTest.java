package com.assessment.worker.execution;

import com.assessment.worker.docker.DockerGateway;
import com.assessment.worker.docker.DockerLifecycleException;
import com.assessment.worker.docker.DockerLifecycleException.Reason;
import com.assessment.worker.docker.InFlightHttpCallHandle;
import com.assessment.worker.docker.SandboxContainerLifecycle;
import com.assessment.worker.docker.WorkerExecBulkhead;
import com.assessment.worker.execution.ExecResult.TerminationReason;
import com.github.dockerjava.api.command.InspectContainerResponse;
import com.github.dockerjava.api.command.InspectContainerResponse.ContainerState;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class SandboxExecutionServiceTest {

    private static final List<String> EXPECTED_EXEC_CMD = List.of(
            "java",
            "-Xmx128m",
            "-Xms32m",
            "-XX:+UseSerialGC",
            "-XX:ActiveProcessorCount=1",
            "-XX:-UsePerfData",
            "Main"
    );

    @Mock
    private DockerExecExecutor execExecutor;

    @Mock
    private DockerGateway dockerGateway;

    @Mock
    private SandboxStdinStagingService stagingService;

    private SandboxExecutionService newService() {
        return new SandboxExecutionService(execExecutor, dockerGateway, null, stagingService);
    }

    @Test
    void runsMainInWorkspaceOutWithExactJvmFlagsAndCapturesSuccessOutput() {
        when(execExecutor.execute(eq("cid-1"), eq(EXPECTED_EXEC_CMD), eq("/workspace/out"),
                isNull(), eq(Duration.ofSeconds(2)), any(JobDeadline.class), any()))
                .thenReturn(new ExecResult(TerminationReason.COMPLETED, 0, 6, 0, "42\n", "", "42\n"));

        AtomicBoolean killed = new AtomicBoolean(false);
        SandboxExecutionService svc = newService();
        ExecutionResult res = svc.execute("cid-1", JobDeadline.startNow(), () -> killed.set(true));

        assertEquals(ExecutionOutcome.EXECUTION_SUCCESS, res.outcome());
        assertTrue(res.isSuccess());
        assertEquals(0, res.exitCode());
        assertEquals("42\n", res.stdoutExcerpt());
        assertFalse(killed.get());
        verify(execExecutor).execute(eq("cid-1"), eq(EXPECTED_EXEC_CMD), eq("/workspace/out"),
                isNull(), eq(Duration.ofSeconds(2)), any(JobDeadline.class), any());
    }

    @Test
    void returnsRuntimeErrorOnNonZeroExitAndRedactsSensitivePaths() {
        String err = "Exception in thread \"main\" java.lang.ArithmeticException: / by zero\nD:\\secret\\path\n";
        when(execExecutor.execute(eq("cid-2"), eq(EXPECTED_EXEC_CMD), eq("/workspace/out"),
                isNull(), eq(Duration.ofSeconds(2)), any(JobDeadline.class), any()))
                .thenReturn(new ExecResult(TerminationReason.COMPLETED, 42, 0, err.length(), "", err, ""));

        SandboxExecutionService svc = newService();
        ExecutionResult res = svc.execute("cid-2", JobDeadline.startNow(), () -> {});

        assertEquals(ExecutionOutcome.RUNTIME_ERROR, res.outcome());
        assertFalse(res.isSuccess());
        assertEquals(42, res.exitCode());
        assertFalse(res.stderrExcerpt().contains("D:\\secret"));
        assertTrue(res.stderrExcerpt().contains("ArithmeticException"));
    }

    @Test
    void treatsNativeThreadExhaustionAsRuntimeErrorNotMemoryLimitExceeded() {
        String threadErr = "Exception in thread \"main\" java.lang.OutOfMemoryError: unable to create native thread: possibly out of memory or process/resource limits reached\n";
        when(execExecutor.execute(eq("cid-pid"), eq(EXPECTED_EXEC_CMD), eq("/workspace/out"),
                isNull(), eq(Duration.ofSeconds(2)), any(JobDeadline.class), any()))
                .thenReturn(new ExecResult(TerminationReason.COMPLETED, 1, 0, threadErr.length(), "", threadErr, ""));

        SandboxExecutionService svc = newService();
        ExecutionResult res = svc.execute("cid-pid", JobDeadline.startNow(), () -> {});

        assertEquals(ExecutionOutcome.RUNTIME_ERROR, res.outcome());
        assertEquals(1, res.exitCode());
    }

    @Test
    void classifiesReliableJvmHeapOomAsMemoryLimitExceeded() {
        String oomErr = "Exception in thread \"main\" java.lang.OutOfMemoryError: Java heap space\n\tat Main.main(Main.java:3)\n";
        when(execExecutor.execute(eq("cid-oom1"), eq(EXPECTED_EXEC_CMD), eq("/workspace/out"),
                isNull(), eq(Duration.ofSeconds(2)), any(JobDeadline.class), any()))
                .thenReturn(new ExecResult(TerminationReason.COMPLETED, 1, 0, oomErr.length(), "", oomErr, ""));

        SandboxExecutionService svc = newService();
        ExecutionResult res = svc.execute("cid-oom1", JobDeadline.startNow(), () -> {});

        assertEquals(ExecutionOutcome.MEMORY_LIMIT_EXCEEDED, res.outcome());
        assertEquals(1, res.exitCode());
    }

    @Test
    void classifiesSigkill137AsMemoryLimitOnlyWhenContainerOomKilledIsTrue() {
        when(execExecutor.execute(eq("cid-oom137"), eq(EXPECTED_EXEC_CMD), eq("/workspace/out"),
                isNull(), eq(Duration.ofSeconds(2)), any(JobDeadline.class), any()))
                .thenReturn(new ExecResult(TerminationReason.COMPLETED, 137, 0, 0, "", "", ""));

        InspectContainerResponse inspect = mock(InspectContainerResponse.class);
        ContainerState state = mock(ContainerState.class);
        when(state.getOOMKilled()).thenReturn(true);
        when(inspect.getState()).thenReturn(state);
        when(dockerGateway.inspectContainer("cid-oom137")).thenReturn(inspect);

        SandboxExecutionService svc = newService();
        ExecutionResult res = svc.execute("cid-oom137", JobDeadline.startNow(), () -> {});

        assertEquals(ExecutionOutcome.MEMORY_LIMIT_EXCEEDED, res.outcome());
        assertEquals(137, res.exitCode());
    }

    @Test
    void classifiesSigkill137WithOomKilledFalseOrNullAndNoWorkerKillAsRuntimeErrorUnknownResourceFailure() {
        when(execExecutor.execute(eq("cid-kill137-false"), eq(EXPECTED_EXEC_CMD), eq("/workspace/out"),
                isNull(), eq(Duration.ofSeconds(2)), any(JobDeadline.class), any()))
                .thenReturn(new ExecResult(TerminationReason.COMPLETED, 137, 0, 0, "partial\n", "signal-137", ""));
        when(execExecutor.execute(eq("cid-kill137-null"), eq(EXPECTED_EXEC_CMD), eq("/workspace/out"),
                isNull(), eq(Duration.ofSeconds(2)), any(JobDeadline.class), any()))
                .thenReturn(new ExecResult(TerminationReason.COMPLETED, 137, 0, 0, "", "signal-unknown", ""));

        InspectContainerResponse inspectFalse = mock(InspectContainerResponse.class);
        ContainerState stateFalse = mock(ContainerState.class);
        when(stateFalse.getOOMKilled()).thenReturn(false);
        when(inspectFalse.getState()).thenReturn(stateFalse);
        when(dockerGateway.inspectContainer("cid-kill137-false")).thenReturn(inspectFalse);

        InspectContainerResponse inspectNullField = mock(InspectContainerResponse.class);
        ContainerState stateNull = mock(ContainerState.class);
        when(stateNull.getOOMKilled()).thenReturn(null);
        when(inspectNullField.getState()).thenReturn(stateNull);
        when(dockerGateway.inspectContainer("cid-kill137-null")).thenReturn(inspectNullField);

        AtomicBoolean killed = new AtomicBoolean(false);
        SandboxExecutionService svc = newService();

        ExecutionResult resFalse = svc.execute("cid-kill137-false", JobDeadline.startNow(), () -> killed.set(true));
        assertEquals(ExecutionOutcome.RUNTIME_ERROR, resFalse.outcome());
        assertEquals(MemoryClassificationReason.UNKNOWN_RESOURCE_FAILURE, resFalse.memoryClassificationReason());
        assertEquals(137, resFalse.exitCode());
        assertFalse(killed.get());

        ExecutionResult resNull = svc.execute("cid-kill137-null", JobDeadline.startNow(), () -> killed.set(true));
        assertEquals(ExecutionOutcome.RUNTIME_ERROR, resNull.outcome());
        assertEquals(MemoryClassificationReason.UNKNOWN_RESOURCE_FAILURE, resNull.memoryClassificationReason());
        assertEquals(137, resNull.exitCode());
        assertFalse(killed.get());
    }

    @Test
    void returnsTimeLimitExceededAndOutputLimitExceededAndSystemErrorDistinctly() {
        when(execExecutor.execute(eq("cid-tle"), eq(EXPECTED_EXEC_CMD), eq("/workspace/out"),
                isNull(), eq(Duration.ofSeconds(2)), any(JobDeadline.class), any()))
                .thenReturn(new ExecResult(TerminationReason.TIMED_OUT, -1, 12, 0, "loop", "", ""));
        when(execExecutor.execute(eq("cid-ole"), eq(EXPECTED_EXEC_CMD), eq("/workspace/out"),
                isNull(), eq(Duration.ofSeconds(2)), any(JobDeadline.class), any()))
                .thenReturn(new ExecResult(TerminationReason.OUTPUT_LIMIT_EXCEEDED, -1, 270_000, 0, "x", "", ""));
        when(execExecutor.execute(eq("cid-sys"), eq(EXPECTED_EXEC_CMD), eq("/workspace/out"),
                isNull(), eq(Duration.ofSeconds(2)), any(JobDeadline.class), any()))
                .thenReturn(new ExecResult(TerminationReason.EXEC_FAILED, -1, 0, 20, "", "docker pipe broke", ""));

        SandboxExecutionService svc = newService();

        ExecutionResult tle = svc.execute("cid-tle", JobDeadline.startNow(), () -> {});
        assertEquals(ExecutionOutcome.TIME_LIMIT_EXCEEDED, tle.outcome());
        assertEquals("loop", tle.stdoutExcerpt());

        ExecutionResult ole = svc.execute("cid-ole", JobDeadline.startNow(), () -> {});
        assertEquals(ExecutionOutcome.OUTPUT_LIMIT_EXCEEDED, ole.outcome());
        assertTrue(ole.outputTruncated());
        assertEquals(270_000L, ole.totalRawBytes());

        ExecutionResult sys = svc.execute("cid-sys", JobDeadline.startNow(), () -> {});
        assertEquals(ExecutionOutcome.SYSTEM_ERROR, sys.outcome());
        assertFalse(sys.stderrExcerpt().contains("docker"));
        assertFalse(sys.statusMessage().contains("docker"));
    }

    @Test
    void capsTimeoutToRemainingJobDeadlineAndSkipsExecWhenCutoffReached() {
        AtomicLong clock = new AtomicLong(5_000_000_000L);
        JobDeadline deadline = JobDeadline.startWith(
                clock::get,
                Duration.ofSeconds(40),
                Duration.ofSeconds(45)
        );
        clock.addAndGet(Duration.ofSeconds(39).plusMillis(400).toNanos());

        when(execExecutor.execute(eq("cid-cap"), eq(EXPECTED_EXEC_CMD), eq("/workspace/out"),
                isNull(), eq(Duration.ofMillis(600)), eq(deadline), any()))
                .thenReturn(new ExecResult(TerminationReason.TIMED_OUT, -1, 0, 0, "", "", ""));

        SandboxExecutionService svc = newService();
        ExecutionResult capped = svc.execute("cid-cap", deadline, () -> {});
        assertEquals(ExecutionOutcome.TIME_LIMIT_EXCEEDED, capped.outcome());
        verify(execExecutor).execute(eq("cid-cap"), eq(EXPECTED_EXEC_CMD), eq("/workspace/out"),
                isNull(), eq(Duration.ofMillis(600)), eq(deadline), any());

        clock.addAndGet(Duration.ofMillis(700).toNanos());
        AtomicBoolean killed = new AtomicBoolean(false);
        ExecutionResult expired = svc.execute("cid-expired", deadline, () -> killed.set(true));
        assertEquals(ExecutionOutcome.TIME_LIMIT_EXCEEDED, expired.outcome());
        assertTrue(killed.get());
        verify(execExecutor, never()).execute(eq("cid-expired"), any(), any(), any(), any(), any(JobDeadline.class), any());
    }

    @Test
    void singleSharedDeadlineSpansWorkspaceCompileClassCheckAndRepeatedExecutionsWithoutResettingCutoff() {
        AtomicLong clock = new AtomicLong(10_000_000_000L);
        JobDeadline sharedDeadline = JobDeadline.startWith(
                clock::get,
                Duration.ofSeconds(40),
                Duration.ofSeconds(45)
        );

        // Workspace setup consumes 10s (6 steps: first advances 10s, rest 0s)
        when(execExecutor.execute(eq("cid-shared"), eq(List.of("/bin/mkdir", "-p", "/workspace/src", "/workspace/out")),
                isNull(), eq(Duration.ofSeconds(5)), eq(sharedDeadline), any()))
                .thenAnswer(inv -> {
                    clock.addAndGet(Duration.ofSeconds(10).toNanos());
                    return new ExecResult(TerminationReason.COMPLETED, 0, 0, 0, "", "", "");
                });
        when(execExecutor.execute(eq("cid-shared"), eq(List.of("/bin/tar", "-m", "-xf", "-", "-C", "/workspace/src")),
                any(), eq(Duration.ofSeconds(5)), eq(sharedDeadline), any()))
                .thenReturn(new ExecResult(TerminationReason.COMPLETED, 0, 0, 0, "", "", ""));
        when(execExecutor.execute(eq("cid-shared"), eq(List.of("/bin/chmod", "0444", "/workspace/src/Main.java")),
                isNull(), eq(Duration.ofSeconds(5)), eq(sharedDeadline), any()))
                .thenReturn(new ExecResult(TerminationReason.COMPLETED, 0, 0, 0, "", "", ""));
        when(execExecutor.execute(eq("cid-shared"), eq(List.of("/bin/chmod", "0555", "/workspace/src")),
                isNull(), eq(Duration.ofSeconds(5)), eq(sharedDeadline), any()))
                .thenReturn(new ExecResult(TerminationReason.COMPLETED, 0, 0, 0, "", "", ""));
        when(execExecutor.execute(eq("cid-shared"), eq(List.of("/bin/chmod", "0755", "/workspace/out")),
                isNull(), eq(Duration.ofSeconds(5)), eq(sharedDeadline), any()))
                .thenReturn(new ExecResult(TerminationReason.COMPLETED, 0, 0, 0, "", "", ""));
        when(execExecutor.execute(eq("cid-shared"),
                eq(List.of("/usr/bin/stat", "-c", "%n:%u:%g:%a", "/workspace/src", "/workspace/out", "/workspace/src/Main.java")),
                isNull(), eq(Duration.ofSeconds(5)), eq(sharedDeadline), any()))
                .thenReturn(new ExecResult(TerminationReason.COMPLETED, 0, 0, 0,
                        "/workspace/src:65534:65534:555\n/workspace/out:65534:65534:755\n/workspace/src/Main.java:65534:65534:444\n",
                        "", ""));

        // Compilation consumes 27s (3s remaining before 40s cutoff), class verification consumes 1.5s (1.5s remaining!)
        when(execExecutor.execute(eq("cid-shared"),
                eq(List.of("javac", "-proc:none", "-d", "/workspace/out", "/workspace/src/Main.java")),
                isNull(), eq(Duration.ofSeconds(10)), eq(sharedDeadline), any()))
                .thenAnswer(inv -> {
                    clock.addAndGet(Duration.ofSeconds(27).toNanos());
                    return new ExecResult(TerminationReason.COMPLETED, 0, 0, 0, "", "", "");
                });
        when(execExecutor.execute(eq("cid-shared"),
                eq(List.of("/usr/bin/find", "/workspace", "-maxdepth", "6", "-type", "f", "-name", "*.class")),
                isNull(), eq(Duration.ofSeconds(3)), eq(sharedDeadline), any()))
                .thenAnswer(inv -> {
                    clock.addAndGet(Duration.ofMillis(1_500).toNanos());
                    return new ExecResult(TerminationReason.COMPLETED, 0, 20, 0,
                            "/workspace/out/Main.class\n", "", "/workspace/out/Main.class\n");
                });

        // Test 1 sees only 1.5s capped (cannot get full 2s!), consumes 1.5s -> 0s remaining before cutoff
        when(execExecutor.execute(eq("cid-shared"), eq(EXPECTED_EXEC_CMD), eq("/workspace/out"),
                isNull(), eq(Duration.ofMillis(1_500)), eq(sharedDeadline), any()))
                .thenAnswer(inv -> {
                    clock.addAndGet(Duration.ofMillis(1_500).toNanos());
                    return new ExecResult(TerminationReason.COMPLETED, 0, 2, 0, "1\n", "", "1\n");
                });

        SandboxWorkspaceService workspace = new SandboxWorkspaceService(execExecutor);
        SandboxCompilationService compiler = new SandboxCompilationService(execExecutor);
        SandboxExecutionService runner = newService();

        workspace.prepareWorkspace("cid-shared", "public class Main {}", sharedDeadline, () -> {});
        assertTrue(compiler.compile("cid-shared", sharedDeadline, () -> {}).isSuccess());

        ExecutionResult test1 = runner.execute("cid-shared", sharedDeadline, () -> {});
        assertEquals(ExecutionOutcome.EXECUTION_SUCCESS, test1.outcome());

        // Test 2 must NOT reset the 40s cutoff: cutoff is exhausted while 5s cleanup reserve stays intact!
        assertEquals(Duration.ZERO, sharedDeadline.remainingExecutionBudget());
        assertEquals(Duration.ofSeconds(5), sharedDeadline.remainingAbsoluteBudget());

        AtomicBoolean cutoffKill = new AtomicBoolean(false);
        ExecutionResult test2 = runner.execute("cid-shared", sharedDeadline, () -> cutoffKill.set(true));
        assertEquals(ExecutionOutcome.TIME_LIMIT_EXCEEDED, test2.outcome());
        assertTrue(cutoffKill.get());
    }

    @Test
    void rejectsOomInspectionWhenBulkheadIsSaturatedAndFailsClosed() {
        WorkerExecBulkhead bulkhead = new WorkerExecBulkhead(1);
        var heldPermit = bulkhead.tryAcquire("busy", new InFlightHttpCallHandle()).orElseThrow();
        try {
            when(dockerGateway.execBulkhead()).thenReturn(bulkhead);
            when(execExecutor.execute(eq("cid-oom-sat"), eq(EXPECTED_EXEC_CMD), eq("/workspace/out"),
                    isNull(), eq(Duration.ofSeconds(2)), any(JobDeadline.class), any()))
                    .thenReturn(new ExecResult(TerminationReason.COMPLETED, 137, 0, 0, "", "", ""));

            AtomicBoolean killed = new AtomicBoolean(false);
            SandboxExecutionService svc = newService();
            ExecutionResult res = svc.execute("cid-oom-sat", JobDeadline.startNow(), () -> killed.set(true));

            assertEquals(ExecutionOutcome.SYSTEM_ERROR, res.outcome());
            assertTrue(killed.get());
            verify(dockerGateway, never()).inspectContainer("cid-oom-sat");
        } finally {
            heldPermit.close();
        }
    }

    @Test
    void skipsOomInspectionWhenExecutionCutoffExpiresDuringExecAndFailsClosed() {
        AtomicLong clock = new AtomicLong(40_000_000_000L);
        JobDeadline deadline = JobDeadline.startWith(clock::get, Duration.ofSeconds(40), Duration.ofSeconds(45));
        clock.addAndGet(Duration.ofSeconds(39).plusMillis(500).toNanos());

        when(execExecutor.execute(eq("cid-oom-exp"), eq(EXPECTED_EXEC_CMD), eq("/workspace/out"),
                isNull(), eq(Duration.ofMillis(500)), eq(deadline), any()))
                .thenAnswer(inv -> {
                    clock.addAndGet(Duration.ofMillis(600).toNanos());
                    return new ExecResult(TerminationReason.COMPLETED, 137, 0, 0, "", "", "");
                });

        AtomicBoolean killed = new AtomicBoolean(false);
        SandboxExecutionService svc = newService();
        ExecutionResult res = svc.execute("cid-oom-exp", deadline, () -> killed.set(true));

        assertEquals(ExecutionOutcome.SYSTEM_ERROR, res.outcome());
        assertTrue(killed.get());
        verify(dockerGateway, never()).inspectContainer("cid-oom-exp");
    }

    @Test
    void abortsHungOomInspectionCleanlyAndRetainsBulkheadPermitUntilIoUnwinds() throws Exception {
        WorkerExecBulkhead bulkhead = new WorkerExecBulkhead(1);
        CountDownLatch inspectEntered = new CountDownLatch(1);
        CountDownLatch releaseInspectIo = new CountDownLatch(1);

        when(dockerGateway.execBulkhead()).thenReturn(bulkhead);
        when(dockerGateway.executionResponseTimeout()).thenReturn(Duration.ofMillis(120));
        when(dockerGateway.executionConnectTimeout()).thenReturn(Duration.ofMillis(120));
        when(dockerGateway.enterExecutionCallScope(any())).thenCallRealMethod();
        when(execExecutor.execute(eq("cid-oom-hang"), eq(EXPECTED_EXEC_CMD), eq("/workspace/out"),
                isNull(), eq(Duration.ofSeconds(2)), any(JobDeadline.class), any()))
                .thenReturn(new ExecResult(TerminationReason.COMPLETED, 137, 0, 0, "", "", ""));
        when(dockerGateway.inspectContainer("cid-oom-hang")).thenAnswer(inv -> {
            inspectEntered.countDown();
            try {
                releaseInspectIo.await(5, TimeUnit.SECONDS);
            } catch (InterruptedException ignored) {
                releaseInspectIo.await(5, TimeUnit.SECONDS);
            }
            InspectContainerResponse resp = mock(InspectContainerResponse.class);
            ContainerState state = mock(ContainerState.class);
            when(state.getOOMKilled()).thenReturn(true);
            when(resp.getState()).thenReturn(state);
            return resp;
        });

        AtomicBoolean killed = new AtomicBoolean(false);
        SandboxExecutionService svc = newService();
        ExecutionResult res = svc.execute("cid-oom-hang", JobDeadline.startNow(), () -> killed.set(true));

        assertTrue(inspectEntered.await(1, TimeUnit.SECONDS));
        assertEquals(ExecutionOutcome.SYSTEM_ERROR, res.outcome());
        assertTrue(killed.get());
        // Permit must still be held while hung inspect IO has not unwound
        assertEquals(1, bulkhead.healthSnapshot().activePermits());

        releaseInspectIo.countDown();
        long waitDeadline = System.nanoTime() + Duration.ofSeconds(2).toNanos();
        while (bulkhead.healthSnapshot().activePermits() > 0 && System.nanoTime() < waitDeadline) {
            Thread.sleep(10);
        }
        assertEquals(0, bulkhead.healthSnapshot().activePermits());
    }

    @Test
    void delegatesOomInspectionToBoundedLifecycleWhenProvidedAndFailsClosedOnLifecycleError() {
        SandboxContainerLifecycle lifecycle = mock(SandboxContainerLifecycle.class);
        JobDeadline deadline = JobDeadline.startNow();

        when(execExecutor.execute(eq("cid-lc-oom"), eq(EXPECTED_EXEC_CMD), eq("/workspace/out"),
                isNull(), eq(Duration.ofSeconds(2)), eq(deadline), any()))
                .thenReturn(new ExecResult(TerminationReason.COMPLETED, 137, 0, 0, "", "", ""));
        InspectContainerResponse inspectTrue = mock(InspectContainerResponse.class);
        ContainerState stateTrue = mock(ContainerState.class);
        when(stateTrue.getOOMKilled()).thenReturn(true);
        when(inspectTrue.getState()).thenReturn(stateTrue);
        when(lifecycle.inspect("cid-lc-oom", deadline)).thenReturn(inspectTrue);

        SandboxExecutionService svc = new SandboxExecutionService(execExecutor, dockerGateway, lifecycle, stagingService);
        ExecutionResult oomRes = svc.execute("cid-lc-oom", deadline, () -> {});
        assertEquals(ExecutionOutcome.MEMORY_LIMIT_EXCEEDED, oomRes.outcome());
        verify(lifecycle).inspect("cid-lc-oom", deadline);
        verify(dockerGateway, never()).inspectContainer("cid-lc-oom");

        when(execExecutor.execute(eq("cid-lc-fail"), eq(EXPECTED_EXEC_CMD), eq("/workspace/out"),
                isNull(), eq(Duration.ofSeconds(2)), eq(deadline), any()))
                .thenReturn(new ExecResult(TerminationReason.COMPLETED, 137, 0, 0, "", "", ""));
        when(lifecycle.inspect("cid-lc-fail", deadline))
                .thenThrow(new DockerLifecycleException(Reason.LIFECYCLE_TIMEOUT, "inspect timed out"));

        AtomicBoolean killed = new AtomicBoolean(false);
        ExecutionResult failRes = svc.execute("cid-lc-fail", deadline, () -> killed.set(true));
        assertEquals(ExecutionOutcome.SYSTEM_ERROR, failRes.outcome());
        assertTrue(killed.get());
    }

    @Test
    void stagesBootstrapAndInputForNonEmptyStdinAndClearsBeforeEmptyStdinWithoutAttachingDockerStdin() {
        byte[] input = "42\n".getBytes(StandardCharsets.UTF_8);
        when(execExecutor.executeAsUser(
                eq("cid-stage"), eq("65533:65533"), any(), isNull(), any(), any(), any(JobDeadline.class), any()))
                .thenAnswer(inv -> {
                    @SuppressWarnings("unchecked")
                    List<String> cmd = inv.getArgument(2);
                    if ("/usr/bin/stat".equals(cmd.get(0))) {
                        if (cmd.contains("/sandbox-io/in")) {
                            return new ExecResult(TerminationReason.COMPLETED, 0, 60, 0,
                                    "/sandbox-io:65533:65533:755:directory:40\n/sandbox-io/in:65533:65533:444:regular file:" + input.length + "\n",
                                    "", "");
                        }
                        return new ExecResult(TerminationReason.COMPLETED, 0, 200, 0,
                                "/sandbox-io:65533:65533:755:directory\n"
                                        + "/sandbox-io/bootstrap:65533:65533:555:directory\n"
                                        + "/sandbox-io/bootstrap/com:65533:65533:555:directory\n"
                                        + "/sandbox-io/bootstrap/com/assessment:65533:65533:555:directory\n"
                                        + "/sandbox-io/bootstrap/com/assessment/worker:65533:65533:555:directory\n"
                                        + "/sandbox-io/bootstrap/com/assessment/worker/sandbox:65533:65533:555:directory\n"
                                        + "/sandbox-io/bootstrap/com/assessment/worker/sandbox/SandboxStdinBootstrap.class:65533:65533:444:regular file\n",
                                "", "");
                    }
                    return new ExecResult(TerminationReason.COMPLETED, 0, 0, 0, "", "", "");
                });
        when(execExecutor.execute(
                eq("cid-stage"), eq(SandboxExecutionService.BOOTSTRAP_EXECUTION_COMMAND), eq("/workspace/out"),
                isNull(), any(), any(JobDeadline.class), any()))
                .thenReturn(new ExecResult(TerminationReason.COMPLETED, 0, 3, 0, "42\n", "", "42\n"));
        when(execExecutor.execute(
                eq("cid-stage"), eq(EXPECTED_EXEC_CMD), eq("/workspace/out"),
                isNull(), any(), any(JobDeadline.class), any()))
                .thenReturn(new ExecResult(TerminationReason.COMPLETED, 0, 4, 0, "eof\n", "", "eof\n"));

        SandboxExecutionService svc = new SandboxExecutionService(execExecutor, dockerGateway);
        JobDeadline deadline = JobDeadline.startNow();

        ExecutionResult nonEmpty = svc.execute("cid-stage", deadline, input, Duration.ofSeconds(2), () -> {});
        assertEquals(ExecutionOutcome.EXECUTION_SUCCESS, nonEmpty.outcome());
        assertEquals("42\n", nonEmpty.stdoutExcerpt());

        ExecutionResult empty = svc.execute("cid-stage", deadline, null, Duration.ofSeconds(2), () -> {});
        assertEquals(ExecutionOutcome.EXECUTION_SUCCESS, empty.outcome());
        assertEquals("eof\n", empty.stdoutExcerpt());

        verify(execExecutor).execute(
                eq("cid-stage"), eq(SandboxExecutionService.BOOTSTRAP_EXECUTION_COMMAND), eq("/workspace/out"),
                isNull(), any(), eq(deadline), any());
        verify(execExecutor).execute(
                eq("cid-stage"), eq(EXPECTED_EXEC_CMD), eq("/workspace/out"),
                isNull(), any(), eq(deadline), any());
    }

    @Test
    void failsClosedWhenStagingVerificationFailsWithoutExecutingStudentMain() {
        when(execExecutor.executeAsUser(
                eq("cid-bad-stage"), eq("65533:65533"), any(), isNull(), any(), any(), any(JobDeadline.class), any()))
                .thenReturn(new ExecResult(TerminationReason.COMPLETED, 0, 0, 0, "", "", ""))
                .thenReturn(new ExecResult(TerminationReason.COMPLETED, 0, 0, 0, "", "", ""))
                .thenReturn(new ExecResult(TerminationReason.COMPLETED, 0, 0, 0, "", "", ""))
                .thenReturn(new ExecResult(TerminationReason.COMPLETED, 0, 0, 0, "", "", ""))
                .thenReturn(new ExecResult(TerminationReason.COMPLETED, 10, 0, 0, "tampered", "", ""));

        AtomicBoolean killed = new AtomicBoolean(false);
        SandboxExecutionService svc = new SandboxExecutionService(execExecutor, dockerGateway);
        ExecutionResult res = svc.execute(
                "cid-bad-stage", JobDeadline.startNow(), "in\n".getBytes(StandardCharsets.UTF_8),
                Duration.ofSeconds(2), () -> killed.set(true));

        assertEquals(ExecutionOutcome.SYSTEM_ERROR, res.outcome());
        assertTrue(killed.get());
        verify(execExecutor, never()).execute(
                eq("cid-bad-stage"), any(), any(), any(), any(), any(JobDeadline.class), any());
    }

    @Test
    void enforcesWorkerKillPrecedenceOverExit137AndRecordsMemoryClassificationReasons() {
        OutputDiagnosticsStatus cleanDiag = new OutputDiagnosticsStatus(false, false, true);
        when(execExecutor.execute(eq("cid-tle-137"), eq(EXPECTED_EXEC_CMD), eq("/workspace/out"),
                isNull(), any(), any(JobDeadline.class), any()))
                .thenReturn(new ExecResult(
                        TerminationReason.TIMED_OUT, 137, 0, 0, "", "", "",
                        WorkerKillReason.TIMEOUT, cleanDiag, 2005L, null));
        when(execExecutor.execute(eq("cid-ole-137"), eq(EXPECTED_EXEC_CMD), eq("/workspace/out"),
                isNull(), any(), any(JobDeadline.class), any()))
                .thenReturn(new ExecResult(
                        TerminationReason.OUTPUT_LIMIT_EXCEEDED, 137, 270_000, 0, "x", "", "",
                        WorkerKillReason.OUTPUT_LIMIT, new OutputDiagnosticsStatus(true, true, true), 45L, null));
        when(execExecutor.execute(eq("cid-sigsegv"), eq(EXPECTED_EXEC_CMD), eq("/workspace/out"),
                isNull(), any(), any(JobDeadline.class), any()))
                .thenReturn(new ExecResult(TerminationReason.COMPLETED, 139, 0, 0, "", "", ""));
        when(execExecutor.execute(eq("cid-pid-exhaust"), eq(EXPECTED_EXEC_CMD), eq("/workspace/out"),
                isNull(), any(), any(JobDeadline.class), any()))
                .thenReturn(new ExecResult(TerminationReason.COMPLETED, 1, 0, 40, "",
                        "java.lang.OutOfMemoryError: unable to create native thread", ""));
        when(execExecutor.execute(eq("cid-launch-127"), eq(EXPECTED_EXEC_CMD), eq("/workspace/out"),
                isNull(), any(), any(JobDeadline.class), any()))
                .thenReturn(new ExecResult(TerminationReason.COMPLETED, 127, 0, 12, "", "not found", ""));

        SandboxExecutionService svc = newService();

        ExecutionResult tle = svc.execute("cid-tle-137", JobDeadline.startNow(), () -> {});
        assertEquals(ExecutionOutcome.TIME_LIMIT_EXCEEDED, tle.outcome());
        assertEquals(MemoryClassificationReason.NONE, tle.memoryClassificationReason());
        verify(dockerGateway, never()).inspectContainer("cid-tle-137");

        ExecutionResult ole = svc.execute("cid-ole-137", JobDeadline.startNow(), () -> {});
        assertEquals(ExecutionOutcome.OUTPUT_LIMIT_EXCEEDED, ole.outcome());
        assertEquals(MemoryClassificationReason.NONE, ole.memoryClassificationReason());
        verify(dockerGateway, never()).inspectContainer("cid-ole-137");

        ExecutionResult sigsegv = svc.execute("cid-sigsegv", JobDeadline.startNow(), () -> {});
        assertEquals(ExecutionOutcome.RUNTIME_ERROR, sigsegv.outcome());
        assertEquals(MemoryClassificationReason.UNKNOWN_RESOURCE_FAILURE, sigsegv.memoryClassificationReason());

        ExecutionResult pid = svc.execute("cid-pid-exhaust", JobDeadline.startNow(), () -> {});
        assertEquals(ExecutionOutcome.RUNTIME_ERROR, pid.outcome());
        assertEquals(MemoryClassificationReason.PID_LIMIT_EXHAUSTION, pid.memoryClassificationReason());

        AtomicBoolean killed = new AtomicBoolean(false);
        ExecutionResult launch = svc.execute("cid-launch-127", JobDeadline.startNow(), () -> killed.set(true));
        assertEquals(ExecutionOutcome.SYSTEM_ERROR, launch.outcome());
        assertEquals(MemoryClassificationReason.NONE, launch.memoryClassificationReason());
        assertTrue(killed.get());
    }

    @Test
    void comparesFull20KbTransientStdoutEvenWhenDiagnosticExcerptTruncatesTo16Kb() {
        String full20Kb = "line-" + "A".repeat(20_474) + "\n";
        String excerpt16Kb = full20Kb.substring(0, 16_000) + BoundedOutputCollector.TRUNCATION_MARKER;
        OutputDiagnosticsStatus status = new OutputDiagnosticsStatus(true, false, false);

        when(execExecutor.executeWithComparisonCapture(
                eq("cid-20kb"), eq(EXPECTED_EXEC_CMD), eq("/workspace/out"),
                isNull(), eq(Duration.ofSeconds(2)), any(JobDeadline.class), any()))
                .thenReturn(new ExecResult(
                        TerminationReason.COMPLETED, 0, full20Kb.length(), 0,
                        excerpt16Kb, "", excerpt16Kb,
                        WorkerKillReason.NONE, status, 80L, full20Kb));

        SandboxExecutionService svc = newService();
        ExecutionResult res = svc.execute(
                "cid-20kb",
                JobDeadline.startNow(),
                null,
                Duration.ofSeconds(2),
                (actual, st) -> !st.comparisonDataIncomplete() && full20Kb.equals(actual),
                () -> {}
        );

        assertEquals(ExecutionOutcome.EXECUTION_SUCCESS, res.outcome());
        assertEquals(Boolean.TRUE, res.stdoutMatchedNormalized());
        assertTrue(res.outputDiagnosticsStatus().diagnosticExcerptTruncated());
        assertFalse(res.outputDiagnosticsStatus().rawOutputLimitExceeded());
        assertFalse(res.outputDiagnosticsStatus().comparisonDataIncomplete());
        assertEquals(80L, res.executionTimeMs());
    }
}
