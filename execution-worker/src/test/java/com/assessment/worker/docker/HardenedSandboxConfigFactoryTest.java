package com.assessment.worker.docker;

import com.assessment.worker.config.AppArmorMode;
import com.assessment.worker.config.DockerConnectionConfig;
import com.assessment.worker.config.SandboxLimitsConfig;
import com.assessment.worker.config.SeccompProfileLoader;
import com.github.dockerjava.api.command.CreateContainerCmd;
import com.github.dockerjava.api.model.Capability;
import com.github.dockerjava.api.model.HostConfig;
import com.github.dockerjava.api.model.Ulimit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.net.URI;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class HardenedSandboxConfigFactoryTest {

    @Mock
    private CreateContainerCmd createCmd;

    private DockerConnectionConfig sampleConfig() {
        return new DockerConnectionConfig(
                URI.create("unix:///var/run/docker.sock"),
                DockerConnectionConfig.ApiNegotiationMode.UNVERSIONED,
                DockerConnectionConfig.DEFAULT_PINNED_IMAGE,
                "linux",
                "amd64",
                Duration.ofSeconds(2),
                Duration.ofSeconds(5),
                Duration.ofSeconds(2),
                16,
                "worker-instance-123"
        );
    }

    @Test
    void appArmorDefaultsToEnforcedAndRequiresExplicitWsl2DevOverride() {
        assertEquals(AppArmorMode.ENFORCED, AppArmorMode.fromEnvironment(Map.of()));
        assertEquals(AppArmorMode.WSL2_DEV_DISABLED,
                AppArmorMode.fromEnvironment(Map.of(AppArmorMode.ENV_VAR, "WSL2_DEV_DISABLED")));
        assertThrows(IllegalArgumentException.class,
                () -> AppArmorMode.fromEnvironment(Map.of(AppArmorMode.ENV_VAR, "DISABLED")));
    }

    @Test
    void appliesAllMandatoryM1M2SecurityControlsAndAppArmorWhenEnforced() {
        when(createCmd.withUser(anyString())).thenReturn(createCmd);
        when(createCmd.withEnv(anyList())).thenReturn(createCmd);
        when(createCmd.withNetworkDisabled(anyBoolean())).thenReturn(createCmd);
        when(createCmd.withCmd(anyList())).thenReturn(createCmd);
        when(createCmd.withLabels(anyMap())).thenReturn(createCmd);
        when(createCmd.withHostConfig(any(HostConfig.class))).thenReturn(createCmd);

        SeccompProfileLoader.VerifiedSeccompProfile seccomp = SeccompProfileLoader.loadFromEnvironment(Map.of());
        HardenedSandboxConfigFactory factory = new HardenedSandboxConfigFactory(
                sampleConfig(),
                SandboxLimitsConfig.standardM2Defaults(),
                AppArmorMode.ENFORCED,
                seccomp
        );

        UUID jobId = UUID.randomUUID();
        factory.configure(createCmd, jobId, 7L);

        verify(createCmd).withUser("65534:65534");
        verify(createCmd).withEnv(List.of("LANG=C.UTF-8", "LC_ALL=C.UTF-8"));
        verify(createCmd).withNetworkDisabled(true);
        verify(createCmd).withCmd(List.of("/bin/sleep", "60"));
        verify(createCmd).withLabels(Map.of(
                "assessment.sandbox", "true",
                "assessment.worker_instance_id", "worker-instance-123",
                "assessment.job_id", jobId.toString(),
                "assessment.fencing_token", "7"
        ));

        ArgumentCaptor<HostConfig> hcCaptor = ArgumentCaptor.forClass(HostConfig.class);
        verify(createCmd).withHostConfig(hcCaptor.capture());
        HostConfig hc = hcCaptor.getValue();

        assertEquals(Boolean.FALSE, hc.getPrivileged());
        assertEquals(List.of(Capability.ALL), List.of(hc.getCapDrop()));
        assertTrue(hc.getCapAdd() == null || hc.getCapAdd().length == 0);
        assertEquals("none", hc.getNetworkMode());
        assertEquals(Boolean.TRUE, hc.getReadonlyRootfs());
        assertTrue(hc.getBinds() == null || hc.getBinds().length == 0);
        assertTrue(hc.getMounts() == null || hc.getMounts().isEmpty());
        assertEquals("private", hc.getIpcMode());
        assertEquals(100_000L, hc.getCpuPeriod());
        assertEquals(50_000L, hc.getCpuQuota());
        assertEquals(256L * 1024 * 1024, hc.getMemory());
        assertEquals(256L * 1024 * 1024, hc.getMemorySwap());
        assertEquals(Boolean.FALSE, hc.getOomKillDisable());
        assertEquals(64L, hc.getPidsLimit());
        assertEquals(2, hc.getUlimits().length);
        assertNotNull(findUlimit(hc.getUlimits(), "nofile"));
        assertEquals(64L, findUlimit(hc.getUlimits(), "nofile").getHardLong());
        assertEquals(4_194_304L, findUlimit(hc.getUlimits(), "fsize").getHardLong());
        assertEquals("rw,noexec,nosuid,nodev,size=32m,uid=65534,gid=65534,mode=0755",
                hc.getTmpFs().get("/workspace"));
        assertEquals("rw,noexec,nosuid,nodev,size=16m,uid=65534,gid=65534,mode=0700",
                hc.getTmpFs().get("/tmp"));
        assertEquals("rw,noexec,nosuid,nodev,size=4m,uid=65533,gid=65533,mode=0755",
                hc.getTmpFs().get("/sandbox-io"));
        assertTrue(hc.getSecurityOpts().contains("no-new-privileges:true"));
        assertTrue(hc.getSecurityOpts().contains("apparmor=docker-default"));
        assertTrue(hc.getSecurityOpts().stream().anyMatch(s -> s.startsWith("seccomp=")));
    }

    @Test
    void omitsAppArmorOnlyWhenExplicitlyWsl2DevDisabled() {
        SeccompProfileLoader.VerifiedSeccompProfile seccomp = SeccompProfileLoader.loadFromEnvironment(Map.of());
        HardenedSandboxConfigFactory factory = new HardenedSandboxConfigFactory(
                sampleConfig(),
                SandboxLimitsConfig.standardM2Defaults(),
                AppArmorMode.WSL2_DEV_DISABLED,
                seccomp
        );

        HostConfig hc = factory.buildHostConfig();
        assertTrue(hc.getSecurityOpts().contains("no-new-privileges:true"));
        assertFalse(hc.getSecurityOpts().contains("apparmor=docker-default"));
        assertTrue(hc.getSecurityOpts().stream().anyMatch(s -> s.startsWith("seccomp=")));
    }

    private static Ulimit findUlimit(Ulimit[] ulimits, String name) {
        for (Ulimit u : ulimits) {
            if (name.equals(u.getName())) {
                return u;
            }
        }
        return null;
    }
}
