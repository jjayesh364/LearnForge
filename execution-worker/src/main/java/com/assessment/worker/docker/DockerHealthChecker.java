package com.assessment.worker.docker;

import com.assessment.worker.config.AppArmorMode;
import com.assessment.worker.config.DockerConnectionConfig;
import com.assessment.worker.docker.DockerLifecycleException.Reason;
import com.github.dockerjava.api.command.InspectImageResponse;
import com.github.dockerjava.api.exception.NotFoundException;
import com.github.dockerjava.api.model.Info;
import com.github.dockerjava.api.model.Version;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.List;
import java.util.Locale;
import java.util.Objects;

/**
 * Validates Docker daemon reachability, Linux engine mode, minimum API compatibility (>= 1.44),
 * AppArmor availability (fail-closed when ENFORCED), and local presence of the exact pinned Java image digest.
 * Never pulls images automatically.
 */
public class DockerHealthChecker {

    private static final Logger log = LoggerFactory.getLogger(DockerHealthChecker.class);
    private static final int MIN_API_MAJOR = 1;
    private static final int MIN_API_MINOR = 44;

    private final DockerGateway dockerGateway;
    private final DockerConnectionConfig connectionConfig;
    private final AppArmorMode appArmorMode;

    public DockerHealthChecker(
            DockerGateway dockerGateway,
            DockerConnectionConfig connectionConfig,
            AppArmorMode appArmorMode
    ) {
        this.dockerGateway = Objects.requireNonNull(dockerGateway, "dockerGateway must not be null");
        this.connectionConfig = Objects.requireNonNull(connectionConfig, "connectionConfig must not be null");
        this.appArmorMode = Objects.requireNonNull(appArmorMode, "appArmorMode must not be null");
    }

    public DockerHealthReport verifyStartupHealth() {
        try {
            dockerGateway.ping();
        } catch (RuntimeException ex) {
            throw new DockerLifecycleException(
                    Reason.DOCKER_UNAVAILABLE,
                    "Docker Engine is unreachable at " + connectionConfig.dockerHost(),
                    ex
            );
        }

        Version version;
        Info info;
        try {
            version = dockerGateway.version();
            info = dockerGateway.info();
        } catch (RuntimeException ex) {
            throw new DockerLifecycleException(
                    Reason.DOCKER_UNAVAILABLE,
                    "Failed to query Docker Engine version or info",
                    ex
            );
        }

        validateApiVersion(version);
        validateEngineOsAndArch(version, info);

        List<String> secOpts = info.getSecurityOptions() != null ? info.getSecurityOptions() : List.of();
        boolean seccompSupported = hasSecurityOption(secOpts, "seccomp");
        boolean appArmorSupported = hasSecurityOption(secOpts, "apparmor");

        if (!seccompSupported) {
            throw new DockerLifecycleException(
                    Reason.SECURITY_CONTROL_UNAVAILABLE,
                    "Docker Engine does not report seccomp security support"
            );
        }

        if (appArmorMode == AppArmorMode.ENFORCED && !appArmorSupported) {
            throw new DockerLifecycleException(
                    Reason.SECURITY_CONTROL_UNAVAILABLE,
                    "AppArmor is ENFORCED but Docker Engine does not support AppArmor; failing closed"
            );
        }
        if (appArmorMode == AppArmorMode.WSL2_DEV_DISABLED) {
            log.warn("AppArmor explicitly set to WSL2_DEV_DISABLED for Windows Docker Desktop dev; Ubuntu 24.04 LTS validation remains mandatory.");
        }

        InspectImageResponse image = verifyPinnedImagePresentLocally();
        String cgroupVersion = info.getCGroupVersion();

        log.info("Docker startup health verified: engine={}, api={}, os={}, arch={}, cgroup={}, appArmorSupported={}, seccompSupported={}",
                version.getVersion(),
                version.getApiVersion(),
                info.getOsType(),
                info.getArchitecture(),
                cgroupVersion,
                appArmorSupported,
                seccompSupported);

        return new DockerHealthReport(
                version.getVersion(),
                version.getApiVersion(),
                info.getOsType(),
                info.getArchitecture(),
                cgroupVersion,
                appArmorSupported,
                seccompSupported,
                image.getId()
        );
    }

    private void validateApiVersion(Version version) {
        String apiVersion = version != null ? version.getApiVersion() : null;
        if (apiVersion == null || apiVersion.isBlank()) {
            throw new DockerLifecycleException(Reason.API_INCOMPATIBLE, "Docker Engine returned empty API version");
        }
        String[] parts = apiVersion.trim().split("\\.");
        if (parts.length < 2) {
            throw new DockerLifecycleException(Reason.API_INCOMPATIBLE, "Unrecognized Docker API version: " + apiVersion);
        }
        try {
            int major = Integer.parseInt(parts[0]);
            int minor = Integer.parseInt(parts[1]);
            if (major < MIN_API_MAJOR || (major == MIN_API_MAJOR && minor < MIN_API_MINOR)) {
                throw new DockerLifecycleException(
                        Reason.API_INCOMPATIBLE,
                        "Docker API " + apiVersion + " is below required minimum 1.44"
                );
            }
        } catch (NumberFormatException ex) {
            throw new DockerLifecycleException(Reason.API_INCOMPATIBLE, "Invalid Docker API version: " + apiVersion, ex);
        }
    }

    private void validateEngineOsAndArch(Version version, Info info) {
        String osType = info != null && info.getOsType() != null
                ? info.getOsType()
                : (version != null ? version.getOperatingSystem() : null);
        if (osType == null || !connectionConfig.expectedOs().equalsIgnoreCase(osType.trim())) {
            throw new DockerLifecycleException(
                    Reason.ENGINE_UNSUPPORTED,
                    "Expected Docker Engine OS '" + connectionConfig.expectedOs() + "' but got '" + osType + "'"
            );
        }

        String rawArch = info != null && info.getArchitecture() != null
                ? info.getArchitecture()
                : (version != null ? version.getArch() : null);
        String normalizedEngineArch = normalizeArch(rawArch);
        String normalizedExpectedArch = normalizeArch(connectionConfig.expectedArchitecture());
        if (!normalizedExpectedArch.equals(normalizedEngineArch)) {
            throw new DockerLifecycleException(
                    Reason.ENGINE_UNSUPPORTED,
                    "Expected Docker Engine architecture '" + normalizedExpectedArch + "' but got '" + rawArch + "'"
            );
        }
    }

    private InspectImageResponse verifyPinnedImagePresentLocally() {
        String pinnedRef = connectionConfig.pinnedImage();
        InspectImageResponse image;
        try {
            image = dockerGateway.inspectImage(pinnedRef);
        } catch (NotFoundException ex) {
            throw new DockerLifecycleException(
                    Reason.IMAGE_NOT_FOUND,
                    "Pinned sandbox image is missing locally (auto-pull is strictly disabled): " + pinnedRef,
                    ex
            );
        } catch (RuntimeException ex) {
            throw new DockerLifecycleException(
                    Reason.DOCKER_UNAVAILABLE,
                    "Failed to inspect local pinned image " + pinnedRef,
                    ex
            );
        }

        if (image == null) {
            throw new DockerLifecycleException(Reason.IMAGE_NOT_FOUND, "Docker returned null inspect response for " + pinnedRef);
        }

        String imageOs = image.getOs();
        if (imageOs == null || !connectionConfig.expectedOs().equalsIgnoreCase(imageOs.trim())) {
            throw new DockerLifecycleException(
                    Reason.ENGINE_UNSUPPORTED,
                    "Pinned image OS mismatch: expected " + connectionConfig.expectedOs() + " but found " + imageOs
            );
        }

        String expectedRepo = extractRepositoryWithoutTag(pinnedRef);
        String expectedDigest = extractDigestSuffix(pinnedRef);
        List<String> repoDigests = image.getRepoDigests() != null ? image.getRepoDigests() : List.of();
        boolean digestMatched = repoDigests.stream()
                .anyMatch(d -> matchesExactRepoDigest(d, expectedRepo, expectedDigest));
        if (!digestMatched) {
            throw new DockerLifecycleException(
                    Reason.IMAGE_DIGEST_MISMATCH,
                    "Local image RepoDigests do not match required pinned repository digest "
                            + expectedRepo + "@" + expectedDigest
            );
        }
        return image;
    }

    static boolean matchesExactRepoDigest(String repoDigestEntry, String expectedRepo, String expectedDigest) {
        if (repoDigestEntry == null || repoDigestEntry.isBlank()) {
            return false;
        }
        int atIdx = repoDigestEntry.indexOf('@');
        if (atIdx <= 0) {
            return false;
        }
        String entryRepo = repoDigestEntry.substring(0, atIdx).toLowerCase(Locale.ROOT);
        String entryDigest = repoDigestEntry.substring(atIdx + 1).toLowerCase(Locale.ROOT);
        if (!expectedDigest.equalsIgnoreCase(entryDigest)) {
            return false;
        }
        String normalizedExpectedRepo = expectedRepo.toLowerCase(Locale.ROOT);
        return entryRepo.equals(normalizedExpectedRepo) || entryRepo.endsWith("/" + normalizedExpectedRepo);
    }

    private static String extractRepositoryWithoutTag(String pinnedRef) {
        int atIdx = pinnedRef.indexOf("@sha256:");
        if (atIdx <= 0) {
            throw new IllegalArgumentException("Missing repository or @sha256: digest in " + pinnedRef);
        }
        String repoAndOptionalTag = pinnedRef.substring(0, atIdx);
        int lastColon = repoAndOptionalTag.lastIndexOf(':');
        int lastSlash = repoAndOptionalTag.lastIndexOf('/');
        if (lastColon > lastSlash) {
            return repoAndOptionalTag.substring(0, lastColon);
        }
        return repoAndOptionalTag;
    }

    private static String extractDigestSuffix(String pinnedRef) {
        int idx = pinnedRef.indexOf("@sha256:");
        if (idx < 0) {
            throw new IllegalArgumentException("Missing @sha256: digest in " + pinnedRef);
        }
        return pinnedRef.substring(idx + 1);
    }

    private static boolean hasSecurityOption(List<String> secOpts, String keyword) {
        String needle = keyword.toLowerCase(Locale.ROOT);
        return secOpts.stream()
                .filter(Objects::nonNull)
                .map(s -> s.toLowerCase(Locale.ROOT))
                .anyMatch(s -> s.contains(needle));
    }

    static String normalizeArch(String arch) {
        if (arch == null) {
            return "";
        }
        return switch (arch.trim().toLowerCase(Locale.ROOT)) {
            case "x86_64", "amd64" -> "amd64";
            case "aarch64", "arm64" -> "arm64";
            default -> arch.trim().toLowerCase(Locale.ROOT);
        };
    }
}
