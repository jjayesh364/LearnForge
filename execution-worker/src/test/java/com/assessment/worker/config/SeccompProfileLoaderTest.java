package com.assessment.worker.config;

import com.assessment.worker.docker.DockerLifecycleException;
import com.assessment.worker.docker.DockerLifecycleException.Reason;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SeccompProfileLoaderTest {

    @Test
    void loadsAndVerifiesBundledSeccompProfileSha256() {
        SeccompProfileLoader.VerifiedSeccompProfile profile = SeccompProfileLoader.loadFromEnvironment(Map.of());
        assertEquals(SeccompProfileLoader.BUNDLED_EXPECTED_SHA256, profile.sha256Hex());
        assertTrue(profile.minifiedJson().contains("\"defaultAction\":\"SCMP_ACT_ERRNO\""));
        assertTrue(profile.minifiedJson().contains("\"clone3\""));
    }

    @Test
    void failsClosedOnChecksumMismatchNeverFallingBackToUnconfined(@TempDir Path tempDir) throws Exception {
        Path file = tempDir.resolve("seccomp.json");
        Files.writeString(file, "{\"defaultAction\":\"SCMP_ACT_ERRNO\",\"syscalls\":[{\"names\":[\"read\"],\"action\":\"SCMP_ACT_ALLOW\"}]}",
                StandardCharsets.UTF_8);

        DockerLifecycleException ex = assertThrows(
                DockerLifecycleException.class,
                () -> SeccompProfileLoader.loadFromFile(file, "0".repeat(64))
        );
        assertEquals(Reason.SECURITY_CONTROL_UNAVAILABLE, ex.getReason());
    }

    @Test
    void failsClosedWhenProfileUsesDefaultAllowPolicy(@TempDir Path tempDir) throws Exception {
        byte[] permissive = "{\"defaultAction\":\"SCMP_ACT_ALLOW\",\"syscalls\":[{\"names\":[\"read\"],\"action\":\"SCMP_ACT_ALLOW\"}]}"
                .getBytes(StandardCharsets.UTF_8);
        Path file = tempDir.resolve("weak.json");
        Files.write(file, permissive);
        String validSha = SeccompProfileLoader.sha256Hex(permissive);

        DockerLifecycleException ex = assertThrows(
                DockerLifecycleException.class,
                () -> SeccompProfileLoader.loadFromFile(file, validSha)
        );
        assertEquals(Reason.SECURITY_CONTROL_UNAVAILABLE, ex.getReason());
    }

    @Test
    void failsClosedWhenCustomPathMissingChecksum() {
        DockerLifecycleException ex = assertThrows(
                DockerLifecycleException.class,
                () -> SeccompProfileLoader.loadFromEnvironment(Map.of(
                        SeccompProfileLoader.ENV_PROFILE_PATH, "/etc/learnforge/seccomp-java-sandbox.json"
                ))
        );
        assertEquals(Reason.SECURITY_CONTROL_UNAVAILABLE, ex.getReason());
    }

    @Test
    void failsClosedWhenFileMissingOrJsonInvalid(@TempDir Path tempDir) throws Exception {
        Path missing = tempDir.resolve("missing.json");
        DockerLifecycleException missingEx = assertThrows(
                DockerLifecycleException.class,
                () -> SeccompProfileLoader.loadFromFile(missing, "a".repeat(64))
        );
        assertEquals(Reason.SECURITY_CONTROL_UNAVAILABLE, missingEx.getReason());

        byte[] invalidJson = "{not-valid-json".getBytes(StandardCharsets.UTF_8);
        Path malformed = tempDir.resolve("bad.json");
        Files.write(malformed, invalidJson);
        String sha = SeccompProfileLoader.sha256Hex(invalidJson);

        DockerLifecycleException badJsonEx = assertThrows(
                DockerLifecycleException.class,
                () -> SeccompProfileLoader.loadFromFile(malformed, sha)
        );
        assertEquals(Reason.SECURITY_CONTROL_UNAVAILABLE, badJsonEx.getReason());
    }
}
