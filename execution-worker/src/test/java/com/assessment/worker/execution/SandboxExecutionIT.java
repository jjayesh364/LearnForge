package com.assessment.worker.execution;

import com.assessment.worker.config.AppArmorMode;
import com.assessment.worker.config.DockerConnectionConfig;
import com.assessment.worker.config.DockerConnectionConfig.ApiNegotiationMode;
import com.assessment.worker.config.SandboxLimitsConfig;
import com.assessment.worker.config.SeccompProfileLoader;
import com.assessment.worker.docker.DockerClientFactory;
import com.assessment.worker.docker.DockerClientFactory.WorkerTransportBundle;
import com.assessment.worker.docker.DockerJavaGateway;
import com.assessment.worker.docker.HardenedSandboxConfigFactory;
import com.assessment.worker.docker.SandboxContainerLifecycle;
import com.github.dockerjava.api.command.InspectContainerResponse;
import com.github.dockerjava.api.exception.NotFoundException;
import org.junit.jupiter.api.Test;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Live Docker Stage 3 integration tests verifying isolated Java 21 execution under exact
 * JVM and cgroup limits, seccomp, read-only FS, no-network, single shared job deadlines,
 * output limits, and fast container cleanup.
 */
class SandboxExecutionIT {

    private static final Logger log = LoggerFactory.getLogger(SandboxExecutionIT.class);

    @Test
    void executesCompiledMainSuccessfullyWithAccurateOutputAndWorkingDir() throws Exception {
        String source = """
                import java.nio.file.Path;
                public class Main {
                    public static void main(String[] args) {
                        System.out.println("cwd=" + Path.of("").toAbsolutePath());
                        System.out.println("procs=" + Runtime.getRuntime().availableProcessors());
                        System.err.println("stderr-line");
                    }
                }
                """;
        withCompiledSandbox(source, (gateway, lifecycle, cid, deadline, execExecutor, compiler, runner) -> {
            Duration beforeExec = deadline.remainingExecutionBudget();
            ExecutionResult res = runner.execute(cid, deadline, () -> lifecycle.destroyImmediately(cid, deadline));
            Duration afterExec = deadline.remainingExecutionBudget();

            assertEquals(ExecutionOutcome.EXECUTION_SUCCESS, res.outcome());
            assertTrue(res.isSuccess());
            assertEquals(0, res.exitCode());
            assertTrue(res.stdoutExcerpt().contains("cwd=/workspace/out"));
            assertTrue(res.stdoutExcerpt().contains("procs=1"));
            assertEquals("stderr-line\n", res.stderrExcerpt().replace("\r\n", "\n"));
            assertTrue(afterExec.compareTo(beforeExec) < 0, "Shared deadline budget must advance monotonically");
        });
    }

    @Test
    void reportsRuntimeErrorOnUnhandledExceptionAndNonZeroExitCode() throws Exception {
        String exceptionSource = """
                public class Main {
                    public static void main(String[] args) {
                        throw new IllegalStateException("boom-runtime");
                    }
                }
                """;
        withCompiledSandbox(exceptionSource, (gateway, lifecycle, cid, deadline, execExecutor, compiler, runner) -> {
            ExecutionResult res = runner.execute(cid, deadline, () -> lifecycle.destroyImmediately(cid, deadline));

            assertEquals(ExecutionOutcome.RUNTIME_ERROR, res.outcome());
            assertFalse(res.isSuccess());
            assertEquals(1, res.exitCode());
            assertTrue(res.stderrExcerpt().contains("IllegalStateException: boom-runtime"));
        });

        String nonZeroSource = """
                public class Main {
                    public static void main(String[] args) {
                        System.out.println("before-exit");
                        System.exit(42);
                    }
                }
                """;
        withCompiledSandbox(nonZeroSource, (gateway, lifecycle, cid, deadline, execExecutor, compiler, runner) -> {
            ExecutionResult res = runner.execute(cid, deadline, () -> lifecycle.destroyImmediately(cid, deadline));

            assertEquals(ExecutionOutcome.RUNTIME_ERROR, res.outcome());
            assertFalse(res.isSuccess());
            assertEquals(42, res.exitCode());
            assertEquals("before-exit\n", res.stdoutExcerpt().replace("\r\n", "\n"));
        });
    }

    @Test
    void terminatesInfiniteLoopAtDefault2SecondTimeout() throws Exception {
        String loopSource = """
                public class Main {
                    public static void main(String[] args) {
                        System.out.println("started");
                        System.out.flush();
                        while (true) {
                            Math.sin(1.0);
                        }
                    }
                }
                """;
        withCompiledSandbox(loopSource, (gateway, lifecycle, cid, deadline, execExecutor, compiler, runner) -> {
            long startNanos = System.nanoTime();
            ExecutionResult res = runner.execute(cid, deadline, () -> lifecycle.destroyImmediately(cid, deadline));
            long elapsedMs = Duration.ofNanos(System.nanoTime() - startNanos).toMillis();

            log.info("Live 2-second infinite loop test terminated in {} ms (outcome={})", elapsedMs, res.outcome());
            assertEquals(ExecutionOutcome.TIME_LIMIT_EXCEEDED, res.outcome());
            assertFalse(res.isSuccess());
            assertEquals(-1, res.exitCode());
            assertTrue(elapsedMs >= 1_800L && elapsedMs < 8_000L, "Unexpected timeout duration ms: " + elapsedMs);
        });
    }

    @Test
    void terminatesImmediatelyWhenCombinedOutputExceeds262144Bytes() throws Exception {
        String floodSource = """
                public class Main {
                    public static void main(String[] args) {
                        String chunk = "X".repeat(4096);
                        while (true) {
                            System.out.println(chunk);
                        }
                    }
                }
                """;
        withCompiledSandbox(floodSource, (gateway, lifecycle, cid, deadline, execExecutor, compiler, runner) -> {
            long startNanos = System.nanoTime();
            ExecutionResult res = runner.execute(cid, deadline, () -> lifecycle.destroyImmediately(cid, deadline));
            long elapsedMs = Duration.ofNanos(System.nanoTime() - startNanos).toMillis();

            log.info("Live output overflow test terminated in {} ms (rawStdout={}, rawStderr={})",
                    elapsedMs, res.rawStdoutBytes(), res.rawStderrBytes());
            assertEquals(ExecutionOutcome.OUTPUT_LIMIT_EXCEEDED, res.outcome());
            assertTrue(res.outputTruncated());
            assertTrue(res.totalRawBytes() > BoundedOutputCollector.MAX_COMBINED_RAW_BYTES);
            assertTrue(res.stdoutExcerpt().length() <= BoundedOutputCollector.MAX_COMBINED_PERSISTED_BYTES);
        });
    }

    @Test
    void classifiesJvmHeapExhaustionReliablyUnderXmx128m() throws Exception {
        String oomSource = """
                public class Main {
                    public static void main(String[] args) {
                        byte[] huge = new byte[200 * 1024 * 1024];
                        System.out.println(huge.length);
                    }
                }
                """;
        withCompiledSandbox(oomSource, (gateway, lifecycle, cid, deadline, execExecutor, compiler, runner) -> {
            ExecutionResult res = runner.execute(cid, deadline, () -> lifecycle.destroyImmediately(cid, deadline));

            log.info("Live memory exhaustion result: outcome={}, exitCode={}, stderr={}",
                    res.outcome(), res.exitCode(), res.stderrExcerpt().trim());
            assertEquals(ExecutionOutcome.MEMORY_LIMIT_EXCEEDED, res.outcome());
            assertFalse(res.isSuccess());
            assertEquals(1, res.exitCode());
        });
    }

    @Test
    void blocksPidExhaustionAndDoesNotMisclassifyAsMemoryLimitExceeded() throws Exception {
        String pidBombSource = """
                import java.util.ArrayList;
                import java.util.List;
                public class Main {
                    public static void main(String[] args) throws Exception {
                        List<Thread> threads = new ArrayList<>();
                        try {
                            for (int i = 0; i < 200; i++) {
                                Thread t = new Thread(() -> {
                                    try { Thread.sleep(5000); } catch (InterruptedException ignored) {}
                                });
                                t.setDaemon(true);
                                t.start();
                                threads.add(t);
                            }
                            System.out.println("unexpectedly-created-all-threads");
                            System.exit(0);
                        } catch (Throwable t) {
                            t.printStackTrace(System.err);
                            System.exit(17);
                        }
                    }
                }
                """;
        withCompiledSandbox(pidBombSource, (gateway, lifecycle, cid, deadline, execExecutor, compiler, runner) -> {
            ExecutionResult res = runner.execute(cid, deadline, () -> lifecycle.destroyImmediately(cid, deadline));

            assertEquals(ExecutionOutcome.RUNTIME_ERROR, res.outcome());
            assertFalse(res.isSuccess());
            assertEquals(17, res.exitCode());
        });
    }

    @Test
    void deniesAllNetworkAccessUnderNetworkNone() throws Exception {
        String networkSource = """
                import java.net.InetSocketAddress;
                import java.net.Socket;
                public class Main {
                    public static void main(String[] args) {
                        try (Socket s = new Socket()) {
                            s.connect(new InetSocketAddress("1.1.1.1", 80), 500);
                            System.out.println("unexpected-network-success");
                        } catch (Throwable t) {
                            t.printStackTrace(System.err);
                            System.exit(19);
                        }
                    }
                }
                """;
        withCompiledSandbox(networkSource, (gateway, lifecycle, cid, deadline, execExecutor, compiler, runner) -> {
            ExecutionResult res = runner.execute(cid, deadline, () -> lifecycle.destroyImmediately(cid, deadline));

            assertEquals(ExecutionOutcome.RUNTIME_ERROR, res.outcome());
            assertEquals(19, res.exitCode());
            assertFalse(res.stdoutExcerpt().contains("unexpected-network-success"));
        });
    }

    @Test
    void enforcesReadOnlyRootFsAndReadOnlyWorkspaceSrcWriteRestrictions() throws Exception {
        String writeAttemptSource = """
                import java.nio.file.Files;
                import java.nio.file.Path;
                public class Main {
                    public static void main(String[] args) {
                        try {
                            Files.writeString(Path.of("/etc/evil.txt"), "nope");
                            System.out.println("unexpected-root-write");
                        } catch (Exception e1) {
                            System.out.println("root-blocked=" + e1.getClass().getSimpleName());
                        }
                        try {
                            Files.writeString(Path.of("/workspace/src/Main.java"), "tampered");
                            System.out.println("unexpected-src-write");
                        } catch (Exception e2) {
                            System.out.println("src-blocked=" + e2.getClass().getSimpleName());
                        }
                    }
                }
                """;
        withCompiledSandbox(writeAttemptSource, (gateway, lifecycle, cid, deadline, execExecutor, compiler, runner) -> {
            ExecutionResult res = runner.execute(cid, deadline, () -> lifecycle.destroyImmediately(cid, deadline));

            assertEquals(ExecutionOutcome.EXECUTION_SUCCESS, res.outcome());
            assertTrue(res.stdoutExcerpt().contains("root-blocked="));
            assertTrue(res.stdoutExcerpt().contains("src-blocked="));
            assertFalse(res.stdoutExcerpt().contains("unexpected-"));
        });
    }

    @Test
    void failsCleanlyWhenCompiledClassIsMissingOrCorrupt() throws Exception {
        // 1. Missing Main.class
        withWorkspaceDirsOnly((gateway, lifecycle, cid, deadline, execExecutor, runner) -> {
            ExecutionResult res = runner.execute(cid, deadline, () -> lifecycle.destroyImmediately(cid, deadline));

            assertEquals(ExecutionOutcome.RUNTIME_ERROR, res.outcome());
            assertFalse(res.isSuccess());
            assertTrue(res.exitCode() != 0);
        });

        // 2. Corrupt Main.class uploaded into /workspace/out
        withWorkspaceDirsOnly((gateway, lifecycle, cid, deadline, execExecutor, runner) -> {
            byte[] badClassTar = SandboxWorkspaceService.buildSingleFileTar(
                    "Main.class", "not-valid-java-bytecode".getBytes()
            );
            ExecResult tarUpload = execExecutor.execute(
                    cid,
                    List.of("/bin/tar", "-m", "-xf", "-", "-C", SandboxWorkspaceService.WORKSPACE_OUT),
                    badClassTar,
                    Duration.ofSeconds(5),
                    () -> lifecycle.destroyImmediately(cid, deadline)
            );
            assertEquals(0, tarUpload.exitCode());

            ExecutionResult res = runner.execute(cid, deadline, () -> lifecycle.destroyImmediately(cid, deadline));
            assertEquals(ExecutionOutcome.RUNTIME_ERROR, res.outcome());
            assertFalse(res.isSuccess());
            assertTrue(res.exitCode() != 0);
        });
    }

    @Test
    void sharesSingleDeadlineAcrossMultipleRunsCapsCutoffAndBlocksPostCutoffOperations() throws Exception {
        String multiAndLoopSource = """
                public class Main {
                    public static void main(String[] args) {
                        System.out.println("ok");
                    }
                }
                """;
        withCompiledSandbox(multiAndLoopSource, (gateway, lifecycle, cid, sharedDeadline, execExecutor, compiler, runner) -> {
            // Multiple runs on the same shared JobDeadline cumulatively consume the 40s budget
            Duration budgetBeforeRuns = sharedDeadline.remainingExecutionBudget();
            assertTrue(budgetBeforeRuns.compareTo(JobDeadline.EXECUTION_CUTOFF) < 0,
                    "Container setup, workspace, and compilation must already have consumed part of 40s budget");

            ExecutionResult run1 = runner.execute(cid, sharedDeadline, () -> lifecycle.destroyImmediately(cid, sharedDeadline));
            assertEquals(ExecutionOutcome.EXECUTION_SUCCESS, run1.outcome());
            Duration afterRun1 = sharedDeadline.remainingExecutionBudget();
            assertTrue(afterRun1.compareTo(budgetBeforeRuns) < 0);

            ExecutionResult run2 = runner.execute(cid, sharedDeadline, () -> lifecycle.destroyImmediately(cid, sharedDeadline));
            assertEquals(ExecutionOutcome.EXECUTION_SUCCESS, run2.outcome());
            Duration afterRun2 = sharedDeadline.remainingExecutionBudget();
            assertTrue(afterRun2.compareTo(afterRun1) < 0);
        });

        // Verify short remaining cutoff caps infinite loop AND prevents any post-cutoff compile/exec
        String loopSource = """
                public class Main {
                    public static void main(String[] args) {
                        while (true) {}
                    }
                }
                """;
        withCompiledSandbox(loopSource, (gateway, lifecycle, cid, deadline, execExecutor, compiler, runner) -> {
            JobDeadline shortRemaining = JobDeadline.startNow(Duration.ofMillis(500), Duration.ofSeconds(10));
            long t0 = System.nanoTime();
            ExecutionResult capped = runner.execute(cid, shortRemaining, () -> lifecycle.destroyImmediately(cid, shortRemaining));
            long elapsedMs = Duration.ofNanos(System.nanoTime() - t0).toMillis();

            log.info("Short remaining job deadline capped test in {} ms (remainingAbsolute={})",
                    elapsedMs, shortRemaining.remainingAbsoluteBudget().toMillis());
            assertEquals(ExecutionOutcome.TIME_LIMIT_EXCEEDED, capped.outcome());
            assertTrue(elapsedMs < 4_000L, "Immediate kill should cap well under 4s total: " + elapsedMs);
            assertTrue(shortRemaining.remainingAbsoluteBudget().toMillis() >= 4_000L);

            CompilationResult postCutoffCompile = compiler.compile(cid, shortRemaining, () -> lifecycle.destroyImmediately(cid, shortRemaining));
            assertEquals(CompilationOutcome.COMPILE_TIMEOUT, postCutoffCompile.outcome());

            ExecutionResult postCutoffExec = runner.execute(cid, shortRemaining, () -> lifecycle.destroyImmediately(cid, shortRemaining));
            assertEquals(ExecutionOutcome.TIME_LIMIT_EXCEEDED, postCutoffExec.outcome());
            assertTrue(postCutoffExec.statusMessage().contains("40-second job execution cutoff reached"));
        });
    }

    @FunctionalInterface
    private interface CompiledSandboxBody {
        void run(
                DockerJavaGateway gateway,
                SandboxContainerLifecycle lifecycle,
                String cid,
                JobDeadline deadline,
                DockerExecExecutor exec,
                SandboxCompilationService compiler,
                SandboxExecutionService runner
        ) throws Exception;
    }

    @FunctionalInterface
    private interface EmptySandboxBody {
        void run(
                DockerJavaGateway gateway,
                SandboxContainerLifecycle lifecycle,
                String cid,
                JobDeadline deadline,
                DockerExecExecutor exec,
                SandboxExecutionService runner
        ) throws Exception;
    }

    private static void withCompiledSandbox(String source, CompiledSandboxBody body) throws Exception {
        withWorkspaceDirsOnly((gateway, lifecycle, cid, deadline, execExecutor, runner) -> {
            new SandboxWorkspaceService(execExecutor)
                    .prepareWorkspace(cid, source, deadline, () -> lifecycle.destroyImmediately(cid, deadline));
            SandboxCompilationService compiler = new SandboxCompilationService(execExecutor);
            CompilationResult compileRes = compiler.compile(cid, deadline, () -> lifecycle.destroyImmediately(cid, deadline));
            assertTrue(compileRes.isSuccess(), "Expected test fixture to compile: " + compileRes.diagnostics());

            body.run(gateway, lifecycle, cid, deadline, execExecutor, compiler, runner);
        });
    }

    private static void withWorkspaceDirsOnly(EmptySandboxBody body) throws Exception {
        DockerConnectionConfig cfg = DockerConnectionConfig.fromEnvironment(
                Map.of(
                        "WORKER_DOCKER_API_MODE", ApiNegotiationMode.EXPLICIT_1_44.name(),
                        "WORKER_DOCKER_RESPONSE_TIMEOUT_MS", "10000",
                        "WORKER_INSTANCE_ID", "it-exec-" + UUID.randomUUID()
                ),
                Path.of(System.getProperty("user.home")),
                System.getProperty("os.name", ""),
                Files::exists
        );
        SandboxLimitsConfig limits = SandboxLimitsConfig.standardM2Defaults();
        HardenedSandboxConfigFactory configFactory = new HardenedSandboxConfigFactory(
                cfg, limits, AppArmorMode.WSL2_DEV_DISABLED, SeccompProfileLoader.loadFromEnvironment(Map.of())
        );

        UUID jobId = UUID.randomUUID();
        JobDeadline jobDeadline = JobDeadline.startNow();
        String containerId = null;
        try (WorkerTransportBundle bundle = DockerClientFactory.createTransportBundle(cfg);
             DockerJavaGateway gateway = new DockerJavaGateway(bundle);
             SandboxContainerLifecycle lifecycle = new SandboxContainerLifecycle(
                     gateway, cfg, limits, AppArmorMode.WSL2_DEV_DISABLED, configFactory)) {

            containerId = lifecycle.create(jobId, 1L, jobDeadline);
            String cid = containerId;
            lifecycle.start(cid, jobDeadline);
            InspectContainerResponse inspected = lifecycle.inspectAndVerify(cid, jobId, 1L, jobDeadline);
            assertTrue(Boolean.TRUE.equals(inspected.getState().getRunning()));

            DockerExecExecutor execExecutor = new DockerExecExecutor(gateway);
            ExecResult mkdir = execExecutor.execute(
                    cid,
                    List.of("/bin/mkdir", "-p", SandboxWorkspaceService.WORKSPACE_SRC, SandboxWorkspaceService.WORKSPACE_OUT),
                    null,
                    jobDeadline.capToExecutionBudget(Duration.ofSeconds(5)),
                    () -> lifecycle.destroyImmediately(cid, jobDeadline)
            );
            assertEquals(0, mkdir.exitCode());

            SandboxExecutionService runner = new SandboxExecutionService(execExecutor, gateway, lifecycle);
            body.run(gateway, lifecycle, cid, jobDeadline, execExecutor, runner);

            lifecycle.destroySafely(cid, jobDeadline);
            assertThrows(NotFoundException.class, () -> gateway.inspectContainer(cid));
            containerId = null;
        } finally {
            if (containerId != null) {
                try (WorkerTransportBundle cleanupBundle = DockerClientFactory.createTransportBundle(cfg);
                     DockerJavaGateway cleanupGateway = new DockerJavaGateway(cleanupBundle)) {
                    cleanupGateway.removeContainer(containerId, true, true);
                } catch (RuntimeException ignored) {
                    // Best-effort cleanup
                }
            }
        }
    }
}
