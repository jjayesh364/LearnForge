package com.assessment.worker.config;

import java.util.List;

/**
 * Immutable M1/M2 resource and filesystem bounds applied to every Java 21 sandbox container.
 */
public record SandboxLimitsConfig(
        String uidGid,
        long cpuPeriod,
        long cpuQuota,
        long memoryBytes,
        long memorySwapBytes,
        long pidsLimit,
        long nofileLimit,
        long fsizeLimitBytes,
        String workspaceTmpfsOptions,
        String tmpTmpfsOptions,
        String sandboxIoTmpfsOptions,
        List<String> waitingCommand,
        List<String> environment
) {
    public static SandboxLimitsConfig standardM2Defaults() {
        return new SandboxLimitsConfig(
                "65534:65534",
                100_000L,
                50_000L,
                256L * 1024 * 1024,
                256L * 1024 * 1024,
                64L,
                64L,
                4_194_304L,
                "rw,noexec,nosuid,nodev,size=32m,uid=65534,gid=65534,mode=0755",
                "rw,noexec,nosuid,nodev,size=16m,uid=65534,gid=65534,mode=0700",
                "rw,noexec,nosuid,nodev,size=4m,uid=65533,gid=65533,mode=0755",
                List.of("/bin/sleep", "60"),
                List.of("LANG=C.UTF-8", "LC_ALL=C.UTF-8")
        );
    }
}
