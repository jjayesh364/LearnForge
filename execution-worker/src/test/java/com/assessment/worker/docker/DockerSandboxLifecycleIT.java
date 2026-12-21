package com.assessment.worker.docker;

import com.assessment.worker.config.AppArmorMode;
import com.assessment.worker.config.DockerConnectionConfig;
import com.assessment.worker.config.DockerConnectionConfig.ApiNegotiationMode;
import com.assessment.worker.config.SandboxLimitsConfig;
import com.assessment.worker.config.SeccompProfileLoader;
import com.assessment.worker.config.SeccompProfileLoader.VerifiedSeccompProfile;
import com.assessment.worker.db.LeaseStatus;
import com.assessment.worker.db.UnavailableLeaseLookupPort;
import com.assessment.worker.docker.DockerClientFactory.WorkerTransportBundle;
import com.assessment.worker.docker.DockerLifecycleException.Reason;
import com.github.dockerjava.api.command.InspectContainerResponse;
import com.github.dockerjava.api.exception.NotFoundException;
import org.junit.jupiter.api.Test;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Live Docker Engine integration tests (*IT.java) verifying API negotiation, startup health checks,
 * hardened container create -> start -> inspect -> stop -> remove lifecycle, and two-worker orphan isolation
 * against the local Docker Desktop Linux engine.
 *
 * <p>Uses explicit {@link AppArmorMode#WSL2_DEV_DISABLED} on Windows WSL2 while verifying that
 * {@link AppArmorMode#ENFORCED} fails closed when the engine lacks AppArmor. Ubuntu 24.04 LTS
 * AppArmor and production kernel seccomp enforcement remain a separate production validation gate.</p>
 */
class DockerSandboxLifecycleIT {

    private static final Logger log = LoggerFactory.getLogger(DockerSandboxLifecycleIT.class);

    private DockerConnectionConfig workerConfig(String workerId, ApiNegotiationMode apiMode) {
        return DockerConnectionConfig.fromEnvironment(
                Map.of(
                        "WORKER_DOCKER_API_MODE", apiMode.name(),
                        "WORKER_INSTANCE_ID", workerId
                ),
                Path.of(System.getProperty("user.home")),
                System.getProperty("os.name", ""),
                Files::exists
        );
    }

    @Test
    void verifiesHealthAndBothApiNegotiationModesAgainstLocalLinuxEngine() throws Exception {
        for (ApiNegotiationMode mode : List.of(ApiNegotiationMode.UNVERSIONED, ApiNegotiationMode.EXPLICIT_1_44)) {
            DockerConnectionConfig cfg = workerConfig("it-health-" + mode, mode);
            try (WorkerTransportBundle bundle = DockerClientFactory.createTransportBundle(cfg);
                 DockerJavaGateway gateway = new DockerJavaGateway(bundle)) {

                DockerHealthChecker checker = new DockerHealthChecker(gateway, cfg, AppArmorMode.WSL2_DEV_DISABLED);
                DockerHealthReport report = checker.verifyStartupHealth();

                log.info("API mode {} health report: {}", mode, report);
                assertEquals("linux", report.osType());
                assertTrue(report.seccompSupported());
                assertTrue(report.apiVersion() != null && !report.apiVersion().isBlank());
            }
        }
    }

    @Test
    void enforcesFailClosedAppArmorWhenDefaultEnforcedModeUsedOnUnsupportedEngine() throws Exception {
        DockerConnectionConfig cfg = workerConfig("it-apparmor-check", ApiNegotiationMode.UNVERSIONED);
        try (WorkerTransportBundle bundle = DockerClientFactory.createTransportBundle(cfg);
             DockerJavaGateway gateway = new DockerJavaGateway(bundle)) {

            boolean hostHasAppArmor = gateway.info().getSecurityOptions() != null
                    && gateway.info().getSecurityOptions().stream()
                    .anyMatch(s -> s != null && s.toLowerCase().contains("apparmor"));

            DockerHealthChecker checker = new DockerHealthChecker(gateway, cfg, AppArmorMode.ENFORCED);
            if (hostHasAppArmor) {
                DockerHealthReport report = checker.verifyStartupHealth();
                assertTrue(report.appArmorSupported());
            } else {
                DockerLifecycleException ex = assertThrows(
                        DockerLifecycleException.class,
                        checker::verifyStartupHealth
                );
                assertEquals(Reason.SECURITY_CONTROL_UNAVAILABLE, ex.getReason());
            }
        }
    }

    @Test
    void executesCreateStartInspectVerifyStopAndRemoveLifecycle() throws Exception {
        DockerConnectionConfig cfg = workerConfig("it-lifecycle-worker", ApiNegotiationMode.EXPLICIT_1_44);
        SandboxLimitsConfig limits = SandboxLimitsConfig.standardM2Defaults();
        VerifiedSeccompProfile seccomp = SeccompProfileLoader.loadFromEnvironment(Map.of());
        HardenedSandboxConfigFactory configFactory = new HardenedSandboxConfigFactory(
                cfg, limits, AppArmorMode.WSL2_DEV_DISABLED, seccomp
        );

        UUID jobId = UUID.randomUUID();
        long fencingToken = 1L;
        String containerId = null;

        try (WorkerTransportBundle bundle = DockerClientFactory.createTransportBundle(cfg);
             DockerJavaGateway gateway = new DockerJavaGateway(bundle);
             SandboxContainerLifecycle lifecycle = new SandboxContainerLifecycle(
                     gateway, cfg, limits, AppArmorMode.WSL2_DEV_DISABLED, configFactory
             )) {

            containerId = lifecycle.create(jobId, fencingToken);
            lifecycle.start(containerId);

            InspectContainerResponse inspected = lifecycle.inspectAndVerify(containerId, jobId, fencingToken);
            assertTrue(Boolean.TRUE.equals(inspected.getState().getRunning()));

            lifecycle.destroySafely(containerId);
            String removedId = containerId;
            containerId = null;

            assertThrows(NotFoundException.class, () -> gateway.inspectContainer(removedId));
        } finally {
            if (containerId != null) {
                try (WorkerTransportBundle cleanupBundle = DockerClientFactory.createTransportBundle(cfg);
                     DockerJavaGateway cleanupGateway = new DockerJavaGateway(cleanupBundle)) {
                    cleanupGateway.removeContainer(containerId, true, true);
                } catch (RuntimeException ignored) {
                    // Best-effort test cleanup
                }
            }
        }
    }

    @Test
    void twoWorkersShareDaemonWithoutTerminatingEachOtherOrTouchingUnrelatedContainers() throws Exception {
        String workerAId = "it-worker-a-" + UUID.randomUUID();
        String workerBId = "it-worker-b-" + UUID.randomUUID();

        DockerConnectionConfig cfgA = workerConfig(workerAId, ApiNegotiationMode.EXPLICIT_1_44);
        DockerConnectionConfig cfgB = workerConfig(workerBId, ApiNegotiationMode.EXPLICIT_1_44);

        SandboxLimitsConfig limits = SandboxLimitsConfig.standardM2Defaults();
        VerifiedSeccompProfile seccomp = SeccompProfileLoader.loadFromEnvironment(Map.of());

        HardenedSandboxConfigFactory factoryA = new HardenedSandboxConfigFactory(
                cfgA, limits, AppArmorMode.WSL2_DEV_DISABLED, seccomp);
        HardenedSandboxConfigFactory factoryB = new HardenedSandboxConfigFactory(
                cfgB, limits, AppArmorMode.WSL2_DEV_DISABLED, seccomp);

        String containerA = null;
        String containerB = null;
        String unrelatedContainer = null;

        try (WorkerTransportBundle bundleA = DockerClientFactory.createTransportBundle(cfgA);
             WorkerTransportBundle bundleB = DockerClientFactory.createTransportBundle(cfgB);
             DockerJavaGateway gatewayA = new DockerJavaGateway(bundleA);
             DockerJavaGateway gatewayB = new DockerJavaGateway(bundleB);
             SandboxContainerLifecycle lifecycleA = new SandboxContainerLifecycle(
                     gatewayA, cfgA, limits, AppArmorMode.WSL2_DEV_DISABLED, factoryA);
             SandboxContainerLifecycle lifecycleB = new SandboxContainerLifecycle(
                     gatewayB, cfgB, limits, AppArmorMode.WSL2_DEV_DISABLED, factoryB)) {

            UUID jobA = UUID.randomUUID();
            UUID jobB = UUID.randomUUID();

            // Unrelated container without assessment.sandbox=true label
            unrelatedContainer = gatewayA.createContainer(
                    cfgA.pinnedImage(),
                    cmd -> cmd.withCmd("/bin/sleep", "60")
                            .withLabels(Map.of("unrelated.test", "keep-alive"))
            );
            gatewayA.startContainer(unrelatedContainer);

            containerA = lifecycleA.create(jobA, 1L);
            lifecycleA.start(containerA);

            containerB = lifecycleB.create(jobB, 1L);
            lifecycleB.start(containerB);

            // 1. Worker B pre-DB startup cleanup (UnavailableLeaseLookupPort -> UNKNOWN)
            //    must leave Worker A and unrelated containers untouched.
            try (OrphanContainerReaper startupReaperB = new OrphanContainerReaper(
                    gatewayB, lifecycleB, cfgB, new UnavailableLeaseLookupPort())) {
                assertEquals(0, startupReaperB.reapAtStartup(Instant.now()));
            }
            assertTrue(Boolean.TRUE.equals(gatewayA.inspectContainer(containerA).getState().getRunning()));
            assertTrue(Boolean.TRUE.equals(gatewayA.inspectContainer(unrelatedContainer).getState().getRunning()));

            // 2. Worker B clean shutdown removes ONLY Worker B's container.
            try (OrphanContainerReaper shutdownReaperB = new OrphanContainerReaper(
                    gatewayB, lifecycleB, cfgB, new UnavailableLeaseLookupPort())) {
                assertEquals(1, shutdownReaperB.reapOnShutdown());
            }
            String removedB = containerB;
            containerB = null;
            assertThrows(NotFoundException.class, () -> gatewayB.inspectContainer(removedB));
            assertTrue(Boolean.TRUE.equals(gatewayA.inspectContainer(containerA).getState().getRunning()));
            assertTrue(Boolean.TRUE.equals(gatewayA.inspectContainer(unrelatedContainer).getState().getRunning()));

            // 3. Age alone never allows Worker B to remove Worker A under UNKNOWN;
            //    only conclusive EXPIRED + age threshold allows cleanup, while unrelated remains untouched.
            Thread.sleep(1_500);
            try (OrphanContainerReaper unknownAgedReaper = new OrphanContainerReaper(
                    gatewayB,
                    lifecycleB,
                    cfgB,
                    q -> LeaseStatus.UNKNOWN,
                    Duration.ofSeconds(1),
                    Duration.ofSeconds(2),
                    java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor(),
                    true
            )) {
                assertEquals(0, unknownAgedReaper.reapPeriodic(Instant.now()));
            }
            assertTrue(Boolean.TRUE.equals(gatewayA.inspectContainer(containerA).getState().getRunning()));

            try (OrphanContainerReaper expiredReaper = new OrphanContainerReaper(
                    gatewayB,
                    lifecycleB,
                    cfgB,
                    q -> q.jobId().equals(jobA) && q.fencingToken() == 1L
                            ? LeaseStatus.EXPIRED : LeaseStatus.ACTIVE,
                    Duration.ofSeconds(1),
                    Duration.ofSeconds(2),
                    java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor(),
                    true
            )) {
                assertEquals(1, expiredReaper.reapPeriodic(Instant.now()));
            }
            String removedA = containerA;
            containerA = null;
            assertThrows(NotFoundException.class, () -> gatewayA.inspectContainer(removedA));
            assertTrue(Boolean.TRUE.equals(gatewayA.inspectContainer(unrelatedContainer).getState().getRunning()));
        } finally {
            try (WorkerTransportBundle cleanupBundle = DockerClientFactory.createTransportBundle(cfgA);
                 DockerJavaGateway cleanupGateway = new DockerJavaGateway(cleanupBundle)) {
                for (String leftover : List.of(
                        containerA != null ? containerA : "",
                        containerB != null ? containerB : "",
                        unrelatedContainer != null ? unrelatedContainer : ""
                )) {
                    if (!leftover.isBlank()) {
                        try {
                            cleanupGateway.removeContainer(leftover, true, true);
                        } catch (RuntimeException ignored) {
                            // Ignore already removed
                        }
                    }
                }
            } catch (RuntimeException ignored) {
                // Best-effort cleanup
            }
        }
    }
}
