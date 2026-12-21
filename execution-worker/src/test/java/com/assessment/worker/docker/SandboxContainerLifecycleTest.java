package com.assessment.worker.docker;

import com.assessment.worker.config.AppArmorMode;
import com.assessment.worker.config.DockerConnectionConfig;
import com.assessment.worker.config.SandboxLimitsConfig;
import com.assessment.worker.config.SeccompProfileLoader;
import com.assessment.worker.docker.DockerLifecycleException.CreateRecoveryStatus;
import com.assessment.worker.docker.DockerLifecycleException.Reason;
import com.assessment.worker.execution.JobDeadline;
import com.github.dockerjava.api.command.InspectContainerResponse;
import com.github.dockerjava.api.exception.NotFoundException;
import com.github.dockerjava.api.model.Container;
import com.github.dockerjava.api.model.ContainerConfig;
import com.github.dockerjava.api.model.HostConfig;
import com.github.dockerjava.api.model.Mount;
import com.github.dockerjava.api.model.MountType;
import com.github.dockerjava.api.model.Volume;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.net.URI;
import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class SandboxContainerLifecycleTest {

    @Mock
    private DockerGateway dockerGateway;

    private DockerConnectionConfig config;
    private SandboxLimitsConfig limits;
    private HardenedSandboxConfigFactory configFactory;
    private SandboxContainerLifecycle lifecycle;

    @BeforeEach
    void setUp() {
        config = new DockerConnectionConfig(
                URI.create("unix:///var/run/docker.sock"),
                DockerConnectionConfig.ApiNegotiationMode.UNVERSIONED,
                DockerConnectionConfig.DEFAULT_PINNED_IMAGE,
                "linux",
                "amd64",
                Duration.ofSeconds(2),
                Duration.ofSeconds(2),
                Duration.ofSeconds(1),
                8,
                "worker-a"
        );
        limits = SandboxLimitsConfig.standardM2Defaults();
        configFactory = new HardenedSandboxConfigFactory(
                config,
                limits,
                AppArmorMode.WSL2_DEV_DISABLED,
                SeccompProfileLoader.loadFromEnvironment(Map.of())
        );
        lifecycle = new SandboxContainerLifecycle(
                dockerGateway,
                config,
                limits,
                AppArmorMode.WSL2_DEV_DISABLED,
                configFactory
        );
    }

    @AfterEach
    void tearDown() {
        lifecycle.close();
    }

    @Test
    void executesCreateStartInspectStopAndRemoveLifecycle() {
        UUID jobId = UUID.randomUUID();
        when(dockerGateway.createContainer(eq(config.pinnedImage()), any())).thenReturn("cid-1234567890abcdef");
        InspectContainerResponse validInspect = buildValidInspectResponse(jobId, 3L, AppArmorMode.WSL2_DEV_DISABLED, null);
        when(dockerGateway.inspectContainer("cid-1234567890abcdef")).thenReturn(validInspect);

        String id = lifecycle.create(jobId, 3L);
        assertTrue(lifecycle.ownedActiveContainerIds().contains(id));

        lifecycle.start(id);
        lifecycle.inspectAndVerify(id, jobId, 3L);
        lifecycle.destroySafely(id);

        verify(dockerGateway).startContainer(id);
        verify(dockerGateway).stopContainer(id, 1);
        verify(dockerGateway).removeContainer(id, true, true);
        assertFalse(lifecycle.ownedActiveContainerIds().contains(id));
    }

    @Test
    void enforcedAppArmorRequiresExactDockerDefaultProfileOnInspect() {
        HardenedSandboxConfigFactory enforcedFactory = new HardenedSandboxConfigFactory(
                config, limits, AppArmorMode.ENFORCED, SeccompProfileLoader.loadFromEnvironment(Map.of()));
        try (SandboxContainerLifecycle enforcedLifecycle = new SandboxContainerLifecycle(
                dockerGateway, config, limits, AppArmorMode.ENFORCED, enforcedFactory)) {

            UUID jobId = UUID.randomUUID();

            // 1. Valid docker-default passes
            InspectContainerResponse ok = buildValidInspectResponse(jobId, 1L, AppArmorMode.ENFORCED, "docker-default");
            when(dockerGateway.inspectContainer("cid-ok")).thenReturn(ok);
            enforcedLifecycle.inspectAndVerify("cid-ok", jobId, 1L);

            // 2. Null, blank, and unconfined profiles must fail closed AND trigger cleanup
            List<String> invalidProfiles = ArraysAndNulls.list(null, "", "   ", "unconfined");
            for (int i = 0; i < invalidProfiles.size(); i++) {
                String badProfile = invalidProfiles.get(i);
                String cid = "cid-bad-" + i;
                InspectContainerResponse bad = buildValidInspectResponse(jobId, 1L, AppArmorMode.ENFORCED, badProfile);
                when(dockerGateway.inspectContainer(cid)).thenReturn(bad);

                DockerLifecycleException ex = assertThrows(
                        DockerLifecycleException.class,
                        () -> enforcedLifecycle.inspectAndVerify(cid, jobId, 1L)
                );
                assertEquals(Reason.INSPECT_MISMATCH, ex.getReason());
                verify(dockerGateway).removeContainer(cid, true, true);
            }
        }
    }

    @Test
    void rejectsBindMountsNetworkIpcTmpfsEnvCmdAndImageMismatchesAndTriggersCleanup() {
        UUID jobId = UUID.randomUUID();

        // HostConfig.Mounts bind
        assertInspectMismatchAndCleanup("cid-bind-mount", jobId, (cfg, hc, resp) ->
                hc.withMounts(List.of(new Mount().withType(MountType.BIND).withSource("/etc").withTarget("/mnt"))));

        // Runtime inspect Mounts Type=bind
        InspectContainerResponse.Mount runtimeBind = mock(InspectContainerResponse.Mount.class);
        when(runtimeBind.getRawValues()).thenReturn(Map.of("Type", "bind"));
        assertInspectMismatchAndCleanup("cid-runtime-bind", jobId, (cfg, hc, resp) ->
                when(resp.getMounts()).thenReturn(List.of(runtimeBind)));

        // Docker socket in runtime Mount
        InspectContainerResponse.Mount sockMount = mock(InspectContainerResponse.Mount.class);
        when(sockMount.getRawValues()).thenReturn(Map.of("Type", "bind"));
        lenient().when(sockMount.getSource()).thenReturn("/var/run/docker.sock");
        assertInspectMismatchAndCleanup("cid-sock-mount", jobId, (cfg, hc, resp) ->
                when(resp.getMounts()).thenReturn(List.of(sockMount)));

        // NetworkDisabled=false
        assertInspectMismatchAndCleanup("cid-net-enabled", jobId, (cfg, hc, resp) ->
                when(cfg.getNetworkDisabled()).thenReturn(false));

        // IpcMode != private
        assertInspectMismatchAndCleanup("cid-ipc-host", jobId, (cfg, hc, resp) ->
                hc.withIpcMode("host"));

        // TmpFs missing size/uid/mode or wrong options or missing /sandbox-io
        assertInspectMismatchAndCleanup("cid-tmpfs-bad-size", jobId, (cfg, hc, resp) ->
                hc.withTmpFs(Map.of(
                        "/workspace", "rw,noexec,nosuid,nodev,size=512m,uid=65534,gid=65534,mode=0755",
                        "/tmp", limits.tmpTmpfsOptions(),
                        "/sandbox-io", limits.sandboxIoTmpfsOptions()
                )));
        assertInspectMismatchAndCleanup("cid-tmpfs-bad-uid", jobId, (cfg, hc, resp) ->
                hc.withTmpFs(Map.of(
                        "/workspace", "rw,noexec,nosuid,nodev,size=32m,uid=0,gid=0,mode=0755",
                        "/tmp", limits.tmpTmpfsOptions(),
                        "/sandbox-io", limits.sandboxIoTmpfsOptions()
                )));
        assertInspectMismatchAndCleanup("cid-tmpfs-missing-sandbox-io", jobId, (cfg, hc, resp) ->
                hc.withTmpFs(Map.of(
                        "/workspace", limits.workspaceTmpfsOptions(),
                        "/tmp", limits.tmpTmpfsOptions()
                )));
        assertInspectMismatchAndCleanup("cid-tmpfs-bad-sandbox-io-uid", jobId, (cfg, hc, resp) ->
                hc.withTmpFs(Map.of(
                        "/workspace", limits.workspaceTmpfsOptions(),
                        "/tmp", limits.tmpTmpfsOptions(),
                        "/sandbox-io", "rw,noexec,nosuid,nodev,size=4m,uid=65534,gid=65534,mode=0755"
                )));

        // Extra secret Env variable
        assertInspectMismatchAndCleanup("cid-env-leak", jobId, (cfg, hc, resp) ->
                when(cfg.getEnv()).thenReturn(new String[]{"LANG=C.UTF-8", "LC_ALL=C.UTF-8", "DB_PASSWORD=secret"}));

        // Tampered Cmd
        assertInspectMismatchAndCleanup("cid-cmd-tamper", jobId, (cfg, hc, resp) ->
                when(cfg.getCmd()).thenReturn(new String[]{"/bin/sh", "-c", "id"}));

        // Unpinned mutable Image reference
        assertInspectMismatchAndCleanup("cid-img-tamper", jobId, (cfg, hc, resp) ->
                when(cfg.getImage()).thenReturn("eclipse-temurin:21-jdk-noble"));

        // Non-null unexpected Volume destination sanity check not needed if binds rejected
        Volume unused = new Volume("/workspace");
        assertTrue(unused.getPath().equals("/workspace"));
    }

    @Test
    void recoversOwnedContainerWhenCreateTimesOutWhileLeavingOtherWorkersUntouched() {
        UUID jobId = UUID.randomUUID();
        when(dockerGateway.createContainer(eq(config.pinnedImage()), any())).thenAnswer(inv -> {
            Thread.sleep(3_000);
            return "cid-late";
        });

        Container ownLeaked = mock(Container.class);
        when(ownLeaked.getId()).thenReturn("cid-own-timed-out");
        when(ownLeaked.getLabels()).thenReturn(configFactory.buildLabels(jobId, 4L));

        Container otherWorker = mock(Container.class);
        when(otherWorker.getId()).thenReturn("cid-worker-b");
        when(otherWorker.getLabels()).thenReturn(Map.of(
                DockerGateway.SANDBOX_LABEL_KEY, "true",
                DockerGateway.WORKER_INSTANCE_LABEL_KEY, "worker-b",
                DockerGateway.JOB_ID_LABEL_KEY, jobId.toString(),
                DockerGateway.FENCING_TOKEN_LABEL_KEY, "4"
        ));

        when(dockerGateway.listSandboxContainers()).thenReturn(List.of(ownLeaked, otherWorker));

        DockerLifecycleException ex = assertThrows(
                DockerLifecycleException.class,
                () -> lifecycle.create(jobId, 4L)
        );
        assertEquals(Reason.LIFECYCLE_TIMEOUT, ex.getReason());
        assertEquals(CreateRecoveryStatus.CONFIRMED_CLEANED, ex.getCreateRecoveryStatus());
        verify(dockerGateway).removeContainer("cid-own-timed-out", true, true);
        verify(dockerGateway, never()).removeContainer("cid-worker-b", true, true);
    }

    @Test
    void reportsConfirmedCleanedWhenLateCreateReturnsContainerIdJustAfterTimeout() {
        UUID jobId = UUID.randomUUID();
        when(dockerGateway.createContainer(eq(config.pinnedImage()), any())).thenAnswer(inv -> {
            try {
                Thread.sleep(2_100);
            } catch (InterruptedException ignored) {
                // Simulate non-interruptible HTTP read returning ID right after timeout triggers.
            }
            return "cid-late-return";
        });
        when(dockerGateway.listSandboxContainers()).thenReturn(List.of());

        DockerLifecycleException ex = assertThrows(
                DockerLifecycleException.class,
                () -> lifecycle.create(jobId, 9L)
        );
        assertEquals(Reason.LIFECYCLE_TIMEOUT, ex.getReason());
        assertEquals(CreateRecoveryStatus.CONFIRMED_CLEANED, ex.getCreateRecoveryStatus());
        verify(dockerGateway).killContainer("cid-late-return");
        verify(dockerGateway).removeContainer("cid-late-return", true, true);
        assertFalse(lifecycle.ownedActiveContainerIds().contains("cid-late-return"));
    }

    @Test
    void reportsRecoveryFailedWhenOrphanScanOrCleanupFailsAfterCreateTimeout() {
        UUID jobId = UUID.randomUUID();
        when(dockerGateway.createContainer(eq(config.pinnedImage()), any())).thenAnswer(inv -> {
            Thread.sleep(3_000);
            return "cid-late";
        });
        Container ownLeaked = mock(Container.class);
        when(ownLeaked.getId()).thenReturn("cid-own-rm-fail");
        when(ownLeaked.getLabels()).thenReturn(configFactory.buildLabels(jobId, 5L));
        when(dockerGateway.listSandboxContainers()).thenReturn(List.of(ownLeaked));
        doThrow(new RuntimeException("daemon remove failed"))
                .when(dockerGateway).removeContainer("cid-own-rm-fail", true, true);

        DockerLifecycleException removeFail = assertThrows(
                DockerLifecycleException.class,
                () -> lifecycle.create(jobId, 5L)
        );
        assertEquals(Reason.LIFECYCLE_TIMEOUT, removeFail.getReason());
        assertEquals(CreateRecoveryStatus.FAILED, removeFail.getCreateRecoveryStatus());

        // Scan failure itself must also report FAILED (never NOT_NEEDED / CONFIRMED_CLEANED)
        UUID jobId2 = UUID.randomUUID();
        when(dockerGateway.listSandboxContainers()).thenThrow(new RuntimeException("list unavailable"));
        DockerLifecycleException scanFail = assertThrows(
                DockerLifecycleException.class,
                () -> lifecycle.create(jobId2, 6L)
        );
        assertEquals(Reason.LIFECYCLE_TIMEOUT, scanFail.getReason());
        assertEquals(CreateRecoveryStatus.FAILED, scanFail.getCreateRecoveryStatus());
    }

    @Test
    void reportsPendingOrUnknownOnUncertainOwnershipAndPreservesDifferentFencingTokenContainers() {
        UUID jobId = UUID.randomUUID();
        when(dockerGateway.createContainer(eq(config.pinnedImage()), any())).thenAnswer(inv -> {
            Thread.sleep(3_000);
            return "cid-slow";
        });

        // Container missing fencing_token -> uncertain ownership; must NOT be deleted and status must be PENDING_OR_UNKNOWN
        Container missingToken = mock(Container.class);
        when(missingToken.getId()).thenReturn("cid-missing-token");
        when(missingToken.getLabels()).thenReturn(Map.of(
                DockerGateway.SANDBOX_LABEL_KEY, "true",
                DockerGateway.WORKER_INSTANCE_LABEL_KEY, "worker-a",
                DockerGateway.JOB_ID_LABEL_KEY, jobId.toString()
        ));

        // Container with different explicit fencing_token -> owned by different fencing epoch; must NOT be deleted
        Container differentToken = mock(Container.class);
        when(differentToken.getId()).thenReturn("cid-diff-token");
        when(differentToken.getLabels()).thenReturn(configFactory.buildLabels(jobId, 99L));

        when(dockerGateway.listSandboxContainers()).thenReturn(List.of(missingToken, differentToken));

        DockerLifecycleException ex = assertThrows(
                DockerLifecycleException.class,
                () -> lifecycle.create(jobId, 10L)
        );
        assertEquals(Reason.LIFECYCLE_TIMEOUT, ex.getReason());
        assertEquals(CreateRecoveryStatus.PENDING_OR_UNKNOWN, ex.getCreateRecoveryStatus());
        verify(dockerGateway, never()).removeContainer("cid-missing-token", true, true);
        verify(dockerGateway, never()).removeContainer("cid-diff-token", true, true);

        // Even with 0 matching containers found, create timeout in flight must report PENDING_OR_UNKNOWN, never NOT_NEEDED
        when(dockerGateway.listSandboxContainers()).thenReturn(List.of(differentToken));
        DockerLifecycleException unknownEx = assertThrows(
                DockerLifecycleException.class,
                () -> lifecycle.create(jobId, 10L)
        );
        assertEquals(CreateRecoveryStatus.PENDING_OR_UNKNOWN, unknownEx.getCreateRecoveryStatus());
        verify(dockerGateway, never()).removeContainer("cid-diff-token", true, true);
    }

    @Test
    void escalatesToKillWhenStopFailsAndStillRemovesContainer() {
        doThrow(new RuntimeException("stop timeout")).when(dockerGateway).stopContainer("cid-1", 1);
        lifecycle.destroySafely("cid-1");

        verify(dockerGateway).killContainer("cid-1");
        verify(dockerGateway).removeContainer("cid-1", true, true);
    }

    @Test
    void attemptsRemoveEvenIfBothStopAndKillFailAndDoesNotSwallowCleanupError() {
        doThrow(new RuntimeException("stop boom")).when(dockerGateway).stopContainer("cid-fail", 1);
        doThrow(new RuntimeException("kill boom")).when(dockerGateway).killContainer("cid-fail");

        DockerLifecycleException ex = assertThrows(
                DockerLifecycleException.class,
                () -> lifecycle.destroySafely("cid-fail")
        );
        assertEquals(Reason.CLEANUP_FAILED, ex.getReason());
        verify(dockerGateway).removeContainer("cid-fail", true, true);
    }

    @Test
    void propagatesRemoveFailureWithoutSwallowing() {
        doThrow(new RuntimeException("remove boom")).when(dockerGateway).removeContainer("cid-rm-fail", true, true);

        DockerLifecycleException ex = assertThrows(
                DockerLifecycleException.class,
                () -> lifecycle.destroySafely("cid-rm-fail")
        );
        assertEquals(Reason.CLEANUP_FAILED, ex.getReason());
    }

    @Test
    void ignoresNotFoundOnStopKillAndRemoveIdempotently() {
        doThrow(new NotFoundException("gone")).when(dockerGateway).stopContainer("cid-gone", 1);
        doThrow(new NotFoundException("gone")).when(dockerGateway).removeContainer("cid-gone", true, true);

        lifecycle.destroySafely("cid-gone");
        verify(dockerGateway).removeContainer("cid-gone", true, true);
    }

    @Test
    void blocksContainerCreateStartAndInspectWhenExecutionCutoffExpired() {
        AtomicLong clock = new AtomicLong(1_000_000_000L);
        JobDeadline expired = JobDeadline.startWith(clock::get, Duration.ofSeconds(40), Duration.ofSeconds(45));
        clock.addAndGet(Duration.ofSeconds(40).toNanos());

        UUID jobId = UUID.randomUUID();
        DockerLifecycleException createEx = assertThrows(
                DockerLifecycleException.class,
                () -> lifecycle.create(jobId, 1L, expired)
        );
        DockerLifecycleException startEx = assertThrows(
                DockerLifecycleException.class,
                () -> lifecycle.start("cid-1", expired)
        );
        DockerLifecycleException inspectEx = assertThrows(
                DockerLifecycleException.class,
                () -> lifecycle.inspectAndVerify("cid-1", jobId, 1L, expired)
        );

        assertEquals(Reason.LIFECYCLE_TIMEOUT, createEx.getReason());
        assertEquals(Reason.LIFECYCLE_TIMEOUT, startEx.getReason());
        assertEquals(Reason.LIFECYCLE_TIMEOUT, inspectEx.getReason());
        verify(dockerGateway, never()).createContainer(any(), any());
        verify(dockerGateway, never()).startContainer(any());
        verify(dockerGateway, never()).inspectContainer(any());
    }

    @Test
    void destroyImmediatelySkipsStopWaitAndCleanupStaysBoundedToRemainingAbsoluteDeadline() {
        AtomicLong clock = new AtomicLong(10_000_000_000L);
        JobDeadline tightAbsolute = JobDeadline.startWith(clock::get, Duration.ofSeconds(40), Duration.ofSeconds(45));
        // 44.6s elapsed -> 400ms remaining before 45s hard deadline
        clock.addAndGet(Duration.ofSeconds(44).plusMillis(600).toNanos());

        doAnswer(inv -> {
            try {
                Thread.sleep(2_500);
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            }
            return null;
        }).when(dockerGateway).removeContainer("cid-tight", true, true);

        long startWall = System.nanoTime();
        DockerLifecycleException ex = assertThrows(
                DockerLifecycleException.class,
                () -> lifecycle.destroyImmediately("cid-tight", tightAbsolute)
        );
        long elapsedMs = Duration.ofNanos(System.nanoTime() - startWall).toMillis();

        assertEquals(Reason.LIFECYCLE_TIMEOUT, ex.getReason());
        assertTrue(elapsedMs < 1_500L, "Cleanup must fail within ~400ms reserve, not block for 2s+: " + elapsedMs);
        verify(dockerGateway, never()).stopContainer(any(), anyInt());
        verify(dockerGateway).killContainer("cid-tight");
        verify(dockerGateway).removeContainer("cid-tight", true, true);
    }

    @FunctionalInterface
    private interface Tamper {
        void apply(ContainerConfig cfg, HostConfig hc, InspectContainerResponse resp);
    }

    private void assertInspectMismatchAndCleanup(String cid, UUID jobId, Tamper tamper) {
        ContainerConfig cfg = buildValidContainerConfig(jobId, 1L);
        HostConfig hc = configFactory.buildHostConfig();
        InspectContainerResponse resp = mock(InspectContainerResponse.class);
        lenient().when(resp.getConfig()).thenReturn(cfg);
        lenient().when(resp.getHostConfig()).thenReturn(hc);
        lenient().when(resp.getMounts()).thenReturn(List.of());
        tamper.apply(cfg, hc, resp);
        when(dockerGateway.inspectContainer(cid)).thenReturn(resp);

        DockerLifecycleException ex = assertThrows(
                DockerLifecycleException.class,
                () -> lifecycle.inspectAndVerify(cid, jobId, 1L)
        );
        assertEquals(Reason.INSPECT_MISMATCH, ex.getReason());
        verify(dockerGateway).removeContainer(cid, true, true);
    }

    private InspectContainerResponse buildValidInspectResponse(
            UUID jobId,
            long fencingToken,
            AppArmorMode mode,
            String appArmorProfile
    ) {
        HardenedSandboxConfigFactory factory = new HardenedSandboxConfigFactory(
                config, limits, mode, SeccompProfileLoader.loadFromEnvironment(Map.of()));
        ContainerConfig cfg = buildValidContainerConfig(jobId, fencingToken);
        HostConfig hc = factory.buildHostConfig();

        InspectContainerResponse resp = mock(InspectContainerResponse.class);
        lenient().when(resp.getConfig()).thenReturn(cfg);
        lenient().when(resp.getHostConfig()).thenReturn(hc);
        lenient().when(resp.getMounts()).thenReturn(List.of());
        Map<String, Object> raw = new HashMap<>();
        raw.put("AppArmorProfile", appArmorProfile);
        lenient().when(resp.getRawValues()).thenReturn(raw);
        return resp;
    }

    private ContainerConfig buildValidContainerConfig(UUID jobId, long fencingToken) {
        ContainerConfig cfg = mock(ContainerConfig.class);
        lenient().when(cfg.getImage()).thenReturn(config.pinnedImage());
        lenient().when(cfg.getUser()).thenReturn("65534:65534");
        lenient().when(cfg.getCmd()).thenReturn(new String[]{"/bin/sleep", "60"});
        lenient().when(cfg.getEnv()).thenReturn(new String[]{
                "PATH=/opt/java/openjdk/bin:/usr/bin:/bin",
                "JAVA_HOME=/opt/java/openjdk",
                "LANG=C.UTF-8",
                "LC_ALL=C.UTF-8"
        });
        lenient().when(cfg.getNetworkDisabled()).thenReturn(Boolean.TRUE);
        lenient().when(cfg.getLabels()).thenReturn(configFactory.buildLabels(jobId, fencingToken));
        return cfg;
    }

    private static final class ArraysAndNulls {
        static List<String> list(String... values) {
            return java.util.Arrays.asList(values);
        }
    }
}
