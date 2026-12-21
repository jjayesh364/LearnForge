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

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Live Docker Stage 1 test: verifies workspace creation, TAR upload with 65534:65534 ownership,
 * final permissions (0444/0555/0755), and read-only stat verification under hardened container controls.
 */
class SandboxWorkspaceIT {

    private static final String FIXED_MAIN_JAVA = """
            public class Main {
                public static void main(String[] args) {
                    System.out.println("workspace-ready");
                }
            }
            """;

    @Test
    void preparesAndVerifiesWorkspacePermissionsOnLiveHardenedContainer() throws Exception {
        DockerConnectionConfig cfg = DockerConnectionConfig.fromEnvironment(
                Map.of(
                        "WORKER_DOCKER_API_MODE", ApiNegotiationMode.EXPLICIT_1_44.name(),
                        "WORKER_DOCKER_RESPONSE_TIMEOUT_MS", "10000",
                        "WORKER_INSTANCE_ID", "it-workspace-" + UUID.randomUUID()
                ),
                Path.of(System.getProperty("user.home")),
                System.getProperty("os.name", ""),
                Files::exists
        );
        SandboxLimitsConfig limits = SandboxLimitsConfig.standardM2Defaults();
        HardenedSandboxConfigFactory configFactory = new HardenedSandboxConfigFactory(
                cfg,
                limits,
                AppArmorMode.WSL2_DEV_DISABLED,
                SeccompProfileLoader.loadFromEnvironment(Map.of())
        );

        UUID jobId = UUID.randomUUID();
        String containerId = null;
        try (WorkerTransportBundle bundle = DockerClientFactory.createTransportBundle(cfg);
             DockerJavaGateway gateway = new DockerJavaGateway(bundle);
             SandboxContainerLifecycle lifecycle = new SandboxContainerLifecycle(
                     gateway, cfg, limits, AppArmorMode.WSL2_DEV_DISABLED, configFactory)) {

            JobDeadline jobDeadline = JobDeadline.startNow();
            containerId = lifecycle.create(jobId, 1L, jobDeadline);
            lifecycle.start(containerId, jobDeadline);
            InspectContainerResponse inspected = lifecycle.inspectAndVerify(containerId, jobId, 1L, jobDeadline);
            assertTrue(Boolean.TRUE.equals(inspected.getState().getRunning()));

            String cid = containerId;
            DockerExecExecutor execExecutor = new DockerExecExecutor(gateway);
            SandboxWorkspaceService workspaceService = new SandboxWorkspaceService(execExecutor);
            workspaceService.prepareWorkspace(cid, FIXED_MAIN_JAVA, jobDeadline, () -> lifecycle.destroyImmediately(cid, jobDeadline));
            lifecycle.destroySafely(containerId, jobDeadline);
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
