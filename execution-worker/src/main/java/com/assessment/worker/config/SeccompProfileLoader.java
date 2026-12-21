package com.assessment.worker.config;

import com.assessment.worker.docker.DockerLifecycleException;
import com.assessment.worker.docker.DockerLifecycleException.Reason;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

/**
 * Loads and SHA-256 verifies the versioned custom Java 21 seccomp profile.
 * Fails closed on missing files, digest mismatches, or weakened profiles;
 * never falls back to {@code unconfined} or Docker defaults silently.
 *
 * <p><strong>Validation Status:</strong> Current profile SHA-256 is locked, but syscall compatibility
 * with live {@code javac} and {@code java} execution is NOT yet empirically validated until the
 * next M2 Java compilation/execution stage; rules must never be weakened merely to pass tests.</p>
 */
public final class SeccompProfileLoader {

    public static final String BUNDLED_RESOURCE_PATH = "/seccomp/seccomp-java-sandbox.json";
    public static final String BUNDLED_EXPECTED_SHA256 =
            "7561b2a9deab8430d368f6bf8dfba3914c64b31872cd30a28b924c368b604749";
    public static final String ENV_PROFILE_PATH = "WORKER_SECCOMP_PROFILE_PATH";
    public static final String ENV_PROFILE_SHA256 = "WORKER_SECCOMP_PROFILE_SHA256";

    private static final ObjectMapper JSON = new ObjectMapper();

    private SeccompProfileLoader() {
    }

    public record VerifiedSeccompProfile(
            String minifiedJson,
            String sha256Hex,
            String sourceDescription
    ) {
    }

    public static VerifiedSeccompProfile loadFromEnvironment() {
        return loadFromEnvironment(System.getenv());
    }

    public static VerifiedSeccompProfile loadFromEnvironment(Map<String, String> env) {
        Objects.requireNonNull(env, "env must not be null");
        String customPath = env.get(ENV_PROFILE_PATH);
        String customSha = env.get(ENV_PROFILE_SHA256);

        if (customPath != null && !customPath.isBlank()) {
            if (customSha == null || customSha.isBlank()) {
                throw new DockerLifecycleException(
                        Reason.SECURITY_CONTROL_UNAVAILABLE,
                        ENV_PROFILE_SHA256 + " must be configured when " + ENV_PROFILE_PATH + " is set"
                );
            }
            return loadFromFile(Path.of(customPath.trim()), customSha.trim());
        }

        String expectedSha = (customSha != null && !customSha.isBlank())
                ? customSha.trim()
                : BUNDLED_EXPECTED_SHA256;
        return loadBundled(expectedSha);
    }

    public static VerifiedSeccompProfile loadBundled(String expectedSha256Hex) {
        try (InputStream in = SeccompProfileLoader.class.getResourceAsStream(BUNDLED_RESOURCE_PATH)) {
            if (in == null) {
                throw new DockerLifecycleException(
                        Reason.SECURITY_CONTROL_UNAVAILABLE,
                        "Bundled seccomp profile missing from classpath: " + BUNDLED_RESOURCE_PATH
                );
            }
            return verifyAndParse(in.readAllBytes(), expectedSha256Hex, "classpath:" + BUNDLED_RESOURCE_PATH);
        } catch (IOException ex) {
            throw new DockerLifecycleException(
                    Reason.SECURITY_CONTROL_UNAVAILABLE,
                    "Failed to read bundled seccomp profile",
                    ex
            );
        }
    }

    public static VerifiedSeccompProfile loadFromFile(Path path, String expectedSha256Hex) {
        Objects.requireNonNull(path, "path must not be null");
        if (!Files.isRegularFile(path)) {
            throw new DockerLifecycleException(
                    Reason.SECURITY_CONTROL_UNAVAILABLE,
                    "Seccomp profile file does not exist: " + path
            );
        }
        try {
            return verifyAndParse(Files.readAllBytes(path), expectedSha256Hex, "file:" + path);
        } catch (IOException ex) {
            throw new DockerLifecycleException(
                    Reason.SECURITY_CONTROL_UNAVAILABLE,
                    "Failed to read seccomp profile file: " + path,
                    ex
            );
        }
    }

    static VerifiedSeccompProfile verifyAndParse(
            byte[] rawBytes,
            String expectedSha256Hex,
            String sourceDescription
    ) {
        if (expectedSha256Hex == null || !expectedSha256Hex.trim().matches("^[a-fA-F0-9]{64}$")) {
            throw new DockerLifecycleException(
                    Reason.SECURITY_CONTROL_UNAVAILABLE,
                    "Expected seccomp SHA-256 checksum must be a 64-hex digest"
            );
        }
        String normalizedExpected = expectedSha256Hex.trim().toLowerCase(Locale.ROOT);
        String actualSha = sha256Hex(rawBytes);
        if (!normalizedExpected.equals(actualSha)) {
            throw new DockerLifecycleException(
                    Reason.SECURITY_CONTROL_UNAVAILABLE,
                    "Seccomp profile SHA-256 verification failed for " + sourceDescription
                            + " (expected=" + normalizedExpected + ", actual=" + actualSha + ")"
            );
        }

        try {
            JsonNode root = JSON.readTree(new String(rawBytes, StandardCharsets.UTF_8));
            String defaultAction = root.path("defaultAction").asText("");
            if (!"SCMP_ACT_ERRNO".equals(defaultAction)) {
                throw new DockerLifecycleException(
                        Reason.SECURITY_CONTROL_UNAVAILABLE,
                        "Seccomp profile must use SCMP_ACT_ERRNO allowlist policy, found: " + defaultAction
                );
            }
            JsonNode syscalls = root.path("syscalls");
            if (!syscalls.isArray() || syscalls.isEmpty()) {
                throw new DockerLifecycleException(
                        Reason.SECURITY_CONTROL_UNAVAILABLE,
                        "Seccomp profile contains no syscall rules"
                );
            }
            String minifiedJson = JSON.writeValueAsString(root);
            return new VerifiedSeccompProfile(minifiedJson, actualSha, sourceDescription);
        } catch (IOException ex) {
            throw new DockerLifecycleException(
                    Reason.SECURITY_CONTROL_UNAVAILABLE,
                    "Invalid seccomp JSON in " + sourceDescription,
                    ex
            );
        }
    }

    public static String sha256Hex(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 unavailable in JVM", ex);
        }
    }
}
