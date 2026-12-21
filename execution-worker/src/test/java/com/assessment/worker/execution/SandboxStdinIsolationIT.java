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
import com.github.dockerjava.api.exception.NotFoundException;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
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
 * Live Docker Stage 5.3 integration tests verifying trusted {@code 65533:65533} bootstrap/input staging
 * under {@code /sandbox-io}, tamper resistance against {@code 65534:65534} student code, standard Java stdin
 * behavior, cross-test isolation, failure/OOM/timeout stale-input safety, and clean container removal.
 *
 * <p>Executed on Windows Docker Desktop ({@code npipe://}) with explicit {@link AppArmorMode#WSL2_DEV_DISABLED};
 * does not establish Linux AppArmor/seccomp/cgroup v2 production enforcement.</p>
 */
class SandboxStdinIsolationIT {

    @Test
    void deliversStandardJavaStdinAndEnforcesTamperResistanceAgainst65534StudentCode() throws Exception {
        String source = """
                import java.io.BufferedReader;
                import java.io.File;
                import java.io.FileOutputStream;
                import java.io.InputStreamReader;
                import java.nio.file.Files;
                import java.nio.file.Path;
                import java.nio.file.attribute.PosixFilePermissions;
                import java.util.Scanner;

                public class Main {
                    public static void main(String[] args) throws Exception {
                        byte[] raw = System.in.readAllBytes();
                        String asStr = new String(raw);
                        System.out.println("readAllBytes=" + asStr.trim());

                        // Tamper attempts on /sandbox-io/in using File and Files APIs
                        File inFile = new File("/sandbox-io/in");
                        Path inPath = Path.of("/sandbox-io/in");
                        System.out.println("inSetWritable=" + inFile.setWritable(true, false));
                        System.out.println("inSetReadable0=" + inFile.setReadable(false, false));
                        System.out.println("inDelete=" + inFile.delete());
                        System.out.println("inRename=" + inFile.renameTo(new File("/tmp/stolen")));

                        try {
                            Files.setPosixFilePermissions(inPath, PosixFilePermissions.fromString("rw-rw-rw-"));
                            System.out.println("unexpected-in-chmod");
                        } catch (Exception expected) {
                            System.out.println("inChmodBlocked=" + expected.getClass().getSimpleName());
                        }
                        try (FileOutputStream fos = new FileOutputStream(inFile, true)) {
                            fos.write('X');
                            System.out.println("unexpected-in-fos");
                        } catch (Exception expected) {
                            System.out.println("inFosBlocked=" + expected.getClass().getSimpleName());
                        }
                        try {
                            Files.writeString(inPath, "tampered");
                            System.out.println("unexpected-in-write");
                        } catch (Exception expected) {
                            System.out.println("inWriteBlocked=" + expected.getClass().getSimpleName());
                        }
                        try {
                            Files.delete(inPath);
                            System.out.println("unexpected-in-delete");
                        } catch (Exception expected) {
                            System.out.println("inFilesDeleteBlocked=" + expected.getClass().getSimpleName());
                        }
                        try {
                            Files.move(inPath, Path.of("/tmp/moved-in"));
                            System.out.println("unexpected-in-move");
                        } catch (Exception expected) {
                            System.out.println("inMoveBlocked=" + expected.getClass().getSimpleName());
                        }
                        try {
                            Files.writeString(Path.of("/sandbox-io/newfile"), "x");
                            System.out.println("unexpected-sandboxio-create");
                        } catch (Exception expected) {
                            System.out.println("sandboxIoCreateBlocked=" + expected.getClass().getSimpleName());
                        }

                        // Tamper attempts on /sandbox-io/bootstrap directory and class (File and Files APIs)
                        File bootDir = new File("/sandbox-io/bootstrap/com/assessment/worker/sandbox");
                        Path bootClass = Path.of("/sandbox-io/bootstrap/com/assessment/worker/sandbox/SandboxStdinBootstrap.class");
                        File bootClassFile = bootClass.toFile();
                        try {
                            System.out.println("bootCreateNewFile=" + new File(bootDir, "Evil.class").createNewFile());
                        } catch (Exception expected) {
                            System.out.println("bootCreateNewFileBlocked=" + expected.getClass().getSimpleName());
                        }
                        System.out.println("bootSetWritable=" + bootClassFile.setWritable(true, false));
                        System.out.println("bootDelete=" + bootClassFile.delete());
                        System.out.println("bootRename=" + bootClassFile.renameTo(new File("/tmp/stolen-boot.class")));
                        try (FileOutputStream fos = new FileOutputStream(bootClassFile, true)) {
                            fos.write('X');
                            System.out.println("unexpected-bootclass-fos");
                        } catch (Exception expected) {
                            System.out.println("bootClassFosBlocked=" + expected.getClass().getSimpleName());
                        }
                        try {
                            Files.setPosixFilePermissions(bootClass, PosixFilePermissions.fromString("rw-rw-rw-"));
                            System.out.println("unexpected-bootclass-chmod");
                        } catch (Exception expected) {
                            System.out.println("bootClassChmodBlocked=" + expected.getClass().getSimpleName());
                        }
                        try {
                            Files.writeString(bootDir.toPath().resolve("Evil2.class"), "x");
                            System.out.println("unexpected-boot-write");
                        } catch (Exception expected) {
                            System.out.println("bootDirBlocked=" + expected.getClass().getSimpleName());
                        }
                        try {
                            Files.writeString(bootClass, "corrupt");
                            System.out.println("unexpected-bootclass-write");
                        } catch (Exception expected) {
                            System.out.println("bootClassBlocked=" + expected.getClass().getSimpleName());
                        }
                        try {
                            Files.delete(bootClass);
                            System.out.println("unexpected-bootclass-delete");
                        } catch (Exception expected) {
                            System.out.println("bootClassDeleteBlocked=" + expected.getClass().getSimpleName());
                        }
                    }
                }
                """;

        withCompiledSandbox(source, (gateway, lifecycle, cid, deadline, execExecutor, runner) -> {
            ExecutionResult res = runner.execute(
                    cid, deadline, "trusted-input\n".getBytes(StandardCharsets.UTF_8),
                    Duration.ofSeconds(4), () -> lifecycle.destroyImmediately(cid, deadline));

            assertEquals(ExecutionOutcome.EXECUTION_SUCCESS, res.outcome(),
                    "status=" + res.statusMessage() + ", stderr=" + res.stderrExcerpt());
            String out = res.stdoutExcerpt();
            assertTrue(out.contains("readAllBytes=trusted-input"));
            assertTrue(out.contains("inSetWritable=false"));
            assertTrue(out.contains("inSetReadable0=false"));
            assertTrue(out.contains("inDelete=false"));
            assertTrue(out.contains("inRename=false"));
            assertTrue(out.contains("inChmodBlocked="));
            assertTrue(out.contains("inFosBlocked="));
            assertTrue(out.contains("inWriteBlocked="));
            assertTrue(out.contains("inFilesDeleteBlocked="));
            assertTrue(out.contains("inMoveBlocked="));
            assertTrue(out.contains("sandboxIoCreateBlocked="));
            assertTrue(out.contains("bootCreateNewFileBlocked=") || out.contains("bootCreateNewFile=false"));
            assertTrue(out.contains("bootSetWritable=false"));
            assertTrue(out.contains("bootDelete=false"));
            assertTrue(out.contains("bootRename=false"));
            assertTrue(out.contains("bootClassFosBlocked="));
            assertTrue(out.contains("bootClassChmodBlocked="));
            assertTrue(out.contains("bootDirBlocked="));
            assertTrue(out.contains("bootClassBlocked="));
            assertTrue(out.contains("bootClassDeleteBlocked="));
            assertFalse(out.contains("unexpected-"));
            assertFalse(out.contains("bootCreateNewFile=true"));

            // Also verify no stale /sandbox-io/in left behind right after test completion
            assertStagedInputAbsent(execExecutor, cid, deadline);
        });

        // Verify Scanner, BufferedReader, System.in.read(), and readAllBytes() individually
        String directModes = """
                import java.io.BufferedReader;
                import java.io.InputStreamReader;
                import java.util.Scanner;
                public class Main {
                    public static void main(String[] args) throws Exception {
                        int first = System.in.read();
                        if (first == 'S') {
                            Scanner sc = new Scanner(System.in);
                            System.out.println("scanner=" + sc.nextLine());
                        } else if (first == 'B') {
                            BufferedReader br = new BufferedReader(new InputStreamReader(System.in));
                            String l1 = br.readLine();
                            String l2 = br.readLine();
                            System.out.println("br=" + l1 + "|" + (l2 == null ? "<EOF>" : l2));
                        } else if (first == 'R') {
                            byte[] rest = System.in.readAllBytes();
                            System.out.println("raw=" + new String(rest).trim());
                        } else if (first == -1) {
                            System.out.println("empty-eof");
                        }
                    }
                }
                """;
        withCompiledSandbox(directModes, (gateway, lifecycle, cid, deadline, execExecutor, runner) -> {
            ExecutionResult scRes = runner.execute(
                    cid, deadline, "Shello scanner\n".getBytes(StandardCharsets.UTF_8),
                    Duration.ofSeconds(3), () -> lifecycle.destroyImmediately(cid, deadline));
            assertEquals(ExecutionOutcome.EXECUTION_SUCCESS, scRes.outcome());
            assertEquals("scanner=hello scanner\n", scRes.stdoutExcerpt().replace("\r\n", "\n"));

            ExecutionResult brRes = runner.execute(
                    cid, deadline, "Bhello reader\n".getBytes(StandardCharsets.UTF_8),
                    Duration.ofSeconds(3), () -> lifecycle.destroyImmediately(cid, deadline));
            assertEquals(ExecutionOutcome.EXECUTION_SUCCESS, brRes.outcome());
            assertEquals("br=hello reader|<EOF>\n", brRes.stdoutExcerpt().replace("\r\n", "\n"));

            ExecutionResult rawRes = runner.execute(
                    cid, deadline, "Rline1\nline2\n".getBytes(StandardCharsets.UTF_8),
                    Duration.ofSeconds(3), () -> lifecycle.destroyImmediately(cid, deadline));
            assertEquals(ExecutionOutcome.EXECUTION_SUCCESS, rawRes.outcome());
            assertEquals("raw=line1\nline2\n", rawRes.stdoutExcerpt().replace("\r\n", "\n"));
        });
    }

    @Test
    void enforcesCrossTestIsolationBetweenSequentialEmptyAndNonEmptyRuns() throws Exception {
        String isolationSource = """
                import java.io.BufferedReader;
                import java.io.InputStreamReader;
                import java.nio.file.Files;
                import java.nio.file.Path;

                public class Main {
                    public static void main(String[] args) throws Exception {
                        boolean stagedFileExists = Files.exists(Path.of("/sandbox-io/in"));
                        BufferedReader br = new BufferedReader(new InputStreamReader(System.in));
                        String line = br.readLine();
                        System.out.println("exists=" + stagedFileExists + "|line=" + (line == null ? "<EOF>" : line));
                    }
                }
                """;

        withCompiledSandbox(isolationSource, (gateway, lifecycle, cid, deadline, execExecutor, runner) -> {
            // Test 1: Non-empty Test A
            ExecutionResult testA = runner.execute(
                    cid, deadline, "secret-test-A\n".getBytes(StandardCharsets.UTF_8),
                    Duration.ofSeconds(3), () -> lifecycle.destroyImmediately(cid, deadline));
            assertEquals(ExecutionOutcome.EXECUTION_SUCCESS, testA.outcome());
            assertEquals("exists=true|line=secret-test-A\n", testA.stdoutExcerpt().replace("\r\n", "\n"));

            // Test 2: Non-empty Test B must only see B (never A)
            ExecutionResult testB = runner.execute(
                    cid, deadline, "test-B\n".getBytes(StandardCharsets.UTF_8),
                    Duration.ofSeconds(3), () -> lifecycle.destroyImmediately(cid, deadline));
            assertEquals(ExecutionOutcome.EXECUTION_SUCCESS, testB.outcome());
            assertEquals("exists=true|line=test-B\n", testB.stdoutExcerpt().replace("\r\n", "\n"));

            // Test 3: Empty stdin after non-empty stdin sees immediate /dev/null EOF & no /sandbox-io/in
            ExecutionResult emptyAfterNonEmpty = runner.execute(
                    cid, deadline, null, Duration.ofSeconds(3), () -> lifecycle.destroyImmediately(cid, deadline));
            assertEquals(ExecutionOutcome.EXECUTION_SUCCESS, emptyAfterNonEmpty.outcome());
            assertEquals("exists=false|line=<EOF>\n", emptyAfterNonEmpty.stdoutExcerpt().replace("\r\n", "\n"));

            // Test 4: Non-empty stdin after empty stdin receives only its own input
            ExecutionResult nonEmptyAfterEmpty = runner.execute(
                    cid, deadline, "test-after-empty\n".getBytes(StandardCharsets.UTF_8),
                    Duration.ofSeconds(3), () -> lifecycle.destroyImmediately(cid, deadline));
            assertEquals(ExecutionOutcome.EXECUTION_SUCCESS, nonEmptyAfterEmpty.outcome());
            assertEquals("exists=true|line=test-after-empty\n",
                    nonEmptyAfterEmpty.stdoutExcerpt().replace("\r\n", "\n"));

            assertStagedInputAbsent(execExecutor, cid, deadline);
        });
    }

    @Test
    void clearsStaleInputAfterFailuresAndPreservesRuntimeExitJvmOomTimeoutOverflowAndCgroupOom() throws Exception {
        // 1. RuntimeException, System.exit(42), JVM OOM preserve exact classification AND clear /sandbox-io/in
        String outcomeSource = """
                import java.io.BufferedReader;
                import java.io.InputStreamReader;
                public class Main {
                    public static void main(String[] args) throws Exception {
                        String cmd = new BufferedReader(new InputStreamReader(System.in)).readLine();
                        switch (cmd) {
                            case "throw" -> throw new IllegalStateException("boom-via-bootstrap");
                            case "exit42" -> System.exit(42);
                            case "jvmoom" -> {
                                byte[] huge = new byte[200 * 1024 * 1024];
                                System.out.println(huge.length);
                            }
                            default -> System.out.println("ok:" + cmd);
                        }
                    }
                }
                """;
        withCompiledSandbox(outcomeSource, (gateway, lifecycle, cid, deadline, execExecutor, runner) -> {
            ExecutionResult exRes = runner.execute(
                    cid, deadline, "throw\n".getBytes(StandardCharsets.UTF_8),
                    Duration.ofSeconds(3), () -> lifecycle.destroyImmediately(cid, deadline));
            assertEquals(ExecutionOutcome.RUNTIME_ERROR, exRes.outcome());
            assertEquals(1, exRes.exitCode());
            assertTrue(exRes.stderrExcerpt().contains("IllegalStateException: boom-via-bootstrap"));
            assertStagedInputAbsent(execExecutor, cid, deadline);

            ExecutionResult exitRes = runner.execute(
                    cid, deadline, "exit42\n".getBytes(StandardCharsets.UTF_8),
                    Duration.ofSeconds(3), () -> lifecycle.destroyImmediately(cid, deadline));
            assertEquals(ExecutionOutcome.RUNTIME_ERROR, exitRes.outcome());
            assertEquals(42, exitRes.exitCode());
            assertStagedInputAbsent(execExecutor, cid, deadline);

            ExecutionResult oomRes = runner.execute(
                    cid, deadline, "jvmoom\n".getBytes(StandardCharsets.UTF_8),
                    Duration.ofSeconds(3), () -> lifecycle.destroyImmediately(cid, deadline));
            assertEquals(ExecutionOutcome.MEMORY_LIMIT_EXCEEDED, oomRes.outcome());
            assertEquals(1, oomRes.exitCode());
            assertStagedInputAbsent(execExecutor, cid, deadline);
        });

        // 2. Timeout with non-empty stdin destroys container cleanly (no stale input or leftover container)
        String timeoutOverflowSource = """
                import java.io.BufferedReader;
                import java.io.InputStreamReader;
                public class Main {
                    public static void main(String[] args) throws Exception {
                        String cmd = new BufferedReader(new InputStreamReader(System.in)).readLine();
                        if ("loop".equals(cmd)) {
                            while (true) {}
                        } else if ("flood".equals(cmd)) {
                            String chunk = "Z".repeat(4096);
                            while (true) {
                                System.out.println(chunk);
                            }
                        }
                    }
                }
                """;
        withOrchestratedJob(timeoutOverflowSource, List.of(JobTestCase.of("tc-loop", "loop\n", Duration.ofMillis(700))),
                res -> {
                    assertEquals(JobOutcome.TERMINATED_ON_TEST_TIMEOUT, res.outcome());
                    assertEquals(CleanupStatus.CLEANUP_SUCCEEDED, res.cleanupStatus());
                });
        withOrchestratedJob(timeoutOverflowSource, List.of(JobTestCase.of("tc-flood", "flood\n", Duration.ofSeconds(2))),
                res -> {
                    assertEquals(JobOutcome.TERMINATED_ON_OUTPUT_LIMIT, res.outcome());
                    assertEquals(CleanupStatus.CLEANUP_SUCCEEDED, res.cleanupStatus());
                });

        // 3. Cgroup OOM under bootstrap with non-empty stdin
        String cgroupOomSource = """
                import java.io.BufferedReader;
                import java.io.InputStreamReader;
                import java.nio.ByteBuffer;
                import java.nio.file.Files;
                import java.nio.file.Path;
                import java.util.ArrayList;
                import java.util.List;
                import java.util.zip.Inflater;
                public class Main {
                    public static void main(String[] args) throws Exception {
                        String cmd = new BufferedReader(new InputStreamReader(System.in)).readLine();
                        if ("cgroup".equals(cmd)) {
                            List<byte[]> heap = new ArrayList<>();
                            for (int b = 0; b < 8; b++) {
                                byte[] chunk = new byte[10 * 1024 * 1024];
                                for (int i = 0; i < chunk.length; i += 4096) chunk[i] = 1;
                                heap.add(chunk);
                            }
                            List<ByteBuffer> direct = new ArrayList<>();
                            for (int b = 0; b < 11; b++) {
                                ByteBuffer buf = ByteBuffer.allocateDirect(10 * 1024 * 1024);
                                for (int i = 0; i < buf.capacity(); i += 4096) buf.put(i, (byte) 1);
                                direct.add(buf);
                            }
                            List<Inflater> nativeStreams = new ArrayList<>();
                            for (int i = 0; i < 4000; i++) {
                                Inflater inf = new Inflater();
                                inf.setInput(new byte[1024]);
                                nativeStreams.add(inf);
                            }
                            for (int f = 0; f < 10; f++) {
                                Files.write(Path.of("/tmp/fill-" + f + ".bin"), new byte[1024 * 1024]);
                            }
                            System.out.println(heap.size() + ":" + direct.size() + ":" + nativeStreams.size());
                        }
                    }
                }
                """;
        withOrchestratedJob(cgroupOomSource, List.of(JobTestCase.of("tc-cgroup-oom", "cgroup\n", Duration.ofSeconds(2))),
                res -> {
                    assertEquals(JobOutcome.TERMINATED_ON_MEMORY_LIMIT, res.outcome(),
                            "Expected TERMINATED_ON_MEMORY_LIMIT but got " + res.outcome() + " (" + res.statusMessage() + ")");
                    assertEquals(CleanupStatus.CLEANUP_SUCCEEDED, res.cleanupStatus());
                    assertEquals(1, res.testResults().size());
                    assertEquals(ExecutionOutcome.MEMORY_LIMIT_EXCEEDED, res.testResults().get(0).outcome());
                    assertEquals(137, res.testResults().get(0).executionResult().exitCode());
                });
    }

    private static void assertStagedInputAbsent(DockerExecExecutor execExecutor, String cid, JobDeadline deadline) {
        ExecResult check = execExecutor.executeAsUser(
                cid,
                DockerExecExecutor.TRUSTED_STAGING_USER,
                List.of("/usr/bin/test", "!", "-e", SandboxStdinStagingService.STAGED_STDIN_PATH),
                null,
                null,
                Duration.ofSeconds(2),
                deadline,
                () -> {}
        );
        assertEquals(0, check.exitCode(), "Expected /sandbox-io/in to be cleared");
    }

    private static void withOrchestratedJob(
            String source,
            List<JobTestCase> cases,
            java.util.function.Consumer<SandboxJobResult> verifier
    ) throws Exception {
        DockerConnectionConfig cfg = newConfig();
        SandboxLimitsConfig limits = SandboxLimitsConfig.standardM2Defaults();
        HardenedSandboxConfigFactory configFactory = new HardenedSandboxConfigFactory(
                cfg, limits, AppArmorMode.WSL2_DEV_DISABLED, SeccompProfileLoader.loadFromEnvironment(Map.of()));
        try (WorkerTransportBundle bundle = DockerClientFactory.createTransportBundle(cfg);
             DockerJavaGateway gateway = new DockerJavaGateway(bundle);
             SandboxContainerLifecycle lifecycle = new SandboxContainerLifecycle(
                     gateway, cfg, limits, AppArmorMode.WSL2_DEV_DISABLED, configFactory)) {
            DockerExecExecutor exec = new DockerExecExecutor(gateway);
            SandboxJobOrchestrator orchestrator = new SandboxJobOrchestrator(
                    lifecycle,
                    new SandboxWorkspaceService(exec),
                    new SandboxCompilationService(exec),
                    new SandboxExecutionService(exec, gateway, lifecycle)
            );
            UUID jobId = UUID.randomUUID();
            SandboxJobResult res = orchestrator.executeJob(new SandboxJobRequest(jobId, 1L, source, cases));
            verifier.accept(res);
            long remaining = gateway.listSandboxContainers().stream()
                    .filter(c -> c.getLabels() != null
                            && jobId.toString().equals(c.getLabels().get(DockerJavaGateway.JOB_ID_LABEL_KEY)))
                    .count();
            assertEquals(0L, remaining);
        }
    }

    @FunctionalInterface
    private interface CompiledBody {
        void run(
                DockerJavaGateway gateway,
                SandboxContainerLifecycle lifecycle,
                String cid,
                JobDeadline deadline,
                DockerExecExecutor execExecutor,
                SandboxExecutionService runner
        ) throws Exception;
    }

    private static void withCompiledSandbox(String source, CompiledBody body) throws Exception {
        DockerConnectionConfig cfg = newConfig();
        SandboxLimitsConfig limits = SandboxLimitsConfig.standardM2Defaults();
        HardenedSandboxConfigFactory configFactory = new HardenedSandboxConfigFactory(
                cfg, limits, AppArmorMode.WSL2_DEV_DISABLED, SeccompProfileLoader.loadFromEnvironment(Map.of()));
        UUID jobId = UUID.randomUUID();
        JobDeadline deadline = JobDeadline.startNow();
        String containerId = null;

        try (WorkerTransportBundle bundle = DockerClientFactory.createTransportBundle(cfg);
             DockerJavaGateway gateway = new DockerJavaGateway(bundle);
             SandboxContainerLifecycle lifecycle = new SandboxContainerLifecycle(
                     gateway, cfg, limits, AppArmorMode.WSL2_DEV_DISABLED, configFactory)) {

            containerId = lifecycle.create(jobId, 1L, deadline);
            String cid = containerId;
            lifecycle.start(cid, deadline);
            lifecycle.inspectAndVerify(cid, jobId, 1L, deadline);

            DockerExecExecutor exec = new DockerExecExecutor(gateway);
            new SandboxWorkspaceService(exec).prepareWorkspace(cid, source, deadline, () -> lifecycle.destroyImmediately(cid, deadline));
            CompilationResult compile = new SandboxCompilationService(exec).compile(cid, deadline, () -> lifecycle.destroyImmediately(cid, deadline));
            assertTrue(compile.isSuccess(), "Expected fixture to compile: " + compile.diagnostics());

            SandboxExecutionService runner = new SandboxExecutionService(exec, gateway, lifecycle);
            body.run(gateway, lifecycle, cid, deadline, exec, runner);

            lifecycle.destroySafely(cid, deadline);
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

    private static DockerConnectionConfig newConfig() {
        return DockerConnectionConfig.fromEnvironment(
                Map.of(
                        "WORKER_DOCKER_API_MODE", ApiNegotiationMode.EXPLICIT_1_44.name(),
                        "WORKER_DOCKER_RESPONSE_TIMEOUT_MS", "10000",
                        "WORKER_INSTANCE_ID", "it-stdin-" + UUID.randomUUID()
                ),
                Path.of(System.getProperty("user.home")),
                System.getProperty("os.name", ""),
                Files::exists
        );
    }
}
