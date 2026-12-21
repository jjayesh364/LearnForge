package com.assessment.worker.docker;

import com.github.dockerjava.api.async.ResultCallback;
import com.github.dockerjava.api.command.CreateContainerCmd;
import com.github.dockerjava.api.command.InspectContainerResponse;
import com.github.dockerjava.api.command.InspectExecResponse;
import com.github.dockerjava.api.command.InspectImageResponse;
import com.github.dockerjava.api.model.Container;
import com.github.dockerjava.api.model.Frame;
import com.github.dockerjava.api.model.Info;
import com.github.dockerjava.api.model.Version;

import java.io.InputStream;
import java.time.Duration;
import java.util.List;
import java.util.function.Consumer;

/**
 * Narrow, intentionally constrained interface over Docker Engine operations.
 * Deliberately excludes image pull/build commands and indiscriminate global Docker prune APIs.
 */
public interface DockerGateway extends AutoCloseable {

    String SANDBOX_LABEL_KEY = "assessment.sandbox";
    String SANDBOX_LABEL_VALUE = "true";
    String WORKER_INSTANCE_LABEL_KEY = "assessment.worker_instance_id";
    String JOB_ID_LABEL_KEY = "assessment.job_id";
    String FENCING_TOKEN_LABEL_KEY = "assessment.fencing_token";

    void ping();

    Version version();

    Info info();

    InspectImageResponse inspectImage(String imageRef);

    String createContainer(String imageRef, Consumer<CreateContainerCmd> customizer);

    void startContainer(String containerId);

    InspectContainerResponse inspectContainer(String containerId);

    String createExec(String containerId, String user, List<String> cmd, boolean attachStdin);

    default String createExec(String containerId, String user, String workingDir, List<String> cmd, boolean attachStdin) {
        return createExec(containerId, user, cmd, attachStdin);
    }

    <C extends ResultCallback<Frame>> C startExec(String execId, InputStream stdin, C callback);

    InspectExecResponse inspectExec(String execId);

    void stopContainer(String containerId, int timeoutSeconds);

    void killContainer(String containerId);

    void removeContainer(String containerId, boolean force, boolean removeVolumes);

    /**
     * Lists containers filtered strictly by {@code assessment.sandbox=true}.
     */
    List<Container> listSandboxContainers();

    default WorkerExecBulkhead execBulkhead() {
        return null;
    }

    default Duration executionConnectTimeout() {
        return Duration.ofSeconds(2);
    }

    default Duration executionResponseTimeout() {
        return Duration.ofSeconds(5);
    }

    default Duration cleanupConnectTimeout() {
        return Duration.ofSeconds(1);
    }

    default Duration cleanupResponseTimeout() {
        return Duration.ofSeconds(2);
    }

    default DeadlineAwareDockerHttpClient.CallScope enterExecutionCallScope(
            DeadlineAwareDockerHttpClient.CallSpec spec
    ) {
        return DeadlineAwareDockerHttpClient.enterCallScope(spec);
    }

    default DeadlineAwareDockerHttpClient.CallScope enterCleanupCallScope(
            DeadlineAwareDockerHttpClient.CallSpec spec
    ) {
        return DeadlineAwareDockerHttpClient.enterCallScope(spec);
    }

    @Override
    void close();
}
