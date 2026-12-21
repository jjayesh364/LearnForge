package com.assessment.worker.execution;

import com.assessment.worker.execution.ExecResult.TerminationReason;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class SandboxCompilationServiceTest {

    private static final List<String> EXPECTED_JAVAC_CMD = List.of(
            "javac", "-proc:none", "-d", "/workspace/out", "/workspace/src/Main.java"
    );

    private static final List<String> EXPECTED_FIND_CMD = List.of(
            "/usr/bin/find", "/workspace", "-maxdepth", "6", "-type", "f", "-name", "*.class"
    );

    @Mock
    private DockerExecExecutor execExecutor;

    @Test
    void compilesValidSourceWithExactCommandAndStrict10sTimeout() {
        when(execExecutor.execute(eq("cid-1"), eq(EXPECTED_JAVAC_CMD), isNull(), eq(Duration.ofSeconds(10)), any(JobDeadline.class), any()))
                .thenReturn(new ExecResult(TerminationReason.COMPLETED, 0, 0, 0, "", "", ""));
        when(execExecutor.execute(eq("cid-1"), eq(EXPECTED_FIND_CMD), isNull(), eq(Duration.ofSeconds(5)), any(JobDeadline.class), any()))
                .thenReturn(new ExecResult(TerminationReason.COMPLETED, 0, 23, 0,
                        "/workspace/out/Main.class\n", "", "/workspace/out/Main.class\n"));

        AtomicBoolean killed = new AtomicBoolean(false);
        SandboxCompilationService svc = new SandboxCompilationService(execExecutor);
        CompilationResult res = svc.compile("cid-1", () -> killed.set(true));

        assertEquals(CompilationOutcome.COMPILE_SUCCESS, res.outcome());
        assertTrue(res.isSuccess());
        assertEquals(0, res.exitCode());
        assertEquals(List.of("Main.class"), res.generatedClassFiles());
        assertFalse(killed.get());
        verify(execExecutor).execute(eq("cid-1"), eq(EXPECTED_JAVAC_CMD), isNull(), eq(Duration.ofSeconds(10)), any(JobDeadline.class), any());
        verify(execExecutor).execute(eq("cid-1"), eq(EXPECTED_FIND_CMD), isNull(), eq(Duration.ofSeconds(5)), any(JobDeadline.class), any());
    }

    @Test
    void returnsCompileErrorAndSanitizesDiagnosticsOnSyntaxError() {
        String rawStderr = "/workspace/src/Main.java:2: error: ';' expected\n"
                + "internal host D:\\CollegePlatform\\secret or npipe:////./pipe/docker_engine\n";
        when(execExecutor.execute(eq("cid-2"), eq(EXPECTED_JAVAC_CMD), isNull(), eq(Duration.ofSeconds(10)), any(JobDeadline.class), any()))
                .thenReturn(new ExecResult(TerminationReason.COMPLETED, 1, 0, rawStderr.length(), "", rawStderr, ""));

        SandboxCompilationService svc = new SandboxCompilationService(execExecutor);
        CompilationResult res = svc.compile("cid-2", () -> {});

        assertEquals(CompilationOutcome.COMPILE_ERROR, res.outcome());
        assertFalse(res.isSuccess());
        assertEquals(1, res.exitCode());
        assertTrue(res.diagnostics().contains("Main.java:2: error: ';' expected"));
        assertFalse(res.diagnostics().contains("/workspace/src/Main.java"));
        assertFalse(res.diagnostics().contains("D:\\CollegePlatform"));
        assertFalse(res.diagnostics().contains("pipe/docker_engine"));
    }

    @Test
    void returnsCompileErrorWhenMainJavaIsMissing() {
        String missingStderr = "error: file not found: /workspace/src/Main.java\nUsage: javac <options> <source files>\n";
        when(execExecutor.execute(eq("cid-3"), eq(EXPECTED_JAVAC_CMD), isNull(), eq(Duration.ofSeconds(10)), any(JobDeadline.class), any()))
                .thenReturn(new ExecResult(TerminationReason.COMPLETED, 2, 0, missingStderr.length(), "", missingStderr, ""));

        SandboxCompilationService svc = new SandboxCompilationService(execExecutor);
        CompilationResult res = svc.compile("cid-3", () -> {});

        assertEquals(CompilationOutcome.COMPILE_ERROR, res.outcome());
        assertEquals(2, res.exitCode());
        assertTrue(res.diagnostics().contains("error: file not found: Main.java"));
        assertFalse(res.diagnostics().contains("/workspace/src/Main.java"));
    }

    @Test
    void returnsCompileTimeoutWithoutExposingInfraDetails() {
        when(execExecutor.execute(eq("cid-4"), eq(EXPECTED_JAVAC_CMD), isNull(), eq(Duration.ofSeconds(10)), any(JobDeadline.class), any()))
                .thenReturn(new ExecResult(TerminationReason.TIMED_OUT, -1, 10, 0, "partial", "", ""));

        SandboxCompilationService svc = new SandboxCompilationService(execExecutor);
        CompilationResult res = svc.compile("cid-4", () -> {});

        assertEquals(CompilationOutcome.COMPILE_TIMEOUT, res.outcome());
        assertEquals(-1, res.exitCode());
        assertEquals("Compilation timed out after 10 seconds.", res.diagnostics());
    }

    @Test
    void returnsOutputLimitExceededAndMarksTruncated() {
        when(execExecutor.execute(eq("cid-5"), eq(EXPECTED_JAVAC_CMD), isNull(), eq(Duration.ofSeconds(10)), any(JobDeadline.class), any()))
                .thenReturn(new ExecResult(TerminationReason.OUTPUT_LIMIT_EXCEEDED, -1, 200_000, 70_000, "x", "y", ""));

        SandboxCompilationService svc = new SandboxCompilationService(execExecutor);
        CompilationResult res = svc.compile("cid-5", () -> {});

        assertEquals(CompilationOutcome.OUTPUT_LIMIT_EXCEEDED, res.outcome());
        assertTrue(res.outputTruncated());
        assertEquals(200_000L, res.rawStdoutBytes());
        assertEquals(70_000L, res.rawStderrBytes());
        assertTrue(res.diagnostics().contains("262,144"));
    }

    @Test
    void mapsDockerExecFailureToSystemErrorWithoutLeakingInternalErrorText() {
        when(execExecutor.execute(eq("cid-6"), eq(EXPECTED_JAVAC_CMD), isNull(), eq(Duration.ofSeconds(10)), any(JobDeadline.class), any()))
                .thenReturn(new ExecResult(TerminationReason.EXEC_FAILED, -1, 0, 50,
                        "", "NamedPipeSocket docker daemon failure", ""));

        SandboxCompilationService svc = new SandboxCompilationService(execExecutor);
        CompilationResult res = svc.compile("cid-6", () -> {});

        assertEquals(CompilationOutcome.SYSTEM_ERROR, res.outcome());
        assertFalse(res.diagnostics().contains("NamedPipeSocket"));
        assertFalse(res.diagnostics().contains("docker"));
    }

    @Test
    void rejectsClassFilesWrittenOutsideWorkspaceOutAndEscalatesKill() {
        when(execExecutor.execute(eq("cid-7"), eq(EXPECTED_JAVAC_CMD), isNull(), eq(Duration.ofSeconds(10)), any(JobDeadline.class), any()))
                .thenReturn(new ExecResult(TerminationReason.COMPLETED, 0, 0, 0, "", "", ""));
        when(execExecutor.execute(eq("cid-7"), eq(EXPECTED_FIND_CMD), isNull(), eq(Duration.ofSeconds(5)), any(JobDeadline.class), any()))
                .thenReturn(new ExecResult(TerminationReason.COMPLETED, 0, 40, 0,
                        "/workspace/out/Main.class\n/workspace/src/Injected.class\n",
                        "", "/workspace/out/Main.class\n/workspace/src/Injected.class\n"));

        AtomicBoolean killed = new AtomicBoolean(false);
        SandboxCompilationService svc = new SandboxCompilationService(execExecutor);
        CompilationResult res = svc.compile("cid-7", () -> killed.set(true));

        assertEquals(CompilationOutcome.SYSTEM_ERROR, res.outcome());
        assertTrue(res.generatedClassFiles().isEmpty());
        assertTrue(killed.get());
    }

    @Test
    void mapsSignalOrAbnormalCompilerExitCodeToSystemErrorAndKills() {
        when(execExecutor.execute(eq("cid-8"), eq(EXPECTED_JAVAC_CMD), isNull(), eq(Duration.ofSeconds(10)), any(JobDeadline.class), any()))
                .thenReturn(new ExecResult(TerminationReason.COMPLETED, 137, 0, 0, "", "Killed", ""));

        AtomicBoolean killed = new AtomicBoolean(false);
        SandboxCompilationService svc = new SandboxCompilationService(execExecutor);
        CompilationResult res = svc.compile("cid-8", () -> killed.set(true));

        assertEquals(CompilationOutcome.SYSTEM_ERROR, res.outcome());
        assertEquals(137, res.exitCode());
        assertTrue(killed.get());
        assertFalse(res.diagnostics().contains("Killed"));
    }

    @Test
    void capsSanitizedDiagnosticsAt16384BytesAndRejectsTimeoutAbove10s() {
        String hugeErr = "error: " + "A".repeat(25_000);
        String sanitized = SandboxCompilationService.sanitizeDiagnostics(hugeErr, "");
        assertTrue(sanitized.getBytes(StandardCharsets.UTF_8).length <= BoundedOutputCollector.MAX_COMBINED_PERSISTED_BYTES);
        assertTrue(sanitized.endsWith(BoundedOutputCollector.TRUNCATION_MARKER));

        assertThrows(IllegalArgumentException.class,
                () -> new SandboxCompilationService(execExecutor, Duration.ofSeconds(11)));
    }

    @Test
    void compilationAndClassVerificationConsumeSharedDeadlineAndStopAtCutoff() {
        AtomicLong clock = new AtomicLong(100_000_000_000L);
        JobDeadline sharedDeadline = JobDeadline.startWith(clock::get, Duration.ofSeconds(40), Duration.ofSeconds(45));
        clock.addAndGet(Duration.ofSeconds(34).toNanos()); // 6s left before 40s cutoff

        when(execExecutor.execute(eq("cid-dl-1"), eq(EXPECTED_JAVAC_CMD), isNull(), eq(Duration.ofSeconds(6)), eq(sharedDeadline), any()))
                .thenAnswer(inv -> {
                    clock.addAndGet(Duration.ofSeconds(4).toNanos()); // 2s left for class verification
                    return new ExecResult(TerminationReason.COMPLETED, 0, 0, 0, "", "", "");
                });
        when(execExecutor.execute(eq("cid-dl-1"), eq(EXPECTED_FIND_CMD), isNull(), eq(Duration.ofSeconds(2)), eq(sharedDeadline), any()))
                .thenAnswer(inv -> {
                    clock.addAndGet(Duration.ofSeconds(1).toNanos()); // 1s left for execution phase
                    return new ExecResult(TerminationReason.COMPLETED, 0, 25, 0,
                            "/workspace/out/Main.class\n", "", "/workspace/out/Main.class\n");
                });

        SandboxCompilationService svc = new SandboxCompilationService(execExecutor);
        CompilationResult res = svc.compile("cid-dl-1", sharedDeadline, () -> {});

        assertEquals(CompilationOutcome.COMPILE_SUCCESS, res.outcome());
        assertEquals(Duration.ofSeconds(1), sharedDeadline.remainingExecutionBudget());

        // Advance past cutoff and verify compile does NOT start another operation
        clock.addAndGet(Duration.ofSeconds(2).toNanos());
        AtomicBoolean killedExpired = new AtomicBoolean(false);
        CompilationResult skipped = svc.compile("cid-dl-2", sharedDeadline, () -> killedExpired.set(true));
        assertEquals(CompilationOutcome.COMPILE_TIMEOUT, skipped.outcome());
        assertTrue(killedExpired.get());
        verify(execExecutor, never()).execute(eq("cid-dl-2"), any(), any(), any(), any(JobDeadline.class), any());
    }

    @Test
    void skipsClassVerificationAndReturnsCompileTimeoutWhenJavacConsumesCutoff() {
        AtomicLong clock = new AtomicLong(200_000_000_000L);
        JobDeadline sharedDeadline = JobDeadline.startWith(clock::get, Duration.ofSeconds(40), Duration.ofSeconds(45));
        clock.addAndGet(Duration.ofSeconds(35).toNanos()); // 5s left

        when(execExecutor.execute(eq("cid-dl-chk"), eq(EXPECTED_JAVAC_CMD), isNull(), eq(Duration.ofSeconds(5)), eq(sharedDeadline), any()))
                .thenAnswer(inv -> {
                    clock.addAndGet(Duration.ofSeconds(5).toNanos()); // 0ms left right after javac!
                    return new ExecResult(TerminationReason.COMPLETED, 0, 0, 0, "", "", "");
                });

        AtomicBoolean killed = new AtomicBoolean(false);
        SandboxCompilationService svc = new SandboxCompilationService(execExecutor);
        CompilationResult res = svc.compile("cid-dl-chk", sharedDeadline, () -> killed.set(true));

        assertEquals(CompilationOutcome.COMPILE_TIMEOUT, res.outcome());
        assertTrue(killed.get());
        verify(execExecutor, never()).execute(eq("cid-dl-chk"), eq(EXPECTED_FIND_CMD), any(), any(), any(JobDeadline.class), any());
    }
}
