package com.assessment.worker.docker;

/**
 * Verified startup snapshot of the Docker Engine and locally pinned sandbox base image.
 */
public record DockerHealthReport(
        String engineVersion,
        String apiVersion,
        String osType,
        String architecture,
        String cgroupVersion,
        boolean appArmorSupported,
        boolean seccompSupported,
        String verifiedImageId
) {
}
