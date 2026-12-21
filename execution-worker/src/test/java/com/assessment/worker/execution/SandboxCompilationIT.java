package com.assessment.worker.execution;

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
import com.github.dockerjava.api.command.InspectContainerResponse;
import com.github.dockerjava.api.exception.NotFoundException;
import org.junit.jupiter.api.Test;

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
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.spy;

/**
 * Live Docker Stage 2 integration tests verifying isolated Java 21 compilation under
 * all M1/M2 hardening controls and guaranteed container cleanup after every outcome.
 */
class SandboxCompilationIT {

    private static final String VALID_MAIN_JAVA = """
            public class Main {
                public static void main(String[] args) {
                    System.out.println("compiled-ok");
                }
            }
            """;

    private static final String SYNTAX_ERROR_JAVA = """
            public class Main {
                public static void main(String[] args) {
                    int broken = ;
                }
            }
            """;

    @Test
    void compilesValidMainJavaAndWritesClassesOnlyUnderWorkspaceOut() throws Exception {
        withPreparedSandbox(VALID_MAIN_JAVA, true, (gateway, lifecycle, cid, deadline, execExecutor) -> {
            SandboxCompilationService compiler = new SandboxCompilationService(execExecutor);
            CompilationResult res = compiler.compile(cid, deadline, () -> lifecycle.destroyImmediately(cid, deadline));

            assertEquals(CompilationOutcome.COMPILE_SUCCESS, res.outcome());
            assertTrue(res.isSuccess());
            assertEquals(0, res.exitCode());
            assertEquals(List.of("Main.class"), res.generatedClassFiles());
        });
    }

    @Test
    void reportsCompileErrorWithSanitizedDiagnosticsForSyntaxError() throws Exception {
        withPreparedSandbox(SYNTAX_ERROR_JAVA, true, (gateway, lifecycle, cid, deadline, execExecutor) -> {
            SandboxCompilationService compiler = new SandboxCompilationService(execExecutor);
            CompilationResult res = compiler.compile(cid, deadline, () -> lifecycle.destroyImmediately(cid, deadline));

            assertEquals(CompilationOutcome.COMPILE_ERROR, res.outcome());
            assertFalse(res.isSuccess());
            assertEquals(1, res.exitCode());
            assertTrue(res.diagnostics().contains("Main.java:"));
            assertFalse(res.diagnostics().contains("/workspace/src/Main.java"));
        });
    }

    @Test
    void reportsCompileErrorWhenMainJavaIsMissing() throws Exception {
        withPreparedSandbox(null, false, (gateway, lifecycle, cid, deadline, execExecutor) -> {
            ExecResult mkdir = execExecutor.execute(
                    cid,
                    List.of("/bin/mkdir", "-p", SandboxWorkspaceService.WORKSPACE_SRC, SandboxWorkspaceService.WORKSPACE_OUT),
                    null,
                    Duration.ofSeconds(5),
                    () -> lifecycle.destroyImmediately(cid, deadline)
            );
            assertEquals(0, mkdir.exitCode());

            SandboxCompilationService compiler = new SandboxCompilationService(execExecutor);
            CompilationResult res = compiler.compile(cid, deadline, () -> lifecycle.destroyImmediately(cid, deadline));

            assertEquals(CompilationOutcome.COMPILE_ERROR, res.outcome());
            assertFalse(res.isSuccess());
            assertTrue(res.exitCode() == 1 || res.exitCode() == 2);
            assertTrue(res.diagnostics().contains("Main.java"));
        });
    }

    @Test
    void enforcesStrict10SecondTimeoutOnPathologicalCompilation() throws Exception {
        String slowCompileSource = buildPathologicalLambdaOverloadMainJava(10);
        withPreparedSandbox(slowCompileSource, true, (gateway, lifecycle, cid, deadline, execExecutor) -> {
            SandboxCompilationService compiler = new SandboxCompilationService(execExecutor);
            CompilationResult res = compiler.compile(cid, deadline, () -> lifecycle.destroyImmediately(cid, deadline));

            assertEquals(CompilationOutcome.COMPILE_TIMEOUT, res.outcome());
            assertEquals(-1, res.exitCode());
            assertEquals("Compilation timed out after 10 seconds.", res.diagnostics());
        });
    }

    @Test
    void terminatesContainerAndReportsOutputLimitExceededOnExcessiveCompilerOutput() throws Exception {
        String noisySource = buildExcessiveDiagnosticsMainJava();
        withPreparedSandbox(noisySource, true, (gateway, lifecycle, cid, deadline, execExecutor) -> {
            SandboxCompilationService compiler = new SandboxCompilationService(execExecutor);
            CompilationResult res = compiler.compile(cid, deadline, () -> lifecycle.destroyImmediately(cid, deadline));

            assertEquals(CompilationOutcome.OUTPUT_LIMIT_EXCEEDED, res.outcome());
            assertTrue(res.outputTruncated());
            assertTrue(res.rawStdoutBytes() + res.rawStderrBytes() > BoundedOutputCollector.MAX_COMBINED_RAW_BYTES);
            assertTrue(res.diagnostics().contains("262,144"));
        });
    }

    @Test
    void reportsSystemErrorAndCleansUpWhenDockerExecFailsUnexpectedly() throws Exception {
        DockerConnectionConfig cfg = newConfig();
        SandboxLimitsConfig limits = SandboxLimitsConfig.standardM2Defaults();
        HardenedSandboxConfigFactory configFactory = new HardenedSandboxConfigFactory(
                cfg, limits, AppArmorMode.WSL2_DEV_DISABLED, SeccompProfileLoader.loadFromEnvironment(Map.of())
        );

        UUID jobId = UUID.randomUUID();
        JobDeadline jobDeadline = JobDeadline.startNow();
        String containerId = null;
        try (WorkerTransportBundle bundle = DockerClientFactory.createTransportBundle(cfg);
             DockerJavaGateway realGateway = new DockerJavaGateway(bundle)) {
            DockerGateway spiedGateway = spy(realGateway);
            try (SandboxContainerLifecycle lifecycle = new SandboxContainerLifecycle(
                    spiedGateway, cfg, limits, AppArmorMode.WSL2_DEV_DISABLED, configFactory)) {

                containerId = lifecycle.create(jobId, 1L, jobDeadline);
                String cid = containerId;
                lifecycle.start(cid, jobDeadline);
                lifecycle.inspectAndVerify(cid, jobId, 1L, jobDeadline);

                DockerExecExecutor realExecutor = new DockerExecExecutor(realGateway);
                new SandboxWorkspaceService(realExecutor)
                        .prepareWorkspace(cid, VALID_MAIN_JAVA, jobDeadline, () -> lifecycle.destroyImmediately(cid, jobDeadline));

                String compileExecId = realGateway.createExec(
                        cid, "65534:65534", SandboxCompilationService.COMPILE_COMMAND, false
                );
                doReturn(compileExecId)
                        .when(spiedGateway)
                        .createExec(cid, "65534:65534", SandboxCompilationService.COMPILE_COMMAND, false);
                doThrow(new IllegalStateException("simulated docker exec transport outage"))
                        .when(spiedGateway)
                        .startExec(eq(compileExecId), any(), any());

                SandboxCompilationService compiler = new SandboxCompilationService(new DockerExecExecutor(spiedGateway));
                CompilationResult res = compiler.compile(cid, jobDeadline, () -> lifecycle.destroyImmediately(cid, jobDeadline));

                assertEquals(CompilationOutcome.SYSTEM_ERROR, res.outcome());
                assertFalse(res.diagnostics().contains("simulated docker exec transport outage"));

                lifecycle.destroySafely(cid, jobDeadline);
                assertThrows(NotFoundException.class, () -> realGateway.inspectContainer(cid));
                containerId = null;
            }
        } finally {
            bestEffortCleanup(cfg, containerId);
        }
    }

    @FunctionalInterface
    private interface SandboxTestBody {
        void run(
                DockerJavaGateway gateway,
                SandboxContainerLifecycle lifecycle,
                String cid,
                JobDeadline deadline,
                DockerExecExecutor exec
        ) throws Exception;
    }

    private static void withPreparedSandbox(String sourceOrNull, boolean prepareWorkspace, SandboxTestBody body)
            throws Exception {
        DockerConnectionConfig cfg = newConfig();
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
            if (prepareWorkspace) {
                new SandboxWorkspaceService(execExecutor)
                        .prepareWorkspace(cid, sourceOrNull, jobDeadline, () -> lifecycle.destroyImmediately(cid, jobDeadline));
            }

            body.run(gateway, lifecycle, cid, jobDeadline, execExecutor);

            lifecycle.destroySafely(cid, jobDeadline);
            assertThrows(NotFoundException.class, () -> gateway.inspectContainer(cid));
            containerId = null;
        } finally {
            bestEffortCleanup(cfg, containerId);
        }
    }

    private static DockerConnectionConfig newConfig() {
        return DockerConnectionConfig.fromEnvironment(
                Map.of(
                        "WORKER_DOCKER_API_MODE", ApiNegotiationMode.EXPLICIT_1_44.name(),
                        "WORKER_DOCKER_RESPONSE_TIMEOUT_MS", "10000",
                        "WORKER_INSTANCE_ID", "it-compile-" + UUID.randomUUID()
                ),
                Path.of(System.getProperty("user.home")),
                System.getProperty("os.name", ""),
                Files::exists
        );
    }

    private static void bestEffortCleanup(DockerConnectionConfig cfg, String containerId) {
        if (containerId == null) {
            return;
        }
        try (WorkerTransportBundle cleanupBundle = DockerClientFactory.createTransportBundle(cfg);
             DockerJavaGateway cleanupGateway = new DockerJavaGateway(cleanupBundle)) {
            cleanupGateway.removeContainer(containerId, true, true);
        } catch (RuntimeException ignored) {
            // Best-effort cleanup
        }
    }

    private static String buildPathologicalLambdaOverloadMainJava(int depth) {
        String expr = "1";
        for (int i = 0; i < depth; i++) {
            expr = "f(" + expr + ", x" + i + " -> g(" + expr + ", y" + i + " -> x" + i + "))";
        }
        return """
                import java.util.function.Function;
                import java.util.function.UnaryOperator;
                public class Main {
                    static <T> T f(T t, Function<T, T> fn) { return fn.apply(t); }
                    static <T> T f(T t, UnaryOperator<T> fn) { return fn.apply(t); }
                    static <T> T g(T t, Function<T, T> fn) { return fn.apply(t); }
                    static <T> T g(T t, UnaryOperator<T> fn) { return fn.apply(t); }
                    public static void main(String[] args) {
                        Object o = %s;
                    }
                }
                """.formatted(expr);
    }

    private static String buildExcessiveDiagnosticsMainJava() {
        StringBuilder expr = new StringBuilder();
        for (int i = 0; i < 105; i++) {
            if (i > 0) {
                expr.append(" + ");
            }
            expr.append("u").append(i);
        }
        // Single long line (~4.5 KB) triggers 100 javac symbol errors, each echoing the entire line (~450 KB total stderr).
        String padding = "p".repeat(3_600);
        return "public class Main { public static void main(String[] args) { int x = "
                + expr + "; /* " + padding + " */ } }\n";
    }
}
