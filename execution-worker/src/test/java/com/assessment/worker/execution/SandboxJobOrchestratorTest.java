package com.assessment.worker.execution;

import com.assessment.worker.docker.DockerLifecycleException;
import com.assessment.worker.docker.DockerLifecycleException.CreateRecoveryStatus;
import com.assessment.worker.docker.DockerLifecycleException.Reason;
import com.assessment.worker.docker.SandboxContainerLifecycle;
import com.github.dockerjava.api.command.InspectContainerResponse;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.AdditionalMatchers.aryEq;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.ArgumentMatchers.same;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class SandboxJobOrchestratorTest {

    @Mock
    private SandboxContainerLifecycle lifecycle;

    @Mock
    private SandboxWorkspaceService workspace;

    @Mock
    private SandboxCompilationService compiler;

    @Mock
    private SandboxExecutionService execution;

    @Test
    void rejectsInvalidInputsWithoutAllocatingDeadlineOrContainer() {
        AtomicInteger deadlineCalls = new AtomicInteger(0);
        SandboxJobOrchestrator orchestrator = new SandboxJobOrchestrator(
                lifecycle, workspace, compiler, execution,
                () -> {
                    deadlineCalls.incrementAndGet();
                    return JobDeadline.startNow();
                }
        );

        UUID jobId = UUID.randomUUID();
        List<SandboxJobRequest> invalidRequests = Arrays.asList(
                null,
                new SandboxJobRequest(null, 1L, "class Main {}", List.of(JobTestCase.of("tc1", ""))),
                new SandboxJobRequest(jobId, 0L, "class Main {}", List.of(JobTestCase.of("tc1", ""))),
                new SandboxJobRequest(jobId, 1L, "   ", List.of(JobTestCase.of("tc1", ""))),
                new SandboxJobRequest(jobId, 1L, "class Main {}", List.of()),
                new SandboxJobRequest(jobId, 1L, "class Main {}", List.of(
                        JobTestCase.of("dup", ""), JobTestCase.of("dup", ""))),
                new SandboxJobRequest(jobId, 1L, "class Main {}", List.of(
                        JobTestCase.of("too-long", "", Duration.ofSeconds(3))))
        );

        for (SandboxJobRequest req : invalidRequests) {
            SandboxJobResult res = orchestrator.executeJob(req);
            assertEquals(JobOutcome.INVALID_INPUT, res.outcome());
            assertEquals(CleanupStatus.NOT_NEEDED, res.cleanupStatus());
            assertFalse(res.isCompletedWithoutInfraOrCleanupFailure());
        }

        assertEquals(0, deadlineCalls.get());
        verifyNoInteractions(lifecycle, workspace, compiler, execution);
    }

    @Test
    void createsExactlyOneSharedDeadlineAcrossAllStagesAndRunsTestsSequentially() {
        AtomicInteger deadlineCalls = new AtomicInteger(0);
        JobDeadline sharedDeadline = JobDeadline.startNow();
        SandboxJobOrchestrator orchestrator = new SandboxJobOrchestrator(
                lifecycle, workspace, compiler, execution,
                () -> {
                    deadlineCalls.incrementAndGet();
                    return sharedDeadline;
                }
        );

        UUID jobId = UUID.randomUUID();
        when(lifecycle.create(eq(jobId), eq(7L), same(sharedDeadline))).thenReturn("cid-seq");
        when(lifecycle.inspectAndVerify(eq("cid-seq"), eq(jobId), eq(7L), same(sharedDeadline)))
                .thenReturn(mock(InspectContainerResponse.class));
        when(compiler.compile(eq("cid-seq"), same(sharedDeadline), any()))
                .thenReturn(new CompilationResult(CompilationOutcome.COMPILE_SUCCESS, 0, "", 0, 0, false, List.of("Main.class")));
        when(execution.execute(eq("cid-seq"), same(sharedDeadline), any(), eq(Duration.ofSeconds(2)), any()))
                .thenReturn(new ExecutionResult(ExecutionOutcome.EXECUTION_SUCCESS, 0, "ok1\n", "", "Execution succeeded.", 4, 0, false))
                .thenReturn(new ExecutionResult(ExecutionOutcome.RUNTIME_ERROR, 1, "", "NPE", "Execution exited with status 1.", 0, 3, false))
                .thenReturn(new ExecutionResult(ExecutionOutcome.EXECUTION_SUCCESS, 0, "ok3\n", "", "Execution succeeded.", 4, 0, false));

        SandboxJobRequest request = new SandboxJobRequest(
                jobId,
                7L,
                "public class Main {}",
                List.of(
                        JobTestCase.of("tc-1", "1"),
                        JobTestCase.of("tc-2", "2"),
                        JobTestCase.of("tc-3", null)
                )
        );

        SandboxJobResult res = orchestrator.executeJob(request);

        assertEquals(1, deadlineCalls.get());
        assertEquals(JobOutcome.COMPLETED, res.outcome());
        assertEquals(CleanupStatus.CLEANUP_SUCCEEDED, res.cleanupStatus());
        assertTrue(res.isCompletedWithoutInfraOrCleanupFailure());
        assertEquals(3, res.testResults().size());
        assertEquals("tc-1", res.testResults().get(0).testCaseId());
        assertEquals(ExecutionOutcome.EXECUTION_SUCCESS, res.testResults().get(0).outcome());
        assertEquals("tc-2", res.testResults().get(1).testCaseId());
        assertEquals(ExecutionOutcome.RUNTIME_ERROR, res.testResults().get(1).outcome());
        assertEquals("tc-3", res.testResults().get(2).testCaseId());
        assertEquals(ExecutionOutcome.EXECUTION_SUCCESS, res.testResults().get(2).outcome());

        InOrder order = inOrder(lifecycle, workspace, compiler, execution);
        order.verify(lifecycle).create(eq(jobId), eq(7L), same(sharedDeadline));
        order.verify(lifecycle).start(eq("cid-seq"), same(sharedDeadline));
        order.verify(lifecycle).inspectAndVerify(eq("cid-seq"), eq(jobId), eq(7L), same(sharedDeadline));
        order.verify(workspace).prepareWorkspace(eq("cid-seq"), eq("public class Main {}"), same(sharedDeadline), any());
        order.verify(compiler).compile(eq("cid-seq"), same(sharedDeadline), any());
        order.verify(execution).execute(eq("cid-seq"), same(sharedDeadline),
                aryEq("1".getBytes(StandardCharsets.UTF_8)), eq(Duration.ofSeconds(2)), any());
        order.verify(execution).execute(eq("cid-seq"), same(sharedDeadline),
                aryEq("2".getBytes(StandardCharsets.UTF_8)), eq(Duration.ofSeconds(2)), any());
        order.verify(execution).execute(eq("cid-seq"), same(sharedDeadline),
                isNull(), eq(Duration.ofSeconds(2)), any());
        order.verify(lifecycle).destroySafely(eq("cid-seq"), same(sharedDeadline));
    }

    @Test
    void compilationFailureSkipsExecutionWhileCompilerSystemErrorMapsToInfrastructureFailure() {
        JobDeadline deadline = JobDeadline.startNow();
        SandboxJobOrchestrator orchestrator = new SandboxJobOrchestrator(
                lifecycle, workspace, compiler, execution, () -> deadline
        );

        UUID jobId = UUID.randomUUID();
        when(lifecycle.create(eq(jobId), eq(1L), same(deadline))).thenReturn("cid-comp");
        when(compiler.compile(eq("cid-comp"), same(deadline), any()))
                .thenReturn(new CompilationResult(CompilationOutcome.COMPILE_ERROR, 1, "Main.java:1: err", 0, 14, false, List.of()));

        SandboxJobResult compileErr = orchestrator.executeJob(new SandboxJobRequest(
                jobId, 1L, "class Main {}", List.of(JobTestCase.of("tc-1", ""))));

        assertEquals(JobOutcome.COMPILATION_FAILED, compileErr.outcome());
        assertEquals(CleanupStatus.CLEANUP_SUCCEEDED, compileErr.cleanupStatus());
        assertTrue(compileErr.testResults().isEmpty());
        verifyNoInteractions(execution);
        verify(lifecycle).destroySafely(eq("cid-comp"), same(deadline));

        // Compiler SYSTEM_ERROR must NOT become student COMPILATION_FAILED
        when(compiler.compile(eq("cid-comp"), same(deadline), any()))
                .thenReturn(new CompilationResult(CompilationOutcome.SYSTEM_ERROR, -1, "internal", 0, 0, false, List.of()));
        SandboxJobResult sysErr = orchestrator.executeJob(new SandboxJobRequest(
                jobId, 1L, "class Main {}", List.of(JobTestCase.of("tc-1", ""))));

        assertEquals(JobOutcome.INFRASTRUCTURE_FAILURE, sysErr.outcome());
        assertEquals(CleanupStatus.CLEANUP_SUCCEEDED, sysErr.cleanupStatus());
        assertFalse(sysErr.isCompletedWithoutInfraOrCleanupFailure());
        verify(lifecycle).destroyImmediately(eq("cid-comp"), same(deadline));
    }

    @Test
    void stopsSequentialExecutionOnTerminalTimeoutOutputLimitAndSystemErrorAndCleansUpImmediately() {
        assertStopsAfterTest1(
                new ExecutionResult(ExecutionOutcome.TIME_LIMIT_EXCEEDED, -1, "", "", "Execution timed out after 2000 ms.", 0, 0, false),
                JobOutcome.TERMINATED_ON_TEST_TIMEOUT
        );
        assertStopsAfterTest1(
                new ExecutionResult(ExecutionOutcome.OUTPUT_LIMIT_EXCEEDED, -1, "flood", "", "Output exceeded", 270_000, 0, true),
                JobOutcome.TERMINATED_ON_OUTPUT_LIMIT
        );
        assertStopsAfterTest1(
                new ExecutionResult(ExecutionOutcome.SYSTEM_ERROR, -1, "", "", "Internal error", 0, 0, false),
                JobOutcome.INFRASTRUCTURE_FAILURE
        );
    }

    private void assertStopsAfterTest1(ExecutionResult firstTestResult, JobOutcome expectedJobOutcome) {
        SandboxContainerLifecycle localLifecycle = mock(SandboxContainerLifecycle.class);
        SandboxWorkspaceService localWorkspace = mock(SandboxWorkspaceService.class);
        SandboxCompilationService localCompiler = mock(SandboxCompilationService.class);
        SandboxExecutionService localExec = mock(SandboxExecutionService.class);

        JobDeadline dl = JobDeadline.startNow();
        SandboxJobOrchestrator orchestrator = new SandboxJobOrchestrator(
                localLifecycle, localWorkspace, localCompiler, localExec, () -> dl
        );

        UUID jobId = UUID.randomUUID();
        when(localLifecycle.create(eq(jobId), eq(1L), same(dl))).thenReturn("cid-stop");
        when(localCompiler.compile(eq("cid-stop"), same(dl), any()))
                .thenReturn(new CompilationResult(CompilationOutcome.COMPILE_SUCCESS, 0, "", 0, 0, false, List.of("Main.class")));
        when(localExec.execute(eq("cid-stop"), same(dl), any(), any(), any())).thenReturn(firstTestResult);

        SandboxJobResult res = orchestrator.executeJob(new SandboxJobRequest(
                jobId, 1L, "class Main {}",
                List.of(JobTestCase.of("tc-1", "a"), JobTestCase.of("tc-2", "b"))
        ));

        assertEquals(expectedJobOutcome, res.outcome());
        assertEquals(CleanupStatus.CLEANUP_SUCCEEDED, res.cleanupStatus());
        assertEquals(1, res.testResults().size());
        verify(localExec).execute(eq("cid-stop"), same(dl), any(), any(), any());
        verify(localLifecycle).destroyImmediately(eq("cid-stop"), same(dl));
    }

    @Test
    void enforcesCumulative40SecondCutoffAndExplicitCleanupFailureState() {
        AtomicLong clock = new AtomicLong(10_000_000_000L);
        JobDeadline deadline = JobDeadline.startWith(clock::get, Duration.ofSeconds(40), Duration.ofSeconds(45));

        SandboxJobOrchestrator orchestrator = new SandboxJobOrchestrator(
                lifecycle, workspace, compiler, execution, () -> deadline
        );

        UUID jobId = UUID.randomUUID();
        when(lifecycle.create(eq(jobId), eq(2L), same(deadline))).thenReturn("cid-cutoff");
        when(compiler.compile(eq("cid-cutoff"), same(deadline), any()))
                .thenAnswer(inv -> {
                    clock.addAndGet(Duration.ofSeconds(39).toNanos()); // 1s left for execution phase
                    return new CompilationResult(CompilationOutcome.COMPILE_SUCCESS, 0, "", 0, 0, false, List.of("Main.class"));
                });
        when(execution.execute(eq("cid-cutoff"), same(deadline), any(), eq(Duration.ofSeconds(2)), any()))
                .thenAnswer(inv -> {
                    clock.addAndGet(Duration.ofSeconds(1).toNanos()); // exhausts 40s cutoff during tc-1
                    return new ExecutionResult(ExecutionOutcome.TIME_LIMIT_EXCEEDED, -1, "", "",
                            "Execution timed out after 1000 ms.", 0, 0, false);
                });

        SandboxJobResult cutoffRes = orchestrator.executeJob(new SandboxJobRequest(
                jobId, 2L, "class Main {}",
                List.of(JobTestCase.of("tc-1", "1"), JobTestCase.of("tc-2", "2"))
        ));

        assertEquals(JobOutcome.TERMINATED_ON_JOB_CUTOFF, cutoffRes.outcome());
        assertEquals(CleanupStatus.CLEANUP_SUCCEEDED, cutoffRes.cleanupStatus());
        assertEquals(1, cutoffRes.testResults().size());
        assertEquals(Duration.ZERO, deadline.remainingExecutionBudget());
        assertEquals(Duration.ofSeconds(5), deadline.remainingAbsoluteBudget());

        // Now simulate cleanup exceeding remaining absolute deadline / failing -> MUST report CLEANUP_FAILED
        AtomicLong clock2 = new AtomicLong(20_000_000_000L);
        JobDeadline deadline2 = JobDeadline.startWith(clock2::get, Duration.ofSeconds(40), Duration.ofSeconds(45));
        SandboxJobOrchestrator failCleanupOrchestrator = new SandboxJobOrchestrator(
                lifecycle, workspace, compiler, execution, () -> deadline2
        );
        when(lifecycle.create(eq(jobId), eq(3L), same(deadline2))).thenReturn("cid-clean-fail");
        when(compiler.compile(eq("cid-clean-fail"), same(deadline2), any()))
                .thenReturn(new CompilationResult(CompilationOutcome.COMPILE_SUCCESS, 0, "", 0, 0, false, List.of("Main.class")));
        when(execution.execute(eq("cid-clean-fail"), same(deadline2), any(), eq(Duration.ofSeconds(2)), any()))
                .thenReturn(new ExecutionResult(ExecutionOutcome.EXECUTION_SUCCESS, 0, "ok\n", "", "Execution succeeded.", 3, 0, false));
        doThrow(new DockerLifecycleException(Reason.LIFECYCLE_TIMEOUT,
                "Absolute deadline expired before remove of sandbox container cid-clean-fail"))
                .when(lifecycle).destroySafely(eq("cid-clean-fail"), same(deadline2));

        SandboxJobResult cleanFailRes = failCleanupOrchestrator.executeJob(new SandboxJobRequest(
                jobId, 3L, "class Main {}", List.of(JobTestCase.of("tc-1", "1"))
        ));

        assertEquals(JobOutcome.CLEANUP_FAILED, cleanFailRes.outcome());
        assertEquals(CleanupStatus.CLEANUP_FAILED, cleanFailRes.cleanupStatus());
        assertFalse(cleanFailRes.isCompletedWithoutInfraOrCleanupFailure());
        assertTrue(cleanFailRes.cleanupFailureMessage().contains("Absolute deadline expired"));
    }

    @Test
    void handlesContainerCreateStartAndWorkspaceFailuresDistinctlyWithAlwaysAttemptedCleanup() {
        JobDeadline deadline = JobDeadline.startNow();
        SandboxJobOrchestrator orchestrator = new SandboxJobOrchestrator(
                lifecycle, workspace, compiler, execution, () -> deadline
        );
        UUID jobId = UUID.randomUUID();
        SandboxJobRequest req = new SandboxJobRequest(jobId, 1L, "class Main {}", List.of(JobTestCase.of("tc-1", "")));

        // 1. Container create fails -> CONTAINER_INIT_FAILED + NOT_NEEDED
        when(lifecycle.create(eq(jobId), eq(1L), same(deadline)))
                .thenThrow(new DockerLifecycleException(Reason.CREATE_FAILED, "daemon create boom"));
        SandboxJobResult createFail = orchestrator.executeJob(req);
        assertEquals(JobOutcome.CONTAINER_INIT_FAILED, createFail.outcome());
        assertEquals(CleanupStatus.NOT_NEEDED, createFail.cleanupStatus());
        assertNull(createFail.compilationResult());

        // 2. Container start fails -> CONTAINER_INIT_FAILED + immediate cleanup attempted
        when(lifecycle.create(eq(jobId), eq(1L), same(deadline))).thenReturn("cid-start-fail");
        doThrow(new DockerLifecycleException(Reason.START_FAILED, "start boom"))
                .when(lifecycle).start(eq("cid-start-fail"), same(deadline));
        SandboxJobResult startFail = orchestrator.executeJob(req);
        assertEquals(JobOutcome.CONTAINER_INIT_FAILED, startFail.outcome());
        assertEquals(CleanupStatus.CLEANUP_SUCCEEDED, startFail.cleanupStatus());
        verify(lifecycle).destroyImmediately(eq("cid-start-fail"), same(deadline));

        // 3. Workspace fails -> WORKSPACE_FAILED + immediate cleanup attempted
        when(lifecycle.create(eq(jobId), eq(1L), same(deadline))).thenReturn("cid-ws-fail");
        doAnswer(inv -> {
            throw new DockerLifecycleException(Reason.CREATE_FAILED, "tar failed");
        }).when(workspace).prepareWorkspace(eq("cid-ws-fail"), any(), same(deadline), any());
        SandboxJobResult wsFail = orchestrator.executeJob(req);
        assertEquals(JobOutcome.WORKSPACE_FAILED, wsFail.outcome());
        assertEquals(CleanupStatus.CLEANUP_SUCCEEDED, wsFail.cleanupStatus());
        verify(lifecycle).destroyImmediately(eq("cid-ws-fail"), same(deadline));
        verify(compiler, never()).compile(eq("cid-ws-fail"), any(), any());
    }

    @Test
    void enforcesStdinAndTestCaseIdBoundsIncludingBoundaryValuesWithZeroContainerAllocation() {
        AtomicInteger deadlineCalls = new AtomicInteger(0);
        JobDeadline sharedDeadline = JobDeadline.startNow();
        SandboxJobOrchestrator orchestrator = new SandboxJobOrchestrator(
                lifecycle, workspace, compiler, execution,
                () -> {
                    deadlineCalls.incrementAndGet();
                    return sharedDeadline;
                }
        );

        UUID jobId = UUID.randomUUID();
        String maxId = "A".repeat(JobTestCase.MAX_TEST_CASE_ID_LENGTH);
        String overId = "A".repeat(JobTestCase.MAX_TEST_CASE_ID_LENGTH + 1);
        byte[] maxStdin = new byte[JobTestCase.MAX_STDIN_BYTES_PER_TEST];
        byte[] overStdin = new byte[JobTestCase.MAX_STDIN_BYTES_PER_TEST + 1];

        // Build cumulative overflow: 9 * 65,536 = 589,824 > 524,288
        List<JobTestCase> overCumulativeCases = new ArrayList<>();
        for (int i = 0; i < 9; i++) {
            overCumulativeCases.add(new JobTestCase("cum-" + i, maxStdin, Duration.ofSeconds(2)));
        }

        // Oversized defensive-copy checks: neither 2M string nor 2M byte[] nor 500-entry list allocates unboundedly.
        JobTestCase hugeStrCase = JobTestCase.of("huge-str", "Z".repeat(2_000_000));
        JobTestCase hugeByteCase = new JobTestCase("huge-bytes", new byte[2_000_000], Duration.ofSeconds(2));
        assertEquals(JobTestCase.MAX_STDIN_BYTES_PER_TEST + 1, hugeStrCase.stdinBytes().length);
        assertEquals(JobTestCase.MAX_STDIN_BYTES_PER_TEST + 1, hugeByteCase.stdinBytes().length);

        List<JobTestCase> tooManyCases = new ArrayList<>();
        for (int i = 0; i < 500; i++) {
            tooManyCases.add(JobTestCase.of("tc-" + i, ""));
        }
        SandboxJobRequest boundedTooManyReq = new SandboxJobRequest(jobId, 1L, "class Main {}", tooManyCases);
        assertEquals(SandboxJobOrchestrator.MAX_TEST_CASES + 1, boundedTooManyReq.testCases().size());

        List<SandboxJobRequest> invalidBounded = List.of(
                new SandboxJobRequest(jobId, 1L, "class Main {}", List.of(JobTestCase.of(overId, ""))),
                new SandboxJobRequest(jobId, 1L, "class Main {}", List.of(
                        new JobTestCase("ok", overStdin, Duration.ofSeconds(2)))),
                new SandboxJobRequest(jobId, 1L, "class Main {}", List.of(hugeStrCase)),
                new SandboxJobRequest(jobId, 1L, "class Main {}", List.of(hugeByteCase)),
                new SandboxJobRequest(jobId, 1L, "class Main {}", overCumulativeCases),
                boundedTooManyReq
        );

        for (SandboxJobRequest invalid : invalidBounded) {
            SandboxJobResult res = orchestrator.executeJob(invalid);
            assertEquals(JobOutcome.INVALID_INPUT, res.outcome());
            assertEquals(CleanupStatus.NOT_NEEDED, res.cleanupStatus());
        }
        assertEquals(0, deadlineCalls.get());
        verifyNoInteractions(lifecycle, workspace, compiler, execution);

        // Exact boundaries (MAX_TEST_CASE_ID_LENGTH and 8 * 65,536 == 524,288 cumulative) MUST succeed.
        when(lifecycle.create(eq(jobId), eq(1L), same(sharedDeadline))).thenReturn("cid-boundary");
        when(compiler.compile(eq("cid-boundary"), same(sharedDeadline), any()))
                .thenReturn(new CompilationResult(CompilationOutcome.COMPILE_SUCCESS, 0, "", 0, 0, false, List.of("Main.class")));
        when(execution.execute(eq("cid-boundary"), same(sharedDeadline), any(), eq(Duration.ofSeconds(2)), any()))
                .thenReturn(new ExecutionResult(ExecutionOutcome.EXECUTION_SUCCESS, 0, "ok\n", "", "Execution succeeded.", 3, 0, false));

        List<JobTestCase> exactBoundaryCases = new ArrayList<>();
        exactBoundaryCases.add(new JobTestCase(maxId, maxStdin, Duration.ofSeconds(2)));
        for (int i = 1; i < 8; i++) {
            exactBoundaryCases.add(new JobTestCase("cum-ok-" + i, maxStdin, Duration.ofSeconds(2)));
        }

        SandboxJobResult boundaryOk = orchestrator.executeJob(
                new SandboxJobRequest(jobId, 1L, "class Main {}", exactBoundaryCases)
        );
        assertEquals(JobOutcome.COMPLETED, boundaryOk.outcome());
        assertEquals(CleanupStatus.CLEANUP_SUCCEEDED, boundaryOk.cleanupStatus());
        assertEquals(8, boundaryOk.testResults().size());
    }

    @Test
    void classifiesContainerCgroupOom137AsTerminatedOnMemoryLimitWhileJvmHeapOomContinues() {
        JobDeadline deadline = JobDeadline.startNow();
        SandboxJobOrchestrator orchestrator = new SandboxJobOrchestrator(
                lifecycle, workspace, compiler, execution, () -> deadline
        );
        UUID jobId = UUID.randomUUID();
        when(lifecycle.create(eq(jobId), eq(1L), same(deadline))).thenReturn("cid-oom-cg");
        when(compiler.compile(eq("cid-oom-cg"), same(deadline), any()))
                .thenReturn(new CompilationResult(CompilationOutcome.COMPILE_SUCCESS, 0, "", 0, 0, false, List.of("Main.class")));
        when(execution.execute(eq("cid-oom-cg"), same(deadline), any(), any(), any()))
                .thenReturn(new ExecutionResult(ExecutionOutcome.MEMORY_LIMIT_EXCEEDED, 137, "", "",
                        "Memory limit exceeded (container OOM).", 0, 0, false));

        SandboxJobResult cgroupOomRes = orchestrator.executeJob(new SandboxJobRequest(
                jobId, 1L, "class Main {}", List.of(JobTestCase.of("tc-1", ""), JobTestCase.of("tc-2", ""))
        ));

        assertEquals(JobOutcome.TERMINATED_ON_MEMORY_LIMIT, cgroupOomRes.outcome());
        assertEquals(CleanupStatus.CLEANUP_SUCCEEDED, cgroupOomRes.cleanupStatus());
        assertFalse(cgroupOomRes.isCompletedWithoutInfraOrCleanupFailure());
        assertEquals(1, cgroupOomRes.testResults().size());
        assertEquals(ExecutionOutcome.MEMORY_LIMIT_EXCEEDED, cgroupOomRes.testResults().get(0).outcome());
        verify(execution).execute(eq("cid-oom-cg"), same(deadline), any(), any(), any());
        verify(lifecycle).destroyImmediately(eq("cid-oom-cg"), same(deadline));

        // Normal JVM heap OOM (exitCode=1, container healthy) continues to next test case
        SandboxContainerLifecycle localLifecycle = mock(SandboxContainerLifecycle.class);
        SandboxExecutionService localExec = mock(SandboxExecutionService.class);
        SandboxJobOrchestrator heapOrchestrator = new SandboxJobOrchestrator(
                localLifecycle, workspace, compiler, localExec, () -> deadline
        );
        when(localLifecycle.create(eq(jobId), eq(2L), same(deadline))).thenReturn("cid-oom-jvm");
        when(compiler.compile(eq("cid-oom-jvm"), same(deadline), any()))
                .thenReturn(new CompilationResult(CompilationOutcome.COMPILE_SUCCESS, 0, "", 0, 0, false, List.of("Main.class")));
        when(localExec.execute(eq("cid-oom-jvm"), same(deadline), any(), any(), any()))
                .thenReturn(new ExecutionResult(ExecutionOutcome.MEMORY_LIMIT_EXCEEDED, 1, "", "Java heap space",
                        "Memory limit exceeded (JVM heap/memory exhaustion).", 0, 15, false))
                .thenReturn(new ExecutionResult(ExecutionOutcome.EXECUTION_SUCCESS, 0, "ok\n", "",
                        "Execution succeeded.", 3, 0, false));

        SandboxJobResult jvmOomRes = heapOrchestrator.executeJob(new SandboxJobRequest(
                jobId, 2L, "class Main {}", List.of(JobTestCase.of("tc-1", ""), JobTestCase.of("tc-2", ""))
        ));
        assertEquals(JobOutcome.COMPLETED, jvmOomRes.outcome());
        assertEquals(CleanupStatus.CLEANUP_SUCCEEDED, jvmOomRes.cleanupStatus());
        assertEquals(2, jvmOomRes.testResults().size());
        assertEquals(ExecutionOutcome.MEMORY_LIMIT_EXCEEDED, jvmOomRes.testResults().get(0).outcome());
        assertEquals(ExecutionOutcome.EXECUTION_SUCCESS, jvmOomRes.testResults().get(1).outcome());
    }

    @Test
    void preservesCreateTimeoutCleanupAttributionBetweenConfirmedPendingAndFailed() {
        JobDeadline deadline = JobDeadline.startNow();
        SandboxJobOrchestrator orchestrator = new SandboxJobOrchestrator(
                lifecycle, workspace, compiler, execution, () -> deadline
        );
        UUID jobId = UUID.randomUUID();
        SandboxJobRequest req = new SandboxJobRequest(jobId, 1L, "class Main {}", List.of(JobTestCase.of("tc-1", "")));

        when(lifecycle.create(eq(jobId), eq(1L), same(deadline)))
                .thenThrow(new DockerLifecycleException(
                        Reason.LIFECYCLE_TIMEOUT, "create timed out", CreateRecoveryStatus.CONFIRMED_CLEANED, null));
        SandboxJobResult confirmed = orchestrator.executeJob(req);
        assertEquals(JobOutcome.CONTAINER_INIT_FAILED, confirmed.outcome());
        assertEquals(CleanupStatus.CLEANUP_SUCCEEDED, confirmed.cleanupStatus());

        when(lifecycle.create(eq(jobId), eq(1L), same(deadline)))
                .thenThrow(new DockerLifecycleException(
                        Reason.LIFECYCLE_TIMEOUT, "create timed out", CreateRecoveryStatus.PENDING_OR_UNKNOWN, null));
        SandboxJobResult pending = orchestrator.executeJob(req);
        assertEquals(JobOutcome.CONTAINER_INIT_FAILED, pending.outcome());
        assertEquals(CleanupStatus.CLEANUP_PENDING_OR_UNKNOWN, pending.cleanupStatus());

        DockerLifecycleException failedRecoveryEx = new DockerLifecycleException(
                Reason.LIFECYCLE_TIMEOUT, "create timed out", CreateRecoveryStatus.FAILED, null);
        failedRecoveryEx.addSuppressed(new DockerLifecycleException(Reason.CLEANUP_FAILED, "remove failed"));
        when(lifecycle.create(eq(jobId), eq(1L), same(deadline))).thenThrow(failedRecoveryEx);
        SandboxJobResult failed = orchestrator.executeJob(req);
        assertEquals(JobOutcome.CONTAINER_INIT_FAILED, failed.outcome());
        assertEquals(CleanupStatus.CLEANUP_FAILED, failed.cleanupStatus());
        assertTrue(failed.cleanupFailureMessage().contains("remove failed"));
    }

    @Test
    void cleanupCoordinatorCompletesFutureExceptionallyOnErrorAndNeverBlocksWaiters() throws Exception {
        JobDeadline deadline = JobDeadline.startNow();
        CountDownLatch destroyEntered = new CountDownLatch(1);
        CountDownLatch releaseError = new CountDownLatch(1);

        doAnswer(inv -> {
            destroyEntered.countDown();
            assertTrue(releaseError.await(2, TimeUnit.SECONDS));
            throw new AssertionError("simulated fatal error in cleanup");
        }).when(lifecycle).destroyImmediately(eq("cid-err"), same(deadline));

        SandboxJobOrchestrator.CleanupCoordinator coordinator =
                new SandboxJobOrchestrator.CleanupCoordinator(lifecycle, "cid-err", deadline);

        try (ExecutorService pool = Executors.newFixedThreadPool(2)) {
            Future<SandboxJobOrchestrator.CleanupOutcome> primary = pool.submit(() -> coordinator.ensureCleanedUp(true));
            assertTrue(destroyEntered.await(2, TimeUnit.SECONDS));

            // Second caller enters awaitCleanupFuture while primary owns cleanup
            Future<SandboxJobOrchestrator.CleanupOutcome> waiter = pool.submit(() -> coordinator.ensureCleanedUp(false));
            Thread.sleep(30);
            releaseError.countDown();

            ExecutionException primaryEx = assertThrows(ExecutionException.class, () -> primary.get(1, TimeUnit.SECONDS));
            assertTrue(primaryEx.getCause() instanceof AssertionError);
            assertTrue(coordinator.currentFuture().isCompletedExceptionally());

            ExecutionException waiterEx = assertThrows(ExecutionException.class, () -> waiter.get(1, TimeUnit.SECONDS));
            assertTrue(waiterEx.getCause() instanceof AssertionError);
        }
    }

    @Test
    void sandboxJobRequestRejectsNullTestCaseEntriesAndEnforcesImmutableList() {
        UUID jobId = UUID.randomUUID();
        IllegalArgumentException nullEx = assertThrows(
                IllegalArgumentException.class,
                () -> new SandboxJobRequest(
                        jobId,
                        1L,
                        "class Main {}",
                        Arrays.asList(JobTestCase.of("tc-1", ""), null)
                )
        );
        assertTrue(nullEx.getMessage().contains("null"));

        List<JobTestCase> callerList = new ArrayList<>();
        callerList.add(JobTestCase.of("tc-1", "a"));
        SandboxJobRequest req = new SandboxJobRequest(jobId, 1L, "class Main {}", callerList);
        callerList.add(JobTestCase.of("tc-mutated", "b"));

        assertEquals(1, req.testCases().size());
        assertThrows(UnsupportedOperationException.class, () -> req.testCases().add(JobTestCase.of("tc-x", "c")));
    }

    @Test
    void enforcesMax25TestCasesAndForgetsContainerOnlyAfterConfirmedTeardown() {
        assertEquals(25, SandboxJobOrchestrator.MAX_TEST_CASES);
        JobDeadline deadline = JobDeadline.startNow();
        SandboxJobOrchestrator orchestrator = new SandboxJobOrchestrator(
                lifecycle, workspace, compiler, execution, () -> deadline
        );

        // 26 test cases rejected before deadline or container creation
        UUID overJobId = UUID.randomUUID();
        List<JobTestCase> twentySix = new ArrayList<>();
        for (int i = 0; i < 26; i++) {
            twentySix.add(JobTestCase.of("tc-" + i, ""));
        }
        SandboxJobResult rejected = orchestrator.executeJob(
                new SandboxJobRequest(overJobId, 1L, "class Main {}", twentySix));
        assertEquals(JobOutcome.INVALID_INPUT, rejected.outcome());
        verifyNoInteractions(lifecycle, execution);

        // 25 cases succeed and trigger forgetContainer after destroySafely completes
        UUID okJobId = UUID.randomUUID();
        List<JobTestCase> twentyFive = new ArrayList<>();
        for (int i = 0; i < 25; i++) {
            twentyFive.add(JobTestCase.of("tc-" + i, ""));
        }
        when(lifecycle.create(eq(okJobId), eq(2L), same(deadline))).thenReturn("cid-25");
        when(compiler.compile(eq("cid-25"), same(deadline), any()))
                .thenReturn(new CompilationResult(CompilationOutcome.COMPILE_SUCCESS, 0, "", 0, 0, false, List.of("Main.class")));
        when(execution.execute(eq("cid-25"), same(deadline), any(), any(), any()))
                .thenReturn(new ExecutionResult(ExecutionOutcome.EXECUTION_SUCCESS, 0, "", "", "ok", 0, 0, false));

        SandboxJobResult ok = orchestrator.executeJob(
                new SandboxJobRequest(okJobId, 2L, "class Main {}", twentyFive));
        assertEquals(JobOutcome.COMPLETED, ok.outcome());
        assertEquals(CleanupStatus.CLEANUP_SUCCEEDED, ok.cleanupStatus());
        verify(execution).forgetContainer("cid-25");

        // When destroySafely fails, forgetContainer must NOT be called
        UUID failCleanupJob = UUID.randomUUID();
        when(lifecycle.create(eq(failCleanupJob), eq(3L), same(deadline))).thenReturn("cid-fail-clean");
        when(compiler.compile(eq("cid-fail-clean"), same(deadline), any()))
                .thenReturn(new CompilationResult(CompilationOutcome.COMPILE_SUCCESS, 0, "", 0, 0, false, List.of("Main.class")));
        when(execution.execute(eq("cid-fail-clean"), same(deadline), any(), any(), any()))
                .thenReturn(new ExecutionResult(ExecutionOutcome.EXECUTION_SUCCESS, 0, "", "", "ok", 0, 0, false));
        doThrow(new DockerLifecycleException(Reason.CLEANUP_FAILED, "rm failed"))
                .when(lifecycle).destroySafely(eq("cid-fail-clean"), same(deadline));

        SandboxJobResult failedCleanup = orchestrator.executeJob(
                new SandboxJobRequest(failCleanupJob, 3L, "class Main {}", List.of(JobTestCase.of("tc-0", ""))));
        assertEquals(JobOutcome.CLEANUP_FAILED, failedCleanup.outcome());
        verify(execution, never()).forgetContainer("cid-fail-clean");
    }
}
