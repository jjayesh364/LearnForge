package com.assessment.worker.config;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.HexFormat;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DockerConnectionConfigTest {

    @Test
    void rejectsRemoteTcpAndHttpDockerEndpoints() {
        assertThrows(IllegalArgumentException.class,
                () -> DockerConnectionConfig.validateDockerHost(URI.create("tcp://127.0.0.1:2375")));
        assertThrows(IllegalArgumentException.class,
                () -> DockerConnectionConfig.validateDockerHost(URI.create("http://localhost:2375")));
        assertThrows(IllegalArgumentException.class,
                () -> DockerConnectionConfig.validateDockerHost(URI.create("https://docker.internal:2376")));
    }

    @Test
    void rejectsUnexpectedHostPortQueryOrAuthorityInUnixAndNpipeUris() {
        assertThrows(IllegalArgumentException.class,
                () -> DockerConnectionConfig.validateDockerHost(URI.create("unix://evilhost/var/run/docker.sock")));
        assertThrows(IllegalArgumentException.class,
                () -> DockerConnectionConfig.validateDockerHost(URI.create("unix://localhost:2375/var/run/docker.sock")));
        assertThrows(IllegalArgumentException.class,
                () -> DockerConnectionConfig.validateDockerHost(URI.create("npipe://attacker:1234/pipe/docker_engine")));
        assertThrows(IllegalArgumentException.class,
                () -> DockerConnectionConfig.validateDockerHost(URI.create("npipe://./pipe/docker_engine")));
        assertThrows(IllegalArgumentException.class,
                () -> DockerConnectionConfig.validateDockerHost(URI.create("unix:///var/run/docker.sock?tls=1")));
    }

    @Test
    void rejectsMutableImageTagsWithoutSha256Digest() {
        assertThrows(IllegalArgumentException.class,
                () -> DockerConnectionConfig.validatePinnedImage("eclipse-temurin:21-jdk-noble"));
        assertThrows(IllegalArgumentException.class,
                () -> DockerConnectionConfig.validatePinnedImage("eclipse-temurin:latest"));
    }

    @Test
    void rejectsUnboundedTimeouts() {
        assertThrows(IllegalArgumentException.class, () -> new DockerConnectionConfig(
                URI.create("unix:///var/run/docker.sock"),
                DockerConnectionConfig.ApiNegotiationMode.UNVERSIONED,
                DockerConnectionConfig.DEFAULT_PINNED_IMAGE,
                "linux",
                "amd64",
                Duration.ofSeconds(30),
                Duration.ofSeconds(5),
                Duration.ofSeconds(2),
                16,
                "worker-1"
        ));
    }

    @Test
    void resolvesActiveWindowsDesktopLinuxContextFromDockerConfig(@TempDir Path tempHome) throws Exception {
        Path dockerDir = tempHome.resolve(".docker");
        Files.createDirectories(dockerDir);
        Files.writeString(dockerDir.resolve("config.json"),
                "{\"currentContext\":\"desktop-linux\"}", StandardCharsets.UTF_8);

        String hash = HexFormat.of().formatHex(
                MessageDigest.getInstance("SHA-256").digest("desktop-linux".getBytes(StandardCharsets.UTF_8)));
        Path metaDir = dockerDir.resolve("contexts").resolve("meta").resolve(hash);
        Files.createDirectories(metaDir);
        Files.writeString(metaDir.resolve("meta.json"),
                "{\"Name\":\"desktop-linux\",\"Endpoints\":{\"docker\":{\"Host\":\"npipe:////./pipe/dockerDesktopLinuxEngine\"}}}",
                StandardCharsets.UTF_8);

        URI resolved = DockerConnectionConfig.resolveDockerHostUri(
                Map.of(), tempHome, "Windows 11", p -> false);
        assertEquals(URI.create("npipe:////./pipe/dockerDesktopLinuxEngine"), resolved);
    }

    @Test
    void detectsWindowsDesktopPipeWithoutAssumingUnixSocket(@TempDir Path tempHome) {
        URI desktopPipe = DockerConnectionConfig.resolveDockerHostUri(
                Map.of(),
                tempHome,
                "Windows 11",
                p -> p.toString().endsWith("dockerDesktopLinuxEngine"));
        assertEquals(URI.create("npipe:////./pipe/dockerDesktopLinuxEngine"), desktopPipe);

        URI enginePipe = DockerConnectionConfig.resolveDockerHostUri(
                Map.of(),
                tempHome,
                "Windows 11",
                p -> p.toString().endsWith("docker_engine"));
        assertEquals(URI.create("npipe:////./pipe/docker_engine"), enginePipe);
    }

    @Test
    void prefersRootlessSocketOnLinuxWhenPresent(@TempDir Path tempHome) {
        Path rootlessPath = Path.of("/run/user/1000/docker.sock");
        URI resolved = DockerConnectionConfig.resolveDockerHostUri(
                Map.of("XDG_RUNTIME_DIR", "/run/user/1000"),
                tempHome,
                "Linux",
                p -> p.equals(rootlessPath));
        assertTrue(resolved.toString().startsWith("unix://"));
        assertTrue(resolved.toString().endsWith("/run/user/1000/docker.sock"));
    }
}
