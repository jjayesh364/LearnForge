package com.assessment.worker.docker;

import com.assessment.worker.config.AppArmorMode;
import com.assessment.worker.config.DockerConnectionConfig;
import com.assessment.worker.config.SandboxLimitsConfig;
import com.assessment.worker.config.SeccompProfileLoader.VerifiedSeccompProfile;
import com.github.dockerjava.api.command.CreateContainerCmd;
import com.github.dockerjava.api.model.Capability;
import com.github.dockerjava.api.model.HostConfig;
import com.github.dockerjava.api.model.Ulimit;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * Configures {@link CreateContainerCmd} with every mandatory M1/M2 container isolation control.
 * Prohibits privileged mode, extra capabilities, host bind mounts, Docker socket mounts,
 * network access, writable rootfs, and student-supplied setup/wait commands.
 */
public class HardenedSandboxConfigFactory {

    private final DockerConnectionConfig connectionConfig;
    private final SandboxLimitsConfig limitsConfig;
    private final AppArmorMode appArmorMode;
    private final VerifiedSeccompProfile seccompProfile;

    public HardenedSandboxConfigFactory(
            DockerConnectionConfig connectionConfig,
            SandboxLimitsConfig limitsConfig,
            AppArmorMode appArmorMode,
            VerifiedSeccompProfile seccompProfile
    ) {
        this.connectionConfig = Objects.requireNonNull(connectionConfig, "connectionConfig must not be null");
        this.limitsConfig = Objects.requireNonNull(limitsConfig, "limitsConfig must not be null");
        this.appArmorMode = Objects.requireNonNull(appArmorMode, "appArmorMode must not be null");
        this.seccompProfile = Objects.requireNonNull(seccompProfile, "seccompProfile must not be null");
    }

    public void configure(CreateContainerCmd cmd, UUID jobId, Long fencingToken) {
        Objects.requireNonNull(cmd, "cmd must not be null");
        Objects.requireNonNull(jobId, "jobId must not be null");

        Map<String, String> labels = buildLabels(jobId, fencingToken);
        HostConfig hostConfig = buildHostConfig();

        cmd.withUser(limitsConfig.uidGid())
                .withEnv(limitsConfig.environment())
                .withNetworkDisabled(true)
                .withCmd(limitsConfig.waitingCommand())
                .withLabels(labels)
                .withHostConfig(hostConfig);
    }

    public Map<String, String> buildLabels(UUID jobId, Long fencingToken) {
        Map<String, String> labels = new LinkedHashMap<>();
        labels.put(DockerGateway.SANDBOX_LABEL_KEY, DockerGateway.SANDBOX_LABEL_VALUE);
        labels.put(DockerGateway.WORKER_INSTANCE_LABEL_KEY, connectionConfig.workerInstanceId());
        labels.put(DockerGateway.JOB_ID_LABEL_KEY, jobId.toString());
        if (fencingToken != null) {
            labels.put(DockerGateway.FENCING_TOKEN_LABEL_KEY, String.valueOf(fencingToken));
        }
        return Collections.unmodifiableMap(labels);
    }

    public HostConfig buildHostConfig() {
        List<String> securityOpts = new ArrayList<>();
        securityOpts.add("no-new-privileges:true");
        securityOpts.add("seccomp=" + seccompProfile.minifiedJson());
        if (appArmorMode == AppArmorMode.ENFORCED) {
            securityOpts.add(AppArmorMode.DOCKER_DEFAULT_PROFILE);
        }

        return HostConfig.newHostConfig()
                .withPrivileged(false)
                .withCapDrop(Capability.ALL)
                .withCapAdd(new Capability[0])
                .withNetworkMode("none")
                .withReadonlyRootfs(true)
                .withBinds(Collections.emptyList())
                .withMounts(Collections.emptyList())
                .withVolumesFrom(Collections.emptyList())
                .withIpcMode("private")
                .withCpuPeriod(limitsConfig.cpuPeriod())
                .withCpuQuota(limitsConfig.cpuQuota())
                .withMemory(limitsConfig.memoryBytes())
                .withMemorySwap(limitsConfig.memorySwapBytes())
                .withOomKillDisable(false)
                .withPidsLimit(limitsConfig.pidsLimit())
                .withUlimits(List.of(
                        new Ulimit("nofile", limitsConfig.nofileLimit(), limitsConfig.nofileLimit()),
                        new Ulimit("fsize", limitsConfig.fsizeLimitBytes(), limitsConfig.fsizeLimitBytes())
                ))
                .withTmpFs(Map.of(
                        "/workspace", limitsConfig.workspaceTmpfsOptions(),
                        "/tmp", limitsConfig.tmpTmpfsOptions(),
                        "/sandbox-io", limitsConfig.sandboxIoTmpfsOptions()
                ))
                .withSecurityOpts(Collections.unmodifiableList(securityOpts));
    }
}
