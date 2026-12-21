package com.assessment.worker.execution;

import com.assessment.worker.config.AppArmorMode;
import com.assessment.worker.config.DockerConnectionConfig;
import com.assessment.worker.config.DockerConnectionConfig.ApiNegotiationMode;
import com.assessment.worker.config.SandboxLimitsConfig;
import com.assessment.worker.config.SeccompProfileLoader;
import com.assessment.worker.docker.DockerClientFactory;
import com.assessment.worker.docker.DockerClientFactory.WorkerTransportBundle;
import com.assessment.worker.docker.DockerJavaGateway;
import com.assessment.worker.docker.DockerLifecycleException;
import com.assessment.worker.docker.DockerLifecycleException.Reason;
import com.assessment.worker.docker.HardenedSandboxConfigFactory;
import com.assessment.worker.docker.SandboxContainerLifecycle;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.spy;

/**
 * Live Docker Stage 4 end-to-end orchestration tests covering sequential test runs,
 * failure classification, deadline cutoffs, explicit cleanup states, and zero leftover containers.
 */
class SandboxJobOrchestratorIT {

    @Test
    void orchestratesCompleteSuccessfulJobAndMultipleSequentialTestCases() throws Exception {
        String adderSource = """
                import java.io.BufferedReader;
                import java.io.InputStreamReader;
                public class Main {
                    public static void main(String[] args) throws Exception {
                        BufferedReader br = new BufferedReader(new InputStreamReader(System.in));
                        String line = br.readLine();
                        String[] parts = line.trim().split("\\\\s+");
                        int sum = Integer.parseInt(parts[0]) + Integer.parseInt(parts[1]);
                        System.out.println("sum=" + sum);
                    }
                }
                """;

        withOrchestrator((gateway, orchestrator) -> {
            SandboxJobRequest req = new SandboxJobRequest(
                    UUID.randomUUID(),
                    1L,
                    adderSource,
                    List.of(
                            JobTestCase.of("tc-1", "2 3\n"),
                            JobTestCase.of("tc-2", "10 25\n"),
                            JobTestCase.of("tc-3", "-4 9\n")
                    )
            );
            SandboxJobResult res = orchestrator.executeJob(req);

            assertEquals(JobOutcome.COMPLETED, res.outcome());
            assertEquals(CleanupStatus.CLEANUP_SUCCEEDED, res.cleanupStatus());
            assertTrue(res.isCompletedWithoutInfraOrCleanupFailure());
            assertNotNull(res.compilationResult());
            assertTrue(res.compilationResult().isSuccess());
            assertEquals(3, res.testResults().size());
            assertEquals("sum=5\n", res.testResults().get(0).executionResult().stdoutExcerpt().replace("\r\n", "\n"));
            assertEquals("sum=35\n", res.testResults().get(1).executionResult().stdoutExcerpt().replace("\r\n", "\n"));
            assertEquals("sum=5\n", res.testResults().get(2).executionResult().stdoutExcerpt().replace("\r\n", "\n"));
            assertZeroOwnedSandboxContainers(gateway, req.jobId());
        });
    }

    @Test
    void orchestratesCompilationFailureWithoutRunningTestsAndCleansUp() throws Exception {
        String brokenSource = """
                public class Main {
                    public static void main(String[] args) {
                        int missing = ;
                    }
                }
                """;

        withOrchestrator((gateway, orchestrator) -> {
            SandboxJobRequest req = new SandboxJobRequest(
                    UUID.randomUUID(),
                    2L,
                    brokenSource,
                    List.of(JobTestCase.of("tc-1", ""))
            );
            SandboxJobResult res = orchestrator.executeJob(req);

            assertEquals(JobOutcome.COMPILATION_FAILED, res.outcome());
            assertEquals(CleanupStatus.CLEANUP_SUCCEEDED, res.cleanupStatus());
            assertFalse(res.isCompletedWithoutInfraOrCleanupFailure());
            assertNotNull(res.compilationResult());
            assertEquals(CompilationOutcome.COMPILE_ERROR, res.compilationResult().outcome());
            assertTrue(res.testResults().isEmpty());
            assertZeroOwnedSandboxContainers(gateway, req.jobId());
        });
    }

    @Test
    void orchestratesRuntimeFailureAcrossSequentialTestsAndCleansUp() throws Exception {
        String mixedRuntimeSource = """
                import java.io.BufferedReader;
                import java.io.InputStreamReader;
                public class Main {
                    public static void main(String[] args) throws Exception {
                        BufferedReader br = new BufferedReader(new InputStreamReader(System.in));
                        String v = br.readLine().trim();
                        int n = Integer.parseInt(v);
                        if (n == 0) {
                            throw new IllegalArgumentException("zero-not-allowed");
                        }
                        System.out.println("ok=" + (100 / n));
                    }
                }
                """;

        withOrchestrator((gateway, orchestrator) -> {
            SandboxJobRequest req = new SandboxJobRequest(
                    UUID.randomUUID(),
                    3L,
                    mixedRuntimeSource,
                    List.of(
                            JobTestCase.of("tc-boom", "0\n"),
                            JobTestCase.of("tc-ok", "4\n")
                    )
            );
            SandboxJobResult res = orchestrator.executeJob(req);

            assertEquals(JobOutcome.COMPLETED, res.outcome());
            assertEquals(CleanupStatus.CLEANUP_SUCCEEDED, res.cleanupStatus());
            assertEquals(2, res.testResults().size());
            assertEquals(ExecutionOutcome.RUNTIME_ERROR, res.testResults().get(0).outcome());
            assertEquals(ExecutionOutcome.EXECUTION_SUCCESS, res.testResults().get(1).outcome());
            assertEquals("ok=25\n", res.testResults().get(1).executionResult().stdoutExcerpt().replace("\r\n", "\n"));
            assertZeroOwnedSandboxContainers(gateway, req.jobId());
        });
    }

    @Test
    void stopsOnPerTestTimeoutAndOutputOverflowAndCleansUpContainer() throws Exception {
        String loopOnSecondSource = """
                import java.io.BufferedReader;
                import java.io.InputStreamReader;
                public class Main {
                    public static void main(String[] args) throws Exception {
                        BufferedReader br = new BufferedReader(new InputStreamReader(System.in));
                        String mode = br.readLine().trim();
                        if ("loop".equals(mode)) {
                            while (true) {}
                        }
                        System.out.println("fast-ok");
                    }
                }
                """;

        withOrchestrator((gateway, orchestrator) -> {
            SandboxJobRequest req = new SandboxJobRequest(
                    UUID.randomUUID(),
                    4L,
                    loopOnSecondSource,
                    List.of(
                            JobTestCase.of("tc-1", "fast\n"),
                            JobTestCase.of("tc-2", "loop\n"),
                            JobTestCase.of("tc-3", "fast\n")
                    )
            );
            SandboxJobResult res = orchestrator.executeJob(req);

            assertEquals(JobOutcome.TERMINATED_ON_TEST_TIMEOUT, res.outcome());
            assertEquals(CleanupStatus.CLEANUP_SUCCEEDED, res.cleanupStatus());
            assertEquals(2, res.testResults().size());
            assertEquals(ExecutionOutcome.EXECUTION_SUCCESS, res.testResults().get(0).outcome());
            assertEquals(ExecutionOutcome.TIME_LIMIT_EXCEEDED, res.testResults().get(1).outcome());
            assertZeroOwnedSandboxContainers(gateway, req.jobId());
        });

        String overflowSource = """
                public class Main {
                    public static void main(String[] args) {
                        String chunk = "Y".repeat(4096);
                        while (true) {
                            System.out.println(chunk);
                        }
                    }
                }
                """;

        withOrchestrator((gateway, orchestrator) -> {
            SandboxJobRequest req = new SandboxJobRequest(
                    UUID.randomUUID(),
                    5L,
                    overflowSource,
                    List.of(
                            JobTestCase.of("tc-flood", ""),
                            JobTestCase.of("tc-never", "")
                    )
            );
            SandboxJobResult res = orchestrator.executeJob(req);

            assertEquals(JobOutcome.TERMINATED_ON_OUTPUT_LIMIT, res.outcome());
            assertEquals(CleanupStatus.CLEANUP_SUCCEEDED, res.cleanupStatus());
            assertEquals(1, res.testResults().size());
            assertEquals(ExecutionOutcome.OUTPUT_LIMIT_EXCEEDED, res.testResults().get(0).outcome());
            assertZeroOwnedSandboxContainers(gateway, req.jobId());
        });
    }

    @Test
    void reportsExplicitCleanupFailedWhenContainerTeardownFailsAfterExecution() throws Exception {
        DockerConnectionConfig cfg = newConfig();
        SandboxLimitsConfig limits = SandboxLimitsConfig.standardM2Defaults();
        HardenedSandboxConfigFactory configFactory = new HardenedSandboxConfigFactory(
                cfg, limits, AppArmorMode.WSL2_DEV_DISABLED, SeccompProfileLoader.loadFromEnvironment(Map.of())
        );

        UUID jobId = UUID.randomUUID();
        try (WorkerTransportBundle bundle = DockerClientFactory.createTransportBundle(cfg);
             DockerJavaGateway gateway = new DockerJavaGateway(bundle);
             SandboxContainerLifecycle realLifecycle = new SandboxContainerLifecycle(
                     gateway, cfg, limits, AppArmorMode.WSL2_DEV_DISABLED, configFactory)) {
            SandboxContainerLifecycle spiedLifecycle = spy(realLifecycle);
            doThrow(new DockerLifecycleException(Reason.CLEANUP_FAILED, "simulated cleanup failure"))
                    .when(spiedLifecycle).destroySafely(anyString(), any(JobDeadline.class));

            DockerExecExecutor execExecutor = new DockerExecExecutor(gateway);
            SandboxJobOrchestrator orchestrator = new SandboxJobOrchestrator(
                    spiedLifecycle,
                    new SandboxWorkspaceService(execExecutor),
                    new SandboxCompilationService(execExecutor),
                    new SandboxExecutionService(execExecutor, gateway, spiedLifecycle)
            );

            SandboxJobRequest req = new SandboxJobRequest(
                    jobId,
                    6L,
                    "public class Main { public static void main(String[] a) { System.out.println(\"done\"); } }",
                    List.of(JobTestCase.of("tc-1", ""))
            );
            SandboxJobResult res;
            try {
                res = orchestrator.executeJob(req);
            } finally {
                gateway.listSandboxContainers().stream()
                        .filter(c -> c.getLabels() != null
                                && jobId.toString().equals(c.getLabels().get(DockerJavaGateway.JOB_ID_LABEL_KEY)))
                        .forEach(c -> gateway.removeContainer(c.getId(), true, true));
            }

            assertEquals(JobOutcome.CLEANUP_FAILED, res.outcome());
            assertEquals(CleanupStatus.CLEANUP_FAILED, res.cleanupStatus());
            assertFalse(res.isCompletedWithoutInfraOrCleanupFailure());
            assertEquals(1, res.testResults().size());
            assertEquals(ExecutionOutcome.EXECUTION_SUCCESS, res.testResults().get(0).outcome());
            assertZeroOwnedSandboxContainers(gateway, jobId);
        }
    }

    @Test
    void terminatesProgramWaitingForStdinEofWithoutHangingAndCleansUpContainer() throws Exception {
        String eofReaderSource = """
                import java.io.BufferedReader;
                import java.io.InputStreamReader;
                public class Main {
                    public static void main(String[] args) throws Exception {
                        BufferedReader br = new BufferedReader(new InputStreamReader(System.in));
                        String line;
                        while ((line = br.readLine()) != null) {
                            System.out.println("read=" + line);
                            System.out.flush();
                        }
                        System.out.println("saw-eof");
                    }
                }
                """;

        // 1. Null/empty stdin sets attachStdin=false -> /dev/null delivers immediate EOF cleanly.
        withOrchestrator((gateway, orchestrator) -> {
            SandboxJobRequest emptyStdinReq = new SandboxJobRequest(
                    UUID.randomUUID(),
                    7L,
                    eofReaderSource,
                    List.of(JobTestCase.of("tc-empty-eof", ""))
            );
            SandboxJobResult emptyRes = orchestrator.executeJob(emptyStdinReq);
            assertEquals(JobOutcome.COMPLETED, emptyRes.outcome());
            assertEquals(CleanupStatus.CLEANUP_SUCCEEDED, emptyRes.cleanupStatus());
            assertEquals("saw-eof\n",
                    emptyRes.testResults().get(0).executionResult().stdoutExcerpt().replace("\r\n", "\n"));
            assertZeroOwnedSandboxContainers(gateway, emptyStdinReq.jobId());
        });

        // 2. Non-empty stdin (staged via /sandbox-io/in + SandboxStdinBootstrap with attachStdin=false):
        //    receives immediate deterministic EOF after consuming all staged input instead of blocking.
        withOrchestrator((gateway, orchestrator) -> {
            SandboxJobRequest req = new SandboxJobRequest(
                    UUID.randomUUID(),
                    8L,
                    eofReaderSource,
                    List.of(JobTestCase.of("tc-eof-staged", "hello\n", Duration.ofSeconds(2)))
            );
            SandboxJobResult res = orchestrator.executeJob(req);

            assertEquals(JobOutcome.COMPLETED, res.outcome());
            assertEquals(CleanupStatus.CLEANUP_SUCCEEDED, res.cleanupStatus());
            assertEquals(1, res.testResults().size());
            assertEquals(ExecutionOutcome.EXECUTION_SUCCESS, res.testResults().get(0).outcome());
            assertEquals("read=hello\nsaw-eof\n",
                    res.testResults().get(0).executionResult().stdoutExcerpt().replace("\r\n", "\n"));
            assertZeroOwnedSandboxContainers(gateway, req.jobId());
        });
    }

    @Test
    void orchestratesJvmHeapOomContinuationAndLiveCgroupOomClassification() throws Exception {
        String heapOomOnZeroSource = """
                import java.io.BufferedReader;
                import java.io.InputStreamReader;
                public class Main {
                    public static void main(String[] args) throws Exception {
                        BufferedReader br = new BufferedReader(new InputStreamReader(System.in));
                        String v = br.readLine().trim();
                        if ("oom".equals(v)) {
                            byte[] huge = new byte[200 * 1024 * 1024];
                            System.out.println(huge.length);
                        } else {
                            System.out.println("healthy-" + v);
                        }
                    }
                }
                """;

        withOrchestrator((gateway, orchestrator) -> {
            SandboxJobRequest req = new SandboxJobRequest(
                    UUID.randomUUID(),
                    9L,
                    heapOomOnZeroSource,
                    List.of(
                            JobTestCase.of("tc-heap-oom", "oom\n"),
                            JobTestCase.of("tc-still-alive", "ok\n")
                    )
            );
            SandboxJobResult res = orchestrator.executeJob(req);
            assertEquals(JobOutcome.COMPLETED, res.outcome());
            assertEquals(CleanupStatus.CLEANUP_SUCCEEDED, res.cleanupStatus());
            assertEquals(2, res.testResults().size());
            assertEquals(ExecutionOutcome.MEMORY_LIMIT_EXCEEDED, res.testResults().get(0).outcome());
            assertEquals(ExecutionOutcome.EXECUTION_SUCCESS, res.testResults().get(1).outcome());
            assertEquals("healthy-ok\n",
                    res.testResults().get(1).executionResult().stdoutExcerpt().replace("\r\n", "\n"));
            assertZeroOwnedSandboxContainers(gateway, req.jobId());
        });

        String cgroupOomSource = """
                import java.nio.ByteBuffer;
                import java.nio.file.Files;
                import java.nio.file.Path;
                import java.util.ArrayList;
                import java.util.List;
                import java.util.zip.Inflater;
                public class Main {
                    public static void main(String[] args) throws Exception {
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
                        // Force glibc/native RSS across the 256MB cgroup limit without violating -Xmx128m or ulimit -f.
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
                """;

        withOrchestrator((gateway, orchestrator) -> {
            SandboxJobRequest req = new SandboxJobRequest(
                    UUID.randomUUID(),
                    10L,
                    cgroupOomSource,
                    List.of(
                            JobTestCase.of("tc-cgroup-oom", ""),
                            JobTestCase.of("tc-after-oom", "")
                    )
            );
            SandboxJobResult res = orchestrator.executeJob(req);
            assertEquals(JobOutcome.TERMINATED_ON_MEMORY_LIMIT, res.outcome(),
                    "Expected TERMINATED_ON_MEMORY_LIMIT but got " + res.outcome()
                            + " (" + res.statusMessage() + ", results=" + res.testResults() + ")");
            assertEquals(CleanupStatus.CLEANUP_SUCCEEDED, res.cleanupStatus());
            assertFalse(res.isCompletedWithoutInfraOrCleanupFailure());
            assertEquals(1, res.testResults().size());
            assertEquals(ExecutionOutcome.MEMORY_LIMIT_EXCEEDED, res.testResults().get(0).outcome());
            assertEquals(137, res.testResults().get(0).executionResult().exitCode());
            assertZeroOwnedSandboxContainers(gateway, req.jobId());
        });
    }

    @FunctionalInterface
    private interface OrchestratorBody {
        void run(DockerJavaGateway gateway, SandboxJobOrchestrator orchestrator) throws Exception;
    }

    private static void withOrchestrator(OrchestratorBody body) throws Exception {
        DockerConnectionConfig cfg = newConfig();
        SandboxLimitsConfig limits = SandboxLimitsConfig.standardM2Defaults();
        HardenedSandboxConfigFactory configFactory = new HardenedSandboxConfigFactory(
                cfg, limits, AppArmorMode.WSL2_DEV_DISABLED, SeccompProfileLoader.loadFromEnvironment(Map.of())
        );

        try (WorkerTransportBundle bundle = DockerClientFactory.createTransportBundle(cfg);
             DockerJavaGateway gateway = new DockerJavaGateway(bundle);
             SandboxContainerLifecycle lifecycle = new SandboxContainerLifecycle(
                     gateway, cfg, limits, AppArmorMode.WSL2_DEV_DISABLED, configFactory)) {
            DockerExecExecutor execExecutor = new DockerExecExecutor(gateway);
            SandboxJobOrchestrator orchestrator = new SandboxJobOrchestrator(
                    lifecycle,
                    new SandboxWorkspaceService(execExecutor),
                    new SandboxCompilationService(execExecutor),
                    new SandboxExecutionService(execExecutor, gateway, lifecycle)
            );
            body.run(gateway, orchestrator);
        }
    }

    private static DockerConnectionConfig newConfig() {
        return DockerConnectionConfig.fromEnvironment(
                Map.of(
                        "WORKER_DOCKER_API_MODE", ApiNegotiationMode.EXPLICIT_1_44.name(),
                        "WORKER_DOCKER_RESPONSE_TIMEOUT_MS", "10000",
                        "WORKER_INSTANCE_ID", "it-orch-" + UUID.randomUUID()
                ),
                Path.of(System.getProperty("user.home")),
                System.getProperty("os.name", ""),
                Files::exists
        );
    }

    private static void assertZeroOwnedSandboxContainers(DockerJavaGateway gateway, UUID jobId) {
        long count = gateway.listSandboxContainers().stream()
                .filter(c -> c.getLabels() != null
                        && jobId.toString().equals(c.getLabels().get(DockerJavaGateway.JOB_ID_LABEL_KEY)))
                .count();
        assertEquals(0L, count, "Expected zero leftover containers for job " + jobId);
    }
}
