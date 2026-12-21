package com.assessment.worker.docker;

import com.github.dockerjava.api.DockerClient;
import com.github.dockerjava.api.async.ResultCallback;
import com.github.dockerjava.api.command.CreateContainerCmd;
import com.github.dockerjava.api.command.CreateContainerResponse;
import com.github.dockerjava.api.command.ExecCreateCmd;
import com.github.dockerjava.api.command.ExecCreateCmdResponse;
import com.github.dockerjava.api.command.ExecStartCmd;
import com.github.dockerjava.api.command.InspectExecCmd;
import com.github.dockerjava.api.command.KillContainerCmd;
import com.github.dockerjava.api.command.ListContainersCmd;
import com.github.dockerjava.api.command.PingCmd;
import com.github.dockerjava.api.command.RemoveContainerCmd;
import com.github.dockerjava.api.command.StopContainerCmd;
import com.github.dockerjava.api.model.Frame;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class DockerJavaGatewayTest {

    @Mock
    private DockerClient executionClient;

    @Mock
    private DockerClient cleanupClient;

    @Mock
    private ListContainersCmd listContainersCmd;

    @Test
    void listSandboxContainersAlwaysAppliesExactSandboxLabelFilterAndRoutesToCleanupClient() {
        when(cleanupClient.listContainersCmd()).thenReturn(listContainersCmd);
        when(listContainersCmd.withShowAll(true)).thenReturn(listContainersCmd);
        when(listContainersCmd.withLabelFilter(Map.of(DockerGateway.SANDBOX_LABEL_KEY, DockerGateway.SANDBOX_LABEL_VALUE)))
                .thenReturn(listContainersCmd);
        when(listContainersCmd.exec()).thenReturn(List.of());

        WorkerExecBulkhead bulkhead = new WorkerExecBulkhead(4);
        DockerJavaGateway gateway = new DockerJavaGateway(executionClient, cleanupClient, bulkhead);
        gateway.listSandboxContainers();

        verify(listContainersCmd).withShowAll(true);
        verify(listContainersCmd).withLabelFilter(Map.of("assessment.sandbox", "true"));
        verify(listContainersCmd).exec();
        verifyNoInteractions(executionClient);
        assertSame(bulkhead, gateway.execBulkhead());
    }

    @Test
    void rejectsNonSegregatedSameClientInstance() {
        assertThrows(
                IllegalArgumentException.class,
                () -> new DockerJavaGateway(executionClient, executionClient, new WorkerExecBulkhead(2))
        );
    }

    @Test
    void segregatesExecutionAndHealthOperationsFromCleanupOperations() {
        PingCmd pingCmd = mock(PingCmd.class);
        when(executionClient.pingCmd()).thenReturn(pingCmd);

        CreateContainerCmd createContainerCmd = mock(CreateContainerCmd.class);
        CreateContainerResponse createContainerResponse = mock(CreateContainerResponse.class);
        when(createContainerResponse.getId()).thenReturn("cid-1");
        when(executionClient.createContainerCmd("img")).thenReturn(createContainerCmd);
        when(createContainerCmd.exec()).thenReturn(createContainerResponse);

        ExecCreateCmd execCreateCmd = mock(ExecCreateCmd.class);
        ExecCreateCmdResponse execCreateResponse = mock(ExecCreateCmdResponse.class);
        when(execCreateResponse.getId()).thenReturn("exec-1");
        when(executionClient.execCreateCmd("cid-1")).thenReturn(execCreateCmd);
        when(execCreateCmd.withUser(anyString())).thenReturn(execCreateCmd);
        when(execCreateCmd.withPrivileged(anyBoolean())).thenReturn(execCreateCmd);
        when(execCreateCmd.withTty(anyBoolean())).thenReturn(execCreateCmd);
        when(execCreateCmd.withAttachStdin(anyBoolean())).thenReturn(execCreateCmd);
        when(execCreateCmd.withAttachStdout(anyBoolean())).thenReturn(execCreateCmd);
        when(execCreateCmd.withAttachStderr(anyBoolean())).thenReturn(execCreateCmd);
        when(execCreateCmd.withCmd(anyString())).thenReturn(execCreateCmd);
        when(execCreateCmd.exec()).thenReturn(execCreateResponse);

        ExecStartCmd execStartCmd = mock(ExecStartCmd.class);
        @SuppressWarnings("unchecked")
        ResultCallback<Frame> callback = mock(ResultCallback.class);
        when(executionClient.execStartCmd("exec-1")).thenReturn(execStartCmd);
        when(execStartCmd.withDetach(false)).thenReturn(execStartCmd);
        when(execStartCmd.withTty(false)).thenReturn(execStartCmd);
        when(execStartCmd.exec(callback)).thenReturn(callback);

        InspectExecCmd inspectExecCmd = mock(InspectExecCmd.class);
        when(executionClient.inspectExecCmd("exec-1")).thenReturn(inspectExecCmd);

        StopContainerCmd stopCmd = mock(StopContainerCmd.class);
        when(cleanupClient.stopContainerCmd("cid-1")).thenReturn(stopCmd);
        when(stopCmd.withTimeout(1)).thenReturn(stopCmd);

        KillContainerCmd killCmd = mock(KillContainerCmd.class);
        when(cleanupClient.killContainerCmd("cid-1")).thenReturn(killCmd);

        RemoveContainerCmd removeCmd = mock(RemoveContainerCmd.class);
        when(cleanupClient.removeContainerCmd("cid-1")).thenReturn(removeCmd);
        when(removeCmd.withForce(true)).thenReturn(removeCmd);
        when(removeCmd.withRemoveVolumes(true)).thenReturn(removeCmd);

        DockerJavaGateway gateway = new DockerJavaGateway(executionClient, cleanupClient, new WorkerExecBulkhead(4));
        gateway.ping();
        gateway.createContainer("img", c -> {});
        gateway.createExec("cid-1", "65534:65534", List.of("/bin/true"), false);
        gateway.startExec("exec-1", null, callback);
        gateway.inspectExec("exec-1");

        verifyNoInteractions(cleanupClient);

        gateway.stopContainer("cid-1", 1);
        gateway.killContainer("cid-1");
        gateway.removeContainer("cid-1", true, true);

        verify(cleanupClient).stopContainerCmd("cid-1");
        verify(cleanupClient).killContainerCmd("cid-1");
        verify(cleanupClient).removeContainerCmd("cid-1");
    }
}
