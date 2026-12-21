package com.assessment.worker.execution;

import com.assessment.worker.docker.DockerLifecycleException;
import com.assessment.worker.docker.DockerLifecycleException.Reason;
import com.assessment.worker.execution.ExecResult.TerminationReason;
import org.apache.commons.compress.archivers.tar.TarArchiveEntry;
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class SandboxWorkspaceServiceTest {

    @Mock
    private DockerExecExecutor execExecutor;

    @Test
    void executesExactSetupSequenceAndDeliversMainJavaTarViaExecStdin() throws Exception {
        String source = "public class Main { public static void main(String[] a) {} }";
        when(execExecutor.execute(eq("cid-1"), eq(List.of("/bin/mkdir", "-p", "/workspace/src", "/workspace/out")),
                isNull(), any(), any(JobDeadline.class), any())).thenReturn(ok(""));
        when(execExecutor.execute(eq("cid-1"), eq(List.of("/bin/tar", "-m", "-xf", "-", "-C", "/workspace/src")),
                any(byte[].class), any(), any(JobDeadline.class), any())).thenReturn(ok(""));
        when(execExecutor.execute(eq("cid-1"), eq(List.of("/bin/chmod", "0444", "/workspace/src/Main.java")),
                isNull(), any(), any(JobDeadline.class), any())).thenReturn(ok(""));
        when(execExecutor.execute(eq("cid-1"), eq(List.of("/bin/chmod", "0555", "/workspace/src")),
                isNull(), any(), any(JobDeadline.class), any())).thenReturn(ok(""));
        when(execExecutor.execute(eq("cid-1"), eq(List.of("/bin/chmod", "0755", "/workspace/out")),
                isNull(), any(), any(JobDeadline.class), any())).thenReturn(ok(""));
        when(execExecutor.execute(eq("cid-1"),
                eq(List.of("/usr/bin/stat", "-c", "%n:%u:%g:%a", "/workspace/src", "/workspace/out", "/workspace/src/Main.java")),
                isNull(), any(), any(JobDeadline.class), any()))
                .thenReturn(ok("/workspace/src:65534:65534:555\n/workspace/out:65534:65534:755\n/workspace/src/Main.java:65534:65534:444\n"));

        SandboxWorkspaceService svc = new SandboxWorkspaceService(execExecutor);
        svc.prepareWorkspace("cid-1", source, () -> {});

        ArgumentCaptor<byte[]> tarCaptor = ArgumentCaptor.forClass(byte[].class);
        InOrder order = inOrder(execExecutor);
        order.verify(execExecutor).execute(eq("cid-1"), eq(List.of("/bin/mkdir", "-p", "/workspace/src", "/workspace/out")),
                isNull(), any(), any(JobDeadline.class), any());
        order.verify(execExecutor).execute(eq("cid-1"), eq(List.of("/bin/tar", "-m", "-xf", "-", "-C", "/workspace/src")),
                tarCaptor.capture(), any(), any(JobDeadline.class), any());
        order.verify(execExecutor).execute(eq("cid-1"), eq(List.of("/bin/chmod", "0444", "/workspace/src/Main.java")),
                isNull(), any(), any(JobDeadline.class), any());
        order.verify(execExecutor).execute(eq("cid-1"), eq(List.of("/bin/chmod", "0555", "/workspace/src")),
                isNull(), any(), any(JobDeadline.class), any());
        order.verify(execExecutor).execute(eq("cid-1"), eq(List.of("/bin/chmod", "0755", "/workspace/out")),
                isNull(), any(), any(JobDeadline.class), any());
        order.verify(execExecutor).execute(eq("cid-1"),
                eq(List.of("/usr/bin/stat", "-c", "%n:%u:%g:%a", "/workspace/src", "/workspace/out", "/workspace/src/Main.java")),
                isNull(), any(), any(JobDeadline.class), any());

        try (TarArchiveInputStream tin = new TarArchiveInputStream(new ByteArrayInputStream(tarCaptor.getValue()))) {
            TarArchiveEntry entry = tin.getNextEntry();
            assertNotNull(entry);
            assertEquals("Main.java", entry.getName());
            assertEquals(65534L, entry.getLongUserId());
            assertEquals(65534L, entry.getLongGroupId());
            assertEquals(0100444, entry.getMode());
            assertEquals(source, new String(tin.readAllBytes(), StandardCharsets.UTF_8));
        }
    }

    @Test
    void buildsTarWithUidGid65534AndMode0444() throws Exception {
        byte[] content = "public class Main {}".getBytes(StandardCharsets.UTF_8);
        byte[] tar = SandboxWorkspaceService.buildSingleFileTar("Main.java", content);

        try (TarArchiveInputStream tin = new TarArchiveInputStream(new ByteArrayInputStream(tar))) {
            TarArchiveEntry entry = tin.getNextEntry();
            assertNotNull(entry);
            assertEquals("Main.java", entry.getName());
            assertEquals(65534L, entry.getLongUserId());
            assertEquals(65534L, entry.getLongGroupId());
            assertEquals(0100444, entry.getMode());
            assertEquals(content.length, entry.getSize());
        }
    }

    @Test
    void mapsTarDeliveryFailureToCreateFailed() {
        when(execExecutor.execute(eq("cid-1"), eq(List.of("/bin/mkdir", "-p", "/workspace/src", "/workspace/out")),
                isNull(), any(), any(JobDeadline.class), any())).thenReturn(ok(""));
        when(execExecutor.execute(eq("cid-1"), eq(List.of("/bin/tar", "-m", "-xf", "-", "-C", "/workspace/src")),
                any(byte[].class), any(), any(JobDeadline.class), any()))
                .thenReturn(new ExecResult(TerminationReason.COMPLETED, 2, 0, 12, "", "tar: failed", ""));

        SandboxWorkspaceService svc = new SandboxWorkspaceService(execExecutor);
        DockerLifecycleException ex = assertThrows(
                DockerLifecycleException.class,
                () -> svc.prepareWorkspace("cid-1", "public class Main {}", () -> {})
        );
        assertEquals(Reason.CREATE_FAILED, ex.getReason());
    }

    @Test
    void mapsTarStdinTimeoutToLifecycleTimeout() {
        when(execExecutor.execute(eq("cid-1"), eq(List.of("/bin/mkdir", "-p", "/workspace/src", "/workspace/out")),
                isNull(), any(), any(JobDeadline.class), any())).thenReturn(ok(""));
        when(execExecutor.execute(eq("cid-1"), eq(List.of("/bin/tar", "-m", "-xf", "-", "-C", "/workspace/src")),
                any(byte[].class), any(), any(JobDeadline.class), any()))
                .thenReturn(new ExecResult(TerminationReason.TIMED_OUT, -1, 0, 0, "", "", ""));

        SandboxWorkspaceService svc = new SandboxWorkspaceService(execExecutor);
        DockerLifecycleException ex = assertThrows(
                DockerLifecycleException.class,
                () -> svc.prepareWorkspace("cid-1", "public class Main {}", () -> {})
        );
        assertEquals(Reason.LIFECYCLE_TIMEOUT, ex.getReason());
    }

    @Test
    void mapsTarStreamErrorToCreateFailed() {
        when(execExecutor.execute(eq("cid-1"), eq(List.of("/bin/mkdir", "-p", "/workspace/src", "/workspace/out")),
                isNull(), any(), any(JobDeadline.class), any())).thenReturn(ok(""));
        when(execExecutor.execute(eq("cid-1"), eq(List.of("/bin/tar", "-m", "-xf", "-", "-C", "/workspace/src")),
                any(byte[].class), any(), any(JobDeadline.class), any()))
                .thenReturn(new ExecResult(TerminationReason.EXEC_FAILED, -1, 0, 0, "", "stream error", ""));

        SandboxWorkspaceService svc = new SandboxWorkspaceService(execExecutor);
        DockerLifecycleException ex = assertThrows(
                DockerLifecycleException.class,
                () -> svc.prepareWorkspace("cid-1", "public class Main {}", () -> {})
        );
        assertEquals(Reason.CREATE_FAILED, ex.getReason());
    }

    @Test
    void failsClosedWhenStatReportsWrongOwnershipOrPermissions() {
        when(execExecutor.execute(eq("cid-1"), anyList(), any(), any(), any(JobDeadline.class), any()))
                .thenReturn(ok(""))
                .thenReturn(ok(""))
                .thenReturn(ok(""))
                .thenReturn(ok(""))
                .thenReturn(ok(""))
                .thenReturn(ok("/workspace/src:0:0:777\n/workspace/out:65534:65534:755\n/workspace/src/Main.java:65534:65534:444\n"));

        SandboxWorkspaceService svc = new SandboxWorkspaceService(execExecutor);
        DockerLifecycleException ex = assertThrows(
                DockerLifecycleException.class,
                () -> svc.prepareWorkspace("cid-1", "public class Main {}", () -> {})
        );
        assertEquals(Reason.INSPECT_MISMATCH, ex.getReason());
    }

    @Test
    void workspaceCapsEachStepAgainstSharedDeadlineAndAbortsBeforeExpiredStep() {
        AtomicLong clock = new AtomicLong(10_000_000_000L);
        JobDeadline sharedDeadline = JobDeadline.startWith(clock::get, Duration.ofSeconds(40), Duration.ofSeconds(45));
        clock.addAndGet(Duration.ofSeconds(37).toNanos()); // 3s left before 40s cutoff

        when(execExecutor.execute(eq("cid-dl"), eq(List.of("/bin/mkdir", "-p", "/workspace/src", "/workspace/out")),
                isNull(), eq(Duration.ofSeconds(3)), eq(sharedDeadline), any()))
                .thenAnswer(inv -> {
                    clock.addAndGet(Duration.ofSeconds(2).toNanos()); // 1s left
                    return ok("");
                });
        when(execExecutor.execute(eq("cid-dl"), eq(List.of("/bin/tar", "-m", "-xf", "-", "-C", "/workspace/src")),
                any(byte[].class), eq(Duration.ofSeconds(1)), eq(sharedDeadline), any()))
                .thenAnswer(inv -> {
                    clock.addAndGet(Duration.ofSeconds(1).toNanos()); // 0s left -> cutoff reached!
                    return ok("");
                });

        AtomicBoolean killed = new AtomicBoolean(false);
        SandboxWorkspaceService svc = new SandboxWorkspaceService(execExecutor);
        DockerLifecycleException ex = assertThrows(
                DockerLifecycleException.class,
                () -> svc.prepareWorkspace("cid-dl", "public class Main {}", sharedDeadline, () -> killed.set(true))
        );

        assertEquals(Reason.LIFECYCLE_TIMEOUT, ex.getReason());
        assertTrue(killed.get());
        verify(execExecutor, never()).execute(
                eq("cid-dl"), eq(List.of("/bin/chmod", "0444", "/workspace/src/Main.java")), any(), any(), any(JobDeadline.class), any());
    }

    private static ExecResult ok(String stdout) {
        return new ExecResult(TerminationReason.COMPLETED, 0, stdout.length(), 0, stdout, "", stdout);
    }
}
