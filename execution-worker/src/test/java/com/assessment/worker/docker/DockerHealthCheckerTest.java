package com.assessment.worker.docker;

import com.assessment.worker.config.AppArmorMode;
import com.assessment.worker.config.DockerConnectionConfig;
import com.assessment.worker.docker.DockerLifecycleException.Reason;
import com.github.dockerjava.api.command.InspectImageResponse;
import com.github.dockerjava.api.exception.NotFoundException;
import com.github.dockerjava.api.model.Info;
import com.github.dockerjava.api.model.Version;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.net.URI;
import java.time.Duration;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class DockerHealthCheckerTest {

    @Mock
    private DockerGateway dockerGateway;

    private DockerConnectionConfig sampleConfig() {
        return new DockerConnectionConfig(
                URI.create("npipe:////./pipe/dockerDesktopLinuxEngine"),
                DockerConnectionConfig.ApiNegotiationMode.UNVERSIONED,
                DockerConnectionConfig.DEFAULT_PINNED_IMAGE,
                "linux",
                "amd64",
                Duration.ofSeconds(2),
                Duration.ofSeconds(5),
                Duration.ofSeconds(2),
                8,
                "worker-1"
        );
    }

    @Test
    void failsCleanlyWhenDockerDaemonIsUnreachable() {
        doThrow(new RuntimeException("connection refused")).when(dockerGateway).ping();
        DockerHealthChecker checker = new DockerHealthChecker(dockerGateway, sampleConfig(), AppArmorMode.ENFORCED);

        DockerLifecycleException ex = assertThrows(DockerLifecycleException.class, checker::verifyStartupHealth);
        assertEquals(Reason.DOCKER_UNAVAILABLE, ex.getReason());
    }

    @Test
    void rejectsWindowsContainerEngineMode() {
        Version version = mock(Version.class);
        when(version.getApiVersion()).thenReturn("1.57");
        Info info = new Info().withOsType("windows").withArchitecture("x86_64");

        when(dockerGateway.version()).thenReturn(version);
        when(dockerGateway.info()).thenReturn(info);

        DockerHealthChecker checker = new DockerHealthChecker(dockerGateway, sampleConfig(), AppArmorMode.WSL2_DEV_DISABLED);
        DockerLifecycleException ex = assertThrows(DockerLifecycleException.class, checker::verifyStartupHealth);
        assertEquals(Reason.ENGINE_UNSUPPORTED, ex.getReason());
    }

    @Test
    void failsClosedWhenAppArmorEnforcedButUnsupported() {
        Version version = mock(Version.class);
        when(version.getApiVersion()).thenReturn("1.57");
        Info info = new Info()
                .withOsType("linux")
                .withArchitecture("x86_64")
                .withSecurityOptions(List.of("name=seccomp,profile=builtin"));

        when(dockerGateway.version()).thenReturn(version);
        when(dockerGateway.info()).thenReturn(info);

        DockerHealthChecker checker = new DockerHealthChecker(dockerGateway, sampleConfig(), AppArmorMode.ENFORCED);
        DockerLifecycleException ex = assertThrows(DockerLifecycleException.class, checker::verifyStartupHealth);
        assertEquals(Reason.SECURITY_CONTROL_UNAVAILABLE, ex.getReason());
    }

    @Test
    void failsWhenPinnedImageMissingWithoutAttemptingPull() {
        Version version = mock(Version.class);
        when(version.getApiVersion()).thenReturn("1.57");
        Info info = new Info()
                .withOsType("linux")
                .withArchitecture("x86_64")
                .withSecurityOptions(List.of("name=seccomp,profile=builtin"));

        when(dockerGateway.version()).thenReturn(version);
        when(dockerGateway.info()).thenReturn(info);
        when(dockerGateway.inspectImage(DockerConnectionConfig.DEFAULT_PINNED_IMAGE))
                .thenThrow(new NotFoundException("missing"));

        DockerHealthChecker checker = new DockerHealthChecker(dockerGateway, sampleConfig(), AppArmorMode.WSL2_DEV_DISABLED);
        DockerLifecycleException ex = assertThrows(DockerLifecycleException.class, checker::verifyStartupHealth);
        assertEquals(Reason.IMAGE_NOT_FOUND, ex.getReason());
    }

    @Test
    void passesWhenEngineApiArchSecurityAndImageDigestMatch() {
        Version version = mock(Version.class);
        when(version.getVersion()).thenReturn("29.10.1");
        when(version.getApiVersion()).thenReturn("1.57");
        Info info = new Info()
                .withOsType("linux")
                .withArchitecture("x86_64")
                .withCGroupVersion("2")
                .withSecurityOptions(List.of("name=seccomp,profile=builtin", "name=apparmor"));
        InspectImageResponse img = new InspectImageResponse()
                .withId("sha256:localimageid")
                .withOs("linux")
                .withArch("amd64")
                .withRepoDigests(List.of("eclipse-temurin@sha256:73e4d7a361df7eef4997dda5ee4cde2d1d1fbbb78d2b83d38a8902886666b585"));

        when(dockerGateway.version()).thenReturn(version);
        when(dockerGateway.info()).thenReturn(info);
        when(dockerGateway.inspectImage(DockerConnectionConfig.DEFAULT_PINNED_IMAGE)).thenReturn(img);

        DockerHealthChecker checker = new DockerHealthChecker(dockerGateway, sampleConfig(), AppArmorMode.ENFORCED);
        DockerHealthReport report = checker.verifyStartupHealth();

        assertEquals("29.10.1", report.engineVersion());
        assertEquals("1.57", report.apiVersion());
        assertTrue(report.appArmorSupported());
        assertTrue(report.seccompSupported());
        assertFalse(report.verifiedImageId().isBlank());
    }

    @Test
    void rejectsConfigIdAloneOrDifferentRepositoryDigestMatch() {
        Version version = mock(Version.class);
        when(version.getApiVersion()).thenReturn("1.57");
        Info info = new Info()
                .withOsType("linux")
                .withArchitecture("x86_64")
                .withSecurityOptions(List.of("name=seccomp,profile=builtin"));

        // Matches image config Id only, empty RepoDigests -> must fail
        InspectImageResponse idOnly = new InspectImageResponse()
                .withId("sha256:73e4d7a361df7eef4997dda5ee4cde2d1d1fbbb78d2b83d38a8902886666b585")
                .withOs("linux")
                .withArch("amd64")
                .withRepoDigests(List.of());

        when(dockerGateway.version()).thenReturn(version);
        when(dockerGateway.info()).thenReturn(info);
        when(dockerGateway.inspectImage(DockerConnectionConfig.DEFAULT_PINNED_IMAGE)).thenReturn(idOnly);

        DockerHealthChecker checker = new DockerHealthChecker(dockerGateway, sampleConfig(), AppArmorMode.WSL2_DEV_DISABLED);
        DockerLifecycleException ex1 = assertThrows(DockerLifecycleException.class, checker::verifyStartupHealth);
        assertEquals(Reason.IMAGE_DIGEST_MISMATCH, ex1.getReason());

        // Different repository with matching digest -> must fail
        InspectImageResponse wrongRepo = new InspectImageResponse()
                .withId("sha256:other")
                .withOs("linux")
                .withArch("amd64")
                .withRepoDigests(List.of("untrusted/evil@sha256:73e4d7a361df7eef4997dda5ee4cde2d1d1fbbb78d2b83d38a8902886666b585"));
        when(dockerGateway.inspectImage(DockerConnectionConfig.DEFAULT_PINNED_IMAGE)).thenReturn(wrongRepo);

        DockerLifecycleException ex2 = assertThrows(DockerLifecycleException.class, checker::verifyStartupHealth);
        assertEquals(Reason.IMAGE_DIGEST_MISMATCH, ex2.getReason());
    }
}
