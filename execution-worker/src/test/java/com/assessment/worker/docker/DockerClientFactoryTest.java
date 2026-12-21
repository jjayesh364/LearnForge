package com.assessment.worker.docker;

import com.assessment.worker.config.DockerConnectionConfig;
import com.assessment.worker.docker.DockerClientFactory.WorkerTransportBundle;
import com.github.dockerjava.core.DockerClientConfig;
import com.github.dockerjava.core.RemoteApiVersion;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DockerClientFactoryTest {

    @Test
    void buildsUnversionedAndExplicit144ConfigsWithoutConnecting() throws Exception {
        DockerConnectionConfig unversionedCfg = new DockerConnectionConfig(
                URI.create("npipe:////./pipe/dockerDesktopLinuxEngine"),
                DockerConnectionConfig.ApiNegotiationMode.UNVERSIONED,
                DockerConnectionConfig.DEFAULT_PINNED_IMAGE,
                "linux",
                "amd64",
                Duration.ofSeconds(2),
                Duration.ofSeconds(5),
                Duration.ofSeconds(2),
                8,
                "worker-a"
        );
        DockerClientConfig unversioned = DockerClientFactory.buildClientConfig(unversionedCfg);
        assertEquals(RemoteApiVersion.UNKNOWN_VERSION, unversioned.getApiVersion());
        assertEquals(URI.create("npipe:////./pipe/dockerDesktopLinuxEngine"), unversioned.getDockerHost());
        assertNull(unversioned.getSSLConfig());

        DockerConnectionConfig explicitCfg = new DockerConnectionConfig(
                URI.create("unix:///var/run/docker.sock"),
                DockerConnectionConfig.ApiNegotiationMode.EXPLICIT_1_44,
                DockerConnectionConfig.DEFAULT_PINNED_IMAGE,
                "linux",
                "amd64",
                Duration.ofSeconds(2),
                Duration.ofSeconds(5),
                Duration.ofSeconds(2),
                8,
                "worker-a"
        );
        DockerClientConfig explicit = DockerClientFactory.buildClientConfig(explicitCfg);
        assertEquals(RemoteApiVersion.VERSION_1_44, explicit.getApiVersion());
        assertNull(explicit.getSSLConfig());

        try (WorkerTransportBundle bundle = DockerClientFactory.createTransportBundle(explicitCfg)) {
            assertNotNull(bundle.executionClient());
            assertNotNull(bundle.cleanupClient());
        }
    }

    @Test
    void ignoresAmbientSystemPropertiesAndDotDockerJavaProperties(@TempDir Path tempHome) throws Exception {
        Files.writeString(
                tempHome.resolve(".docker-java.properties"),
                """
                DOCKER_HOST=tcp://malicious.internal:2375
                DOCKER_TLS_VERIFY=1
                DOCKER_CERT_PATH=/nonexistent/certs
                api.version=1.24
                """,
                StandardCharsets.UTF_8
        );

        String oldHome = System.getProperty("user.home");
        String oldApi = System.getProperty("api.version");
        String oldTls = System.getProperty("DOCKER_TLS_VERIFY");
        String oldCert = System.getProperty("DOCKER_CERT_PATH");
        try {
            System.setProperty("user.home", tempHome.toString());
            System.setProperty("api.version", "1.30");
            System.setProperty("DOCKER_TLS_VERIFY", "1");
            System.setProperty("DOCKER_CERT_PATH", "/tmp/fake-certs");

            DockerConnectionConfig cfg = new DockerConnectionConfig(
                    URI.create("npipe:////./pipe/dockerDesktopLinuxEngine"),
                    DockerConnectionConfig.ApiNegotiationMode.EXPLICIT_1_44,
                    DockerConnectionConfig.DEFAULT_PINNED_IMAGE,
                    "linux",
                    "amd64",
                    Duration.ofSeconds(2),
                    Duration.ofSeconds(5),
                    Duration.ofSeconds(2),
                    8,
                    "worker-isolated"
            );

            DockerClientConfig clientConfig = DockerClientFactory.buildClientConfig(cfg);
            assertEquals(URI.create("npipe:////./pipe/dockerDesktopLinuxEngine"), clientConfig.getDockerHost());
            assertEquals(RemoteApiVersion.VERSION_1_44, clientConfig.getApiVersion());
            assertNull(clientConfig.getSSLConfig());
            assertNull(clientConfig.getRegistryUsername());
            assertNull(clientConfig.getRegistryPassword());
            assertNull(clientConfig.getAuthConfigurations());
        } finally {
            restoreProp("user.home", oldHome);
            restoreProp("api.version", oldApi);
            restoreProp("DOCKER_TLS_VERIFY", oldTls);
            restoreProp("DOCKER_CERT_PATH", oldCert);
        }
    }

    @Test
    void createsSegregatedExecutionAndCleanupTransportBundleWithoutConnecting() {
        DockerConnectionConfig cfg = new DockerConnectionConfig(
                URI.create("unix:///var/run/docker.sock"),
                DockerConnectionConfig.ApiNegotiationMode.EXPLICIT_1_44,
                DockerConnectionConfig.DEFAULT_PINNED_IMAGE,
                "linux",
                "amd64",
                Duration.ofSeconds(2),
                Duration.ofSeconds(5),
                Duration.ofSeconds(2),
                16,
                "worker-bundle"
        );

        try (WorkerTransportBundle bundle = DockerClientFactory.createTransportBundle(cfg)) {
            assertNotNull(bundle.executionClient());
            assertNotNull(bundle.cleanupClient());
            assertNotSame(bundle.executionClient(), bundle.cleanupClient());
            assertNotSame(bundle.executionHttpClient(), bundle.cleanupHttpClient());
            assertEquals(12, bundle.execBulkhead().healthSnapshot().maxPermits());
            assertTrue(bundle.execBulkhead().isAcceptingNewJobs());
        }
    }

    private static void restoreProp(String key, String value) {
        if (value == null) {
            System.clearProperty(key);
        } else {
            System.setProperty(key, value);
        }
    }
}
