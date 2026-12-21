package com.assessment.worker.docker;

import com.assessment.worker.config.DockerConnectionConfig;
import com.github.dockerjava.api.DockerClient;
import com.github.dockerjava.api.model.AuthConfig;
import com.github.dockerjava.api.model.AuthConfigurations;
import com.github.dockerjava.core.DockerClientConfig;
import com.github.dockerjava.core.DockerClientImpl;
import com.github.dockerjava.core.RemoteApiVersion;
import com.github.dockerjava.core.SSLConfig;
import com.github.dockerjava.transport.DockerHttpClient;

import java.net.URI;
import java.time.Duration;
import java.util.Objects;

/**
 * Creates bounded {@link DockerClient} instances using {@link DeadlineAwareDockerHttpClient}
 * over Apache HttpClient 5 for validated local Unix sockets or Windows named pipes.
 * Never inherits ambient process env, JVM properties, {@code ~/.docker-java.properties}, or TLS settings.
 */
public final class DockerClientFactory {

    private static final int CLEANUP_MAX_CONNECTIONS = 8;
    private static final Duration MAX_CLEANUP_CONNECT_TIMEOUT = Duration.ofSeconds(1);

    /**
     * Segregated worker-wide transport bundle: execution operations use {@code executionClient}
     * gated by {@code execBulkhead}, while teardown operations use an isolated {@code cleanupClient}
     * connection pool so hung execution calls cannot starve container cleanup.
     */
    public record WorkerTransportBundle(
            DockerClient executionClient,
            DockerClient cleanupClient,
            DeadlineAwareDockerHttpClient executionHttpClient,
            DeadlineAwareDockerHttpClient cleanupHttpClient,
            WorkerExecBulkhead execBulkhead
    ) implements AutoCloseable {
        @Override
        public void close() {
            RuntimeException first = null;
            for (AutoCloseable c : new AutoCloseable[]{executionClient, cleanupClient}) {
                try {
                    c.close();
                } catch (Exception ex) {
                    if (ex instanceof RuntimeException re) {
                        if (first == null) first = re;
                    } else if (first == null) {
                        first = new RuntimeException(ex);
                    }
                }
            }
            if (first != null) {
                throw first;
            }
        }
    }

    private DockerClientFactory() {
    }

    /**
     * Creates a segregated execution + cleanup transport bundle backed by separate HTTP connection pools
     * and a worker-wide {@link WorkerExecBulkhead}.
     */
    public static WorkerTransportBundle createTransportBundle(DockerConnectionConfig config) {
        Objects.requireNonNull(config, "config must not be null");
        DockerConnectionConfig.validateDockerHost(config.dockerHost());

        DockerClientConfig clientConfig = buildClientConfig(config);
        DeadlineAwareDockerHttpClient execHttp = buildHttpClient(config, clientConfig, config.responseTimeout());
        Duration cleanupConnect = config.connectionTimeout().compareTo(MAX_CLEANUP_CONNECT_TIMEOUT) <= 0
                ? config.connectionTimeout()
                : MAX_CLEANUP_CONNECT_TIMEOUT;
        DeadlineAwareDockerHttpClient cleanupHttp = new DeadlineAwareDockerHttpClient(
                clientConfig.getDockerHost(),
                null,
                CLEANUP_MAX_CONNECTIONS,
                cleanupConnect,
                config.cleanupTimeout()
        );
        WorkerExecBulkhead bulkhead = new WorkerExecBulkhead(
                WorkerExecBulkhead.computePermitsFromMaxConnections(config.maxConnections())
        );

        return new WorkerTransportBundle(
                DockerClientImpl.getInstance(clientConfig, execHttp),
                DockerClientImpl.getInstance(clientConfig, cleanupHttp),
                execHttp,
                cleanupHttp,
                bulkhead
        );
    }

    static DockerClientConfig buildClientConfig(DockerConnectionConfig config) {
        RemoteApiVersion apiVersion = config.apiNegotiationMode() == DockerConnectionConfig.ApiNegotiationMode.EXPLICIT_1_44
                ? RemoteApiVersion.VERSION_1_44
                : RemoteApiVersion.UNKNOWN_VERSION;
        return new IsolatedDockerClientConfig(config.dockerHost(), apiVersion);
    }

    static DeadlineAwareDockerHttpClient buildHttpClient(
            DockerConnectionConfig config,
            DockerClientConfig clientConfig,
            java.time.Duration responseTimeout
    ) {
        return new DeadlineAwareDockerHttpClient(
                clientConfig.getDockerHost(),
                null,
                config.maxConnections(),
                config.connectionTimeout(),
                responseTimeout
        );
    }

    private record IsolatedDockerClientConfig(
            URI dockerHost,
            RemoteApiVersion apiVersion
    ) implements DockerClientConfig {

        @Override
        public URI getDockerHost() {
            return dockerHost;
        }

        @Override
        public RemoteApiVersion getApiVersion() {
            return apiVersion;
        }

        @Override
        public String getRegistryUsername() {
            return null;
        }

        @Override
        public String getRegistryPassword() {
            return null;
        }

        @Override
        public String getRegistryEmail() {
            return null;
        }

        @Override
        public String getRegistryUrl() {
            return null;
        }

        @Override
        public AuthConfig effectiveAuthConfig(String imageName) {
            return null;
        }

        @Override
        public AuthConfigurations getAuthConfigurations() {
            return null;
        }

        @Override
        public SSLConfig getSSLConfig() {
            return null;
        }
    }
}
