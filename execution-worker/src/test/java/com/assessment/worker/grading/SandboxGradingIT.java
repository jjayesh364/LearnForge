package com.assessment.worker.grading;

import com.assessment.worker.config.AppArmorMode;
import com.assessment.worker.config.DockerConnectionConfig;
import com.assessment.worker.config.DockerConnectionConfig.ApiNegotiationMode;
import com.assessment.worker.config.SandboxLimitsConfig;
import com.assessment.worker.config.SeccompProfileLoader;
import com.assessment.worker.docker.DockerClientFactory;
import com.assessment.worker.docker.DockerClientFactory.WorkerTransportBundle;
import com.assessment.worker.docker.DockerGateway;
import com.assessment.worker.docker.DockerJavaGateway;
import com.assessment.worker.docker.HardenedSandboxConfigFactory;
import com.assessment.worker.docker.SandboxContainerLifecycle;
import com.assessment.worker.execution.BoundedOutputCollector;
import com.assessment.worker.execution.DockerExecExecutor;
import com.assessment.worker.execution.ExecutionOutcome;
import com.assessment.worker.execution.ExecutionResult;
import com.assessment.worker.execution.JobDeadline;
import com.assessment.worker.execution.MemoryClassificationReason;
import com.assessment.worker.execution.SandboxCompilationService;
import com.assessment.worker.execution.SandboxExecutionService;
import com.assessment.worker.execution.SandboxJobOrchestrator;
import com.assessment.worker.execution.SandboxWorkspaceService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;

/**
 * Live Docker Stage 5.4 integration tests verifying weighted scoring, stdout normalization,
 * 20 KB comparison vs 16 KB diagnostic excerpting, 256 KB overflow classification, public/hidden
 * student DTO redaction in JSON, worker kill precedence, live MemoryClassificationReason values,
 * and zero leftover containers.
 *
 * <p>Executed on Windows Docker Desktop ({@code npipe://}) with explicit {@link AppArmorMode#WSL2_DEV_DISABLED};
 * does not establish Linux AppArmor/seccomp/cgroup v2 production validation.</p>
 */
class SandboxGradingIT {

    private static final ObjectMapper JSON = new ObjectMapper();

    @Test
    void gradesWeightedPublicAndHiddenNormalizedOutputsRedactsHiddenEchoAndSupports20KbStdout() throws Exception {
        String source = """
                import java.io.BufferedReader;
                import java.io.InputStreamReader;
                public class Main {
                    public static void main(String[] args) throws Exception {
                        String mode = new BufferedReader(new InputStreamReader(System.in)).readLine();
                        if ("20kb".equals(mode)) {
                            String line = "OUTPUT-" + "Z".repeat(90);
                            StringBuilder sb = new StringBuilder();
                            for (int i = 0; i < 210; i++) {
                                sb.append(line).append("\\r\\n");
                            }
                            System.out.print(sb);
                        } else if ("lead-space-diff".equals(mode)) {
                            System.out.println("  expected-no-leading");
                        } else if (mode != null && mode.startsWith("ECHO:")) {
                            System.out.println(mode);
                        } else {
                            System.out.print("  keep-lead  \\t\\r\\nline2 \\r\\n");
                        }
                    }
                }
                """;

        StringBuilder expected20KbBuilder = new StringBuilder();
        String expectedLine = "OUTPUT-" + "Z".repeat(90);
        for (int i = 0; i < 210; i++) {
            expected20KbBuilder.append(expectedLine).append('\n');
        }
        String expected20Kb = expected20KbBuilder.toString();
        assertTrue(expected20Kb.length() > BoundedOutputCollector.MAX_COMBINED_PERSISTED_BYTES);

        withGrading((gateway, grading) -> {
            UUID jobId = UUID.randomUUID();
            GradedJobRequest req = new GradedJobRequest(
                    jobId,
                    1L,
                    source,
                    60,
                    List.of(
                            GradedTestCaseSpec.publicCase("pub-norm", 1, 1, "norm\n", "  keep-lead\nline2\n\n"),
                            GradedTestCaseSpec.publicCase("pub-lead-fail", 2, 1, "lead-space-diff\n", "expected-no-leading\n"),
                            GradedTestCaseSpec.hiddenCase("hid-20kb", 3, 2, "20kb\n", expected20Kb),
                            GradedTestCaseSpec.hiddenCase("hid-echo", 4, 4, "ECHO:HIDDEN_SECRET_42\n", "DIFFERENT\n")
                    )
            );
            // Total weight = 8, earned = 1 + 2 = 3 -> 3/8 = 37.5% -> HALF_UP = 38% (< 60 -> FAILED)
            GradedSubmissionResult res = grading.grade(req);

            assertEquals(SubmissionGradingOutcome.FAILED, res.outcome());
            assertEquals(38, res.scorePercent());
            assertFalse(res.passed());
            assertEquals(3L, res.earnedWeight());
            assertEquals(8L, res.totalWeight());

            GradedTestCaseResult pubNorm = res.testCaseResults().get(0);
            assertEquals(GradedTestCaseOutcome.PASSED, pubNorm.outcome());
            assertTrue(pubNorm.executionTimeMs() >= 0L);

            GradedTestCaseResult pubLead = res.testCaseResults().get(1);
            assertEquals(GradedTestCaseOutcome.WRONG_ANSWER, pubLead.outcome());

            GradedTestCaseResult hid20Kb = res.testCaseResults().get(2);
            assertEquals(GradedTestCaseOutcome.PASSED, hid20Kb.outcome());
            assertTrue(hid20Kb.outputDiagnosticsStatus().diagnosticExcerptTruncated());
            assertFalse(hid20Kb.outputDiagnosticsStatus().rawOutputLimitExceeded());
            assertFalse(hid20Kb.outputDiagnosticsStatus().comparisonDataIncomplete());
            assertTrue(hid20Kb.actualOutputExcerpt().length() <= BoundedOutputCollector.MAX_COMBINED_PERSISTED_BYTES);

            // Student JSON serialization omits every secret field on hidden cases (including echoed stdin)
            String json = JSON.writeValueAsString(res.toStudentView());
            assertFalse(json.contains("HIDDEN_SECRET_42"));
            assertFalse(json.contains(expectedLine));

            JsonNode root = JSON.readTree(json);
            assertEquals("norm\n", root.get("testCases").get(0).get("input").asText());
            assertEquals("  keep-lead\nline2\n\n", root.get("testCases").get(0).get("expectedOutput").asText());
            assertTrue(root.get("testCases").get(0).has("actualOutputExcerpt"));
            assertFalse(root.get("testCases").get(2).has("input"));
            assertFalse(root.get("testCases").get(2).has("expectedOutput"));
            assertFalse(root.get("testCases").get(2).has("actualOutputExcerpt"));
            assertFalse(root.get("testCases").get(2).has("errorExcerpt"));
            assertZeroOwnedContainers(gateway, jobId);
        });
    }

    @Test
    void classifiesOverflowTimeoutJvmOomPidBombCgroupOomAndInfraSystemErrorAccuratelyOverLiveEngine() throws Exception {
        String multiFaultSource = """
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
                        switch (cmd) {
                            case "flood" -> {
                                String c = "F".repeat(4096);
                                while (true) System.out.println(c);
                            }
                            case "loop" -> {
                                while (true) {}
                            }
                            case "jvmoom" -> {
                                byte[] h = new byte[200 * 1024 * 1024];
                                System.out.println(h.length);
                            }
                            case "pid" -> {
                                List<Thread> ts = new ArrayList<>();
                                try {
                                    for (int i = 0; i < 200; i++) {
                                        Thread t = new Thread(() -> {
                                            try { Thread.sleep(2000); } catch (InterruptedException ignored) {}
                                        });
                                        t.setDaemon(true);
                                        t.start();
                                        ts.add(t);
                                    }
                                } catch (Throwable t) {
                                    t.printStackTrace(System.err);
                                    System.exit(17);
                                }
                            }
                            case "cgroup" -> {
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
                            }
                        }
                    }
                }
                """;

        withGrading((gateway, grading) -> {
            // 1. Output limit -> RUNTIME_ERROR + rawOutputLimitExceeded
            UUID jobFlood = UUID.randomUUID();
            GradedSubmissionResult flood = grading.grade(new GradedJobRequest(
                    jobFlood, 2L, multiFaultSource, 50,
                    List.of(GradedTestCaseSpec.hiddenCase("t1", 1, 10, "flood\n", "ok"))));
            assertEquals(SubmissionGradingOutcome.FAILED, flood.outcome());
            assertEquals(GradedTestCaseOutcome.RUNTIME_ERROR, flood.testCaseResults().get(0).outcome());
            assertTrue(flood.testCaseResults().get(0).outputDiagnosticsStatus().rawOutputLimitExceeded());
            assertTrue(flood.testCaseResults().get(0).outputDiagnosticsStatus().comparisonDataIncomplete());
            assertZeroOwnedContainers(gateway, jobFlood);

            // 2. Timeout -> TIME_LIMIT_EXCEEDED even with 137 / OOMKilled=false
            UUID jobTle = UUID.randomUUID();
            GradedSubmissionResult tle = grading.grade(new GradedJobRequest(
                    jobTle, 3L, multiFaultSource, 50,
                    List.of(GradedTestCaseSpec.of("t1", 1, true, 10, "loop\n", "ok", Duration.ofMillis(700)))));
            assertEquals(SubmissionGradingOutcome.FAILED, tle.outcome());
            assertEquals(GradedTestCaseOutcome.TIME_LIMIT_EXCEEDED, tle.testCaseResults().get(0).outcome());
            assertEquals(MemoryClassificationReason.NONE, tle.testCaseResults().get(0).memoryClassificationReason());
            assertZeroOwnedContainers(gateway, jobTle);

            // 3. PID limit + JVM OOM + CGROUP OOM sequence
            UUID jobOoms = UUID.randomUUID();
            GradedSubmissionResult ooms = grading.grade(new GradedJobRequest(
                    jobOoms, 4L, multiFaultSource, 50,
                    List.of(
                            GradedTestCaseSpec.hiddenCase("pid", 1, 10, "pid\n", "ok"),
                            GradedTestCaseSpec.hiddenCase("jvmoom", 2, 10, "jvmoom\n", "ok"),
                            GradedTestCaseSpec.hiddenCase("cgroup", 3, 10, "cgroup\n", "ok"),
                            GradedTestCaseSpec.hiddenCase("skipped", 4, 10, "ok\n", "ok")
                    )));
            assertEquals(SubmissionGradingOutcome.FAILED, ooms.outcome());
            assertEquals(GradedTestCaseOutcome.RUNTIME_ERROR, ooms.testCaseResults().get(0).outcome());
            assertEquals(MemoryClassificationReason.PID_LIMIT_EXHAUSTION, ooms.testCaseResults().get(0).memoryClassificationReason());
            assertEquals(GradedTestCaseOutcome.MEMORY_LIMIT_EXCEEDED, ooms.testCaseResults().get(1).outcome());
            assertEquals(MemoryClassificationReason.JVM_OOM, ooms.testCaseResults().get(1).memoryClassificationReason());
            assertEquals(GradedTestCaseOutcome.MEMORY_LIMIT_EXCEEDED, ooms.testCaseResults().get(2).outcome());
            assertEquals(MemoryClassificationReason.CGROUP_OOM, ooms.testCaseResults().get(2).memoryClassificationReason());
            assertEquals(137, ooms.testCaseResults().get(2).exitCode());
            assertEquals(GradedTestCaseOutcome.SKIPPED, ooms.testCaseResults().get(3).outcome());
            assertZeroOwnedContainers(gateway, jobOoms);
        });

        // 4. Genuine infrastructure failure -> SubmissionGradingOutcome.SYSTEM_ERROR
        DockerConnectionConfig badHostCfg = DockerConnectionConfig.fromEnvironment(
                Map.of("WORKER_INSTANCE_ID", "it-bad-" + UUID.randomUUID()),
                Path.of(System.getProperty("user.home")),
                System.getProperty("os.name", ""),
                Files::exists
        );
        DockerGateway unreachableGateway = mock(DockerGateway.class);
        doThrow(new RuntimeException("socket offline")).when(unreachableGateway).createContainer(any(), any());
        SandboxLimitsConfig limits = SandboxLimitsConfig.standardM2Defaults();
        HardenedSandboxConfigFactory badFactory = new HardenedSandboxConfigFactory(
                badHostCfg, limits, AppArmorMode.WSL2_DEV_DISABLED, SeccompProfileLoader.loadFromEnvironment(Map.of()));
        try (SandboxContainerLifecycle brokenLifecycle = new SandboxContainerLifecycle(
                unreachableGateway, badHostCfg, limits, AppArmorMode.WSL2_DEV_DISABLED, badFactory)) {
            DockerExecExecutor dummyExec = new DockerExecExecutor(unreachableGateway);
            SandboxGradingService infraGrading = new SandboxGradingService(new SandboxJobOrchestrator(
                    brokenLifecycle,
                    new SandboxWorkspaceService(dummyExec),
                    new SandboxCompilationService(dummyExec),
                    new SandboxExecutionService(dummyExec, unreachableGateway, brokenLifecycle)
            ));
            GradedSubmissionResult infraRes = infraGrading.grade(new GradedJobRequest(
                    UUID.randomUUID(), 5L, "public class Main { public static void main(String[] a) {} }", 50,
                    List.of(GradedTestCaseSpec.publicCase("t1", 1, 10, "", ""))));
            assertEquals(SubmissionGradingOutcome.SYSTEM_ERROR, infraRes.outcome());
            assertFalse(infraRes.passed());
        }
    }

    @FunctionalInterface
    private interface GradingBody {
        void run(DockerJavaGateway gateway, SandboxGradingService service) throws Exception;
    }

    private static void withGrading(GradingBody body) throws Exception {
        DockerConnectionConfig cfg = DockerConnectionConfig.fromEnvironment(
                Map.of(
                        "WORKER_DOCKER_API_MODE", ApiNegotiationMode.EXPLICIT_1_44.name(),
                        "WORKER_DOCKER_RESPONSE_TIMEOUT_MS", "10000",
                        "WORKER_DOCKER_CLEANUP_TIMEOUT_MS", "3500",
                        "WORKER_INSTANCE_ID", "it-grade-" + UUID.randomUUID()
                ),
                Path.of(System.getProperty("user.home")),
                System.getProperty("os.name", ""),
                Files::exists
        );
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
            body.run(gateway, new SandboxGradingService(orchestrator));
        }
    }

    private static void assertZeroOwnedContainers(DockerJavaGateway gateway, UUID jobId) {
        long count = gateway.listSandboxContainers().stream()
                .filter(c -> c.getLabels() != null
                        && jobId.toString().equals(c.getLabels().get(DockerJavaGateway.JOB_ID_LABEL_KEY)))
                .count();
        assertEquals(0L, count);
    }
}
