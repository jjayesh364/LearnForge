package com.assessment.worker.docker;

import com.github.dockerjava.api.DockerClient;
import com.github.dockerjava.api.async.ResultCallback;
import com.github.dockerjava.api.command.CreateContainerCmd;
import com.github.dockerjava.api.command.CreateContainerResponse;
import com.github.dockerjava.api.command.ExecCreateCmdResponse;
import com.github.dockerjava.api.command.ExecStartCmd;
import com.github.dockerjava.api.command.InspectContainerResponse;
import com.github.dockerjava.api.command.InspectExecResponse;
import com.github.dockerjava.api.command.InspectImageResponse;
import com.github.dockerjava.api.model.Container;
import com.github.dockerjava.api.model.Frame;
import com.github.dockerjava.api.model.Info;
import com.github.dockerjava.api.model.Version;

import java.io.IOException;
import java.io.InputStream;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Consumer;

/**
 * Production {@link DockerGateway} backed by docker-java 3.7.1 with segregated execution and
 * cleanup Docker clients, independent HTTP connection pools, and a shared {@link WorkerExecBulkhead}.
 * Enforces label-scoped listing ({@code assessment.sandbox=true}) and exposes no prune or pull APIs.
 */
public class DockerJavaGateway implements DockerGateway {

    private static final Duration DEFAULT_EXEC_CONNECT_TIMEOUT = Duration.ofSeconds(2);
    private static final Duration DEFAULT_EXEC_RESPONSE_TIMEOUT = Duration.ofSeconds(5);
    private static final Duration DEFAULT_CLEANUP_CONNECT_TIMEOUT = Duration.ofSeconds(1);
    private static final Duration DEFAULT_CLEANUP_RESPONSE_TIMEOUT = Duration.ofSeconds(2);

    private final DockerClient executionClient;
    private final DockerClient cleanupClient;
    private final WorkerExecBulkhead execBulkhead;
    private final DeadlineAwareDockerHttpClient executionHttpClient;
    private final DeadlineAwareDockerHttpClient cleanupHttpClient;

    public DockerJavaGateway(DockerClientFactory.WorkerTransportBundle transportBundle) {
        this(
                Objects.requireNonNull(transportBundle, "transportBundle must not be null").executionClient(),
                transportBundle.cleanupClient(),
                transportBundle.execBulkhead(),
                transportBundle.executionHttpClient(),
                transportBundle.cleanupHttpClient()
        );
    }

    public DockerJavaGateway(
            DockerClient executionClient,
            DockerClient cleanupClient,
            WorkerExecBulkhead execBulkhead
    ) {
        this(executionClient, cleanupClient, execBulkhead, null, null);
    }

    public DockerJavaGateway(
            DockerClient executionClient,
            DockerClient cleanupClient,
            WorkerExecBulkhead execBulkhead,
            DeadlineAwareDockerHttpClient executionHttpClient,
            DeadlineAwareDockerHttpClient cleanupHttpClient
    ) {
        this.executionClient = Objects.requireNonNull(executionClient, "executionClient must not be null");
        this.cleanupClient = Objects.requireNonNull(cleanupClient, "cleanupClient must not be null");
        if (executionClient == cleanupClient) {
            throw new IllegalArgumentException("executionClient and cleanupClient must be distinct segregated instances");
        }
        this.execBulkhead = Objects.requireNonNull(execBulkhead, "execBulkhead must not be null");
        this.executionHttpClient = executionHttpClient;
        this.cleanupHttpClient = cleanupHttpClient;
    }

    @Override
    public WorkerExecBulkhead execBulkhead() {
        return execBulkhead;
    }

    @Override
    public Duration executionConnectTimeout() {
        return executionHttpClient != null ? executionHttpClient.defaultConnectTimeout() : DEFAULT_EXEC_CONNECT_TIMEOUT;
    }

    @Override
    public Duration executionResponseTimeout() {
        return executionHttpClient != null ? executionHttpClient.defaultResponseTimeout() : DEFAULT_EXEC_RESPONSE_TIMEOUT;
    }

    @Override
    public Duration cleanupConnectTimeout() {
        return cleanupHttpClient != null ? cleanupHttpClient.defaultConnectTimeout() : DEFAULT_CLEANUP_CONNECT_TIMEOUT;
    }

    @Override
    public Duration cleanupResponseTimeout() {
        return cleanupHttpClient != null ? cleanupHttpClient.defaultResponseTimeout() : DEFAULT_CLEANUP_RESPONSE_TIMEOUT;
    }

    @Override
    public void ping() {
        executionClient.pingCmd().exec();
    }

    @Override
    public Version version() {
        return executionClient.versionCmd().exec();
    }

    @Override
    public Info info() {
        return executionClient.infoCmd().exec();
    }

    @Override
    public InspectImageResponse inspectImage(String imageRef) {
        return executionClient.inspectImageCmd(imageRef).exec();
    }

    @Override
    public String createContainer(String imageRef, Consumer<CreateContainerCmd> customizer) {
        Objects.requireNonNull(imageRef, "imageRef must not be null");
        Objects.requireNonNull(customizer, "customizer must not be null");
        CreateContainerCmd cmd = executionClient.createContainerCmd(imageRef);
        customizer.accept(cmd);
        CreateContainerResponse response = cmd.exec();
        return response.getId();
    }

    @Override
    public void startContainer(String containerId) {
        executionClient.startContainerCmd(containerId).exec();
    }

    @Override
    public InspectContainerResponse inspectContainer(String containerId) {
        return executionClient.inspectContainerCmd(containerId).exec();
    }

    @Override
    public String createExec(String containerId, String user, List<String> cmd, boolean attachStdin) {
        return createExec(containerId, user, null, cmd, attachStdin);
    }

    @Override
    public String createExec(String containerId, String user, String workingDir, List<String> cmd, boolean attachStdin) {
        Objects.requireNonNull(containerId, "containerId must not be null");
        Objects.requireNonNull(user, "user must not be null");
        if (cmd == null || cmd.isEmpty()) {
            throw new IllegalArgumentException("cmd must not be empty");
        }
        var createCmd = executionClient.execCreateCmd(containerId)
                .withUser(user)
                .withPrivileged(false)
                .withTty(false)
                .withAttachStdin(attachStdin)
                .withAttachStdout(true)
                .withAttachStderr(true)
                .withCmd(cmd.toArray(String[]::new));
        if (workingDir != null && !workingDir.isBlank()) {
            createCmd.withWorkingDir(workingDir);
        }
        ExecCreateCmdResponse response = createCmd.exec();
        return response.getId();
    }

    @Override
    public <C extends ResultCallback<Frame>> C startExec(String execId, InputStream stdin, C callback) {
        Objects.requireNonNull(execId, "execId must not be null");
        Objects.requireNonNull(callback, "callback must not be null");
        DeadlineAwareDockerHttpClient.CallSpec activeSpec = DeadlineAwareDockerHttpClient.currentCallSpec();
        DeadlineAwareDockerHttpClient.PendingExecStart pendingSpec =
                (executionHttpClient != null && activeSpec != null)
                        ? executionHttpClient.registerExecStartSpec(execId, activeSpec)
                        : null;
        ExecStartCmd cmd = executionClient.execStartCmd(execId)
                .withDetach(false)
                .withTty(false);
        if (stdin != null) {
            cmd.withStdIn(stdin);
        }
        try {
            return cmd.exec(callback);
        } catch (RuntimeException | Error ex) {
            if (pendingSpec != null) {
                pendingSpec.cancel();
            }
            throw ex;
        }
    }

    @Override
    public InspectExecResponse inspectExec(String execId) {
        Objects.requireNonNull(execId, "execId must not be null");
        return executionClient.inspectExecCmd(execId).exec();
    }

    @Override
    public void stopContainer(String containerId, int timeoutSeconds) {
        cleanupClient.stopContainerCmd(containerId)
                .withTimeout(timeoutSeconds)
                .exec();
    }

    @Override
    public void killContainer(String containerId) {
        cleanupClient.killContainerCmd(containerId).exec();
    }

    @Override
    public void removeContainer(String containerId, boolean force, boolean removeVolumes) {
        cleanupClient.removeContainerCmd(containerId)
                .withForce(force)
                .withRemoveVolumes(removeVolumes)
                .exec();
    }

    @Override
    public List<Container> listSandboxContainers() {
        return cleanupClient.listContainersCmd()
                .withShowAll(true)
                .withLabelFilter(Map.of(SANDBOX_LABEL_KEY, SANDBOX_LABEL_VALUE))
                .exec();
    }

    @Override
    public void close() {
        IOException firstFailure = null;
        for (DockerClient client : new DockerClient[]{executionClient, cleanupClient}) {
            try {
                client.close();
            } catch (IOException ex) {
                if (firstFailure == null) {
                    firstFailure = ex;
                } else {
                    firstFailure.addSuppressed(ex);
                }
            }
        }
        if (firstFailure != null) {
            throw new DockerLifecycleException(
                    DockerLifecycleException.Reason.DOCKER_UNAVAILABLE,
                    "Failed to close Docker client cleanly",
                    firstFailure
            );
        }
    }
}
