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
import com.assessment.worker.docker.InFlightHttpCallHandle;
import com.assessment.worker.docker.SandboxContainerLifecycle;
import com.assessment.worker.docker.WorkerExecBulkhead.PermitLease;
import com.github.dockerjava.api.exception.NotFoundException;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Live Windows Docker Desktop ({@code npipe://}) integration tests for Stage 5.2 runtime wiring.
 * Uses explicit {@link AppArmorMode#WSL2_DEV_DISABLED}; does not claim Linux UDS or Ubuntu AppArmor enforcement.
 */
class Stage52TransportBulkheadIT {

    @Test
    void runsQuietProgramPastResponseTimeoutAndFreesAllPermitsAndSeparatesCleanupOverLiveEngine() throws Exception {
        // Configure responseTimeout=900ms while quiet Java program sleeps 2100ms inside 5000ms test budget.
        DockerConnectionConfig cfg = DockerConnectionConfig.fromEnvironment(
                Map.of(
                        "WORKER_DOCKER_API_MODE", ApiNegotiationMode.EXPLICIT_1_44.name(),
                        "WORKER_DOCKER_CONNECT_TIMEOUT_MS", "2000",
                        "WORKER_DOCKER_RESPONSE_TIMEOUT_MS", "900",
                        "WORKER_DOCKER_CLEANUP_TIMEOUT_MS", "2000",
                        "WORKER_DOCKER_MAX_CONNECTIONS", "8",
                        "WORKER_INSTANCE_ID", "it-stage52-" + UUID.randomUUID()
                ),
                Path.of(System.getProperty("user.home")),
                System.getProperty("os.name", ""),
                Files::exists
        );
        SandboxLimitsConfig limits = SandboxLimitsConfig.standardM2Defaults();
        HardenedSandboxConfigFactory configFactory = new HardenedSandboxConfigFactory(
                cfg, limits, AppArmorMode.WSL2_DEV_DISABLED, SeccompProfileLoader.loadFromEnvironment(Map.of())
        );

        String quietProgram = """
                public class Main {
                    public static void main(String[] args) throws Exception {
                        Thread.sleep(2100);
                        System.out.println("quiet-npipe-ok");
                    }
                }
                """;

        UUID jobId = UUID.randomUUID();
        JobDeadline jobDeadline = JobDeadline.startNow();
        String containerId = null;

        try (WorkerTransportBundle bundle = DockerClientFactory.createTransportBundle(cfg);
             DockerJavaGateway gateway = new DockerJavaGateway(bundle);
             SandboxContainerLifecycle lifecycle = new SandboxContainerLifecycle(
                     gateway, cfg, limits, AppArmorMode.WSL2_DEV_DISABLED, configFactory)) {

            int maxPermits = bundle.execBulkhead().healthSnapshot().maxPermits();
            containerId = lifecycle.create(jobId, 1L, jobDeadline);
            String cid = containerId;
            lifecycle.start(cid, jobDeadline);
            lifecycle.inspectAndVerify(cid, jobId, 1L, jobDeadline);

            DockerExecExecutor execExecutor = new DockerExecExecutor(gateway);
            new SandboxWorkspaceService(execExecutor)
                    .prepareWorkspace(cid, quietProgram, jobDeadline, () -> lifecycle.destroyImmediately(cid, jobDeadline));
            CompilationResult compileRes = new SandboxCompilationService(execExecutor)
                    .compile(cid, jobDeadline, () -> lifecycle.destroyImmediately(cid, jobDeadline));
            assertTrue(compileRes.isSuccess(), "Expected compilation to succeed: " + compileRes.diagnostics());

            // Quiet sleep (2100ms) exceeds responseTimeout (900ms) -> must still complete with exit 0!
            SandboxExecutionService runner = new SandboxExecutionService(execExecutor, gateway, lifecycle);
            ExecutionResult quietRes = runner.execute(
                    cid, jobDeadline, null, Duration.ofSeconds(6), () -> lifecycle.destroyImmediately(cid, jobDeadline));
            assertEquals(ExecutionOutcome.EXECUTION_SUCCESS, quietRes.outcome(), "Expected quiet sleep past 900ms handshake timeout to complete");
            assertEquals(0, quietRes.exitCode());
            assertEquals("quiet-npipe-ok\n", quietRes.stdoutExcerpt());
            assertEquals(0, bundle.execBulkhead().healthSnapshot().activePermits());
            assertEquals(maxPermits, bundle.execBulkhead().healthSnapshot().availablePermits());

            // Saturate all execution permits, verify cleanup on segregated cleanupClient STILL removes container cleanly
            List<PermitLease> saturatedLeases = new ArrayList<>();
            for (int i = 0; i < maxPermits; i++) {
                saturatedLeases.add(bundle.execBulkhead()
                        .tryAcquire("sat-" + i, new InFlightHttpCallHandle())
                        .orElseThrow());
            }
            assertEquals(0, bundle.execBulkhead().healthSnapshot().availablePermits());

            // New execution rejected zero-wait when bulkhead saturated
            ExecResult rejectedExec = execExecutor.execute(
                    cid, List.of("/bin/echo", "nope"), null, Duration.ofSeconds(2), () -> {});
            assertEquals(ExecResult.TerminationReason.EXEC_FAILED, rejectedExec.terminationReason());

            // Segregated cleanup succeeds even with zero available execution permits!
            lifecycle.destroySafely(cid, jobDeadline);
            containerId = null;

            // Release synthetic saturation leases and verify container is truly gone
            saturatedLeases.forEach(PermitLease::close);
            assertEquals(maxPermits, bundle.execBulkhead().healthSnapshot().availablePermits());
            assertThrows(NotFoundException.class, () -> gateway.inspectContainer(cid));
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
