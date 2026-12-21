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
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class SandboxStdinStagingServiceTest {

    private static final String EXPECTED_BOOTSTRAP_STAT =
            "/sandbox-io:65533:65533:755:directory\n"
                    + "/sandbox-io/bootstrap:65533:65533:555:directory\n"
                    + "/sandbox-io/bootstrap/com:65533:65533:555:directory\n"
                    + "/sandbox-io/bootstrap/com/assessment:65533:65533:555:directory\n"
                    + "/sandbox-io/bootstrap/com/assessment/worker:65533:65533:555:directory\n"
                    + "/sandbox-io/bootstrap/com/assessment/worker/sandbox:65533:65533:555:directory\n"
                    + "/sandbox-io/bootstrap/com/assessment/worker/sandbox/SandboxStdinBootstrap.class:65533:65533:444:regular file\n";

    @Mock
    private DockerExecExecutor execExecutor;

    @Test
    void stagesBootstrapOnceWithUidGid65533AndVerifiesEveryIntermediateDirectory() throws Exception {
        byte[] fakeClassBytes = new byte[]{(byte) 0xCA, (byte) 0xFE, (byte) 0xBA, (byte) 0xBE, 1, 2};
        when(execExecutor.executeAsUser(
                eq("cid-boot"),
                eq("65533:65533"),
                anyList(),
                isNull(),
                any(),
                any(),
                any(JobDeadline.class),
                any()
        )).thenAnswer(inv -> {
            List<String> cmd = inv.getArgument(2);
            if ("/usr/bin/stat".equals(cmd.get(0))) {
                return ok(EXPECTED_BOOTSTRAP_STAT);
            }
            return ok("");
        });

        SandboxStdinStagingService svc = new SandboxStdinStagingService(execExecutor, fakeClassBytes);
        JobDeadline deadline = JobDeadline.startNow();

        svc.ensureBootstrapStaged("cid-boot", deadline, () -> {});
        // Second call for the same container uses cached state without re-uploading.
        svc.ensureBootstrapStaged("cid-boot", deadline, () -> {});

        ArgumentCaptor<byte[]> tarCaptor = ArgumentCaptor.forClass(byte[].class);
        InOrder order = inOrder(execExecutor);
        order.verify(execExecutor).executeAsUser(
                eq("cid-boot"), eq("65533:65533"),
                eq(List.of("/bin/mkdir", "-p", "/sandbox-io/bootstrap/com/assessment/worker/sandbox")),
                isNull(), isNull(), any(), eq(deadline), any()
        );
        order.verify(execExecutor).executeAsUser(
                eq("cid-boot"), eq("65533:65533"),
                eq(List.of("/bin/tar", "-m", "-xf", "-", "-C", "/sandbox-io/bootstrap/com/assessment/worker/sandbox")),
                isNull(), tarCaptor.capture(), any(), eq(deadline), any()
        );
        order.verify(execExecutor).executeAsUser(
                eq("cid-boot"), eq("65533:65533"),
                eq(List.of("/bin/chmod", "0444", "/sandbox-io/bootstrap/com/assessment/worker/sandbox/SandboxStdinBootstrap.class")),
                isNull(), isNull(), any(), eq(deadline), any()
        );
        order.verify(execExecutor).executeAsUser(
                eq("cid-boot"), eq("65533:65533"),
                eq(List.of(
                        "/bin/chmod", "0555",
                        "/sandbox-io/bootstrap",
                        "/sandbox-io/bootstrap/com",
                        "/sandbox-io/bootstrap/com/assessment",
                        "/sandbox-io/bootstrap/com/assessment/worker",
                        "/sandbox-io/bootstrap/com/assessment/worker/sandbox"
                )),
                isNull(), isNull(), any(), eq(deadline), any()
        );
        order.verify(execExecutor).executeAsUser(
                eq("cid-boot"), eq("65533:65533"),
                eq(List.of(
                        "/usr/bin/stat", "-c", "%n:%u:%g:%a:%F",
                        "/sandbox-io",
                        "/sandbox-io/bootstrap",
                        "/sandbox-io/bootstrap/com",
                        "/sandbox-io/bootstrap/com/assessment",
                        "/sandbox-io/bootstrap/com/assessment/worker",
                        "/sandbox-io/bootstrap/com/assessment/worker/sandbox",
                        "/sandbox-io/bootstrap/com/assessment/worker/sandbox/SandboxStdinBootstrap.class"
                )),
                isNull(), isNull(), any(), eq(deadline), any()
        );
        verify(execExecutor, times(5)).executeAsUser(any(), any(), anyList(), any(), any(), any(), any(), any());

        try (TarArchiveInputStream tin = new TarArchiveInputStream(new ByteArrayInputStream(tarCaptor.getValue()))) {
            TarArchiveEntry entry = tin.getNextEntry();
            assertNotNull(entry);
            assertEquals("SandboxStdinBootstrap.class", entry.getName());
            assertEquals(65533L, entry.getLongUserId());
            assertEquals(65533L, entry.getLongGroupId());
            assertEquals(0100444, entry.getMode());
            assertArrayEquals(fakeClassBytes, tin.readAllBytes());
        }
    }

    @Test
    void rejectsTamperedIntermediateDirectoryOrSymlinkInBootstrapStat() {
        String symlinkTampered = EXPECTED_BOOTSTRAP_STAT.replace(
                "/sandbox-io/bootstrap/com/assessment:65533:65533:555:directory",
                "/sandbox-io/bootstrap/com/assessment:65534:65534:777:symbolic link"
        );
        when(execExecutor.executeAsUser(
                eq("cid-bad-boot"), eq("65533:65533"), anyList(), isNull(), any(), any(), any(), any()
        )).thenReturn(ok(""), ok(""), ok(""), ok(""), ok(symlinkTampered));

        SandboxStdinStagingService svc = new SandboxStdinStagingService(execExecutor);
        DockerLifecycleException ex = assertThrows(
                DockerLifecycleException.class,
                () -> svc.ensureBootstrapStaged("cid-bad-boot", JobDeadline.startNow(), () -> {})
        );
        assertEquals(Reason.INSPECT_MISMATCH, ex.getReason());
    }

    @Test
    void stagesInputWithMode0444AndExactByteLengthVerification() throws Exception {
        byte[] input = "10 20\n".getBytes(StandardCharsets.UTF_8);
        when(execExecutor.executeAsUser(
                eq("cid-in"), eq("65533:65533"), anyList(), isNull(), any(), any(), any(), any()
        )).thenAnswer(inv -> {
            List<String> cmd = inv.getArgument(2);
            if ("/usr/bin/stat".equals(cmd.get(0))) {
                return ok("/sandbox-io:65533:65533:755:directory:40\n/sandbox-io/in:65533:65533:444:regular file:" + input.length + "\n");
            }
            return ok("");
        });

        SandboxStdinStagingService svc = new SandboxStdinStagingService(execExecutor);
        svc.stageInput("cid-in", input, JobDeadline.startNow(), () -> {});

        ArgumentCaptor<byte[]> tarCaptor = ArgumentCaptor.forClass(byte[].class);
        InOrder order = inOrder(execExecutor);
        order.verify(execExecutor).executeAsUser(
                eq("cid-in"), eq("65533:65533"),
                eq(List.of("/bin/rm", "-f", "/sandbox-io/in")),
                isNull(), isNull(), any(), any(), any()
        );
        order.verify(execExecutor).executeAsUser(
                eq("cid-in"), eq("65533:65533"),
                eq(List.of("/bin/tar", "-m", "-xf", "-", "-C", "/sandbox-io")),
                isNull(), tarCaptor.capture(), any(), any(), any()
        );
        order.verify(execExecutor).executeAsUser(
                eq("cid-in"), eq("65533:65533"),
                eq(List.of("/bin/chmod", "0444", "/sandbox-io/in")),
                isNull(), isNull(), any(), any(), any()
        );
        order.verify(execExecutor).executeAsUser(
                eq("cid-in"), eq("65533:65533"),
                eq(List.of("/usr/bin/stat", "-c", "%n:%u:%g:%a:%F:%s", "/sandbox-io", "/sandbox-io/in")),
                isNull(), isNull(), any(), any(), any()
        );

        try (TarArchiveInputStream tin = new TarArchiveInputStream(new ByteArrayInputStream(tarCaptor.getValue()))) {
            TarArchiveEntry entry = tin.getNextEntry();
            assertNotNull(entry);
            assertEquals("in", entry.getName());
            assertEquals(65533L, entry.getLongUserId());
            assertEquals(65533L, entry.getLongGroupId());
            assertEquals(0100444, entry.getMode());
            assertArrayEquals(input, tin.readAllBytes());
        }
    }

    @Test
    void rejectsInputStatWithWrongByteLengthOrPermissions() {
        byte[] input = "secret".getBytes(StandardCharsets.UTF_8);
        when(execExecutor.executeAsUser(
                eq("cid-in-bad"), eq("65533:65533"), anyList(), isNull(), any(), any(), any(), any()
        )).thenReturn(
                ok(""),
                ok(""),
                ok(""),
                ok("/sandbox-io:65533:65533:755:directory:40\n/sandbox-io/in:65533:65533:644:regular file:999\n")
        );

        SandboxStdinStagingService svc = new SandboxStdinStagingService(execExecutor);
        DockerLifecycleException ex = assertThrows(
                DockerLifecycleException.class,
                () -> svc.stageInput("cid-in-bad", input, JobDeadline.startNow(), () -> {})
        );
        assertEquals(Reason.INSPECT_MISMATCH, ex.getReason());
    }

    @Test
    void clearInputExecutesAs65533AndFailsClosedOnErrorOrTimeout() {
        when(execExecutor.executeAsUser(
                eq("cid-clr"), eq("65533:65533"),
                eq(List.of("/bin/rm", "-f", "/sandbox-io/in")),
                isNull(), isNull(), any(), any(), any()
        )).thenReturn(new ExecResult(TerminationReason.TIMED_OUT, -1, 0, 0, "", "", ""));

        SandboxStdinStagingService svc = new SandboxStdinStagingService(execExecutor);
        AtomicBoolean killed = new AtomicBoolean(false);
        DockerLifecycleException ex = assertThrows(
                DockerLifecycleException.class,
                () -> svc.clearInput("cid-clr", JobDeadline.startNow(), () -> killed.set(true))
        );
        assertEquals(Reason.LIFECYCLE_TIMEOUT, ex.getReason());
        assertTrue(killed.get());
    }

    @Test
    void forgetContainerEvictsCachedBootstrapSoSubsequentStageRunsCleanly() {
        when(execExecutor.executeAsUser(
                eq("cid-cache"), eq("65533:65533"), anyList(), isNull(), any(), any(), any(JobDeadline.class), any()
        )).thenAnswer(inv -> {
            List<String> cmd = inv.getArgument(2);
            if ("/usr/bin/stat".equals(cmd.get(0))) {
                return ok(EXPECTED_BOOTSTRAP_STAT);
            }
            return ok("");
        });

        SandboxStdinStagingService svc = new SandboxStdinStagingService(execExecutor);
        JobDeadline deadline = JobDeadline.startNow();

        svc.ensureBootstrapStaged("cid-cache", deadline, () -> {});
        assertTrue(svc.isBootstrapCached("cid-cache"));

        svc.forgetContainer("cid-cache");
        assertTrue(!svc.isBootstrapCached("cid-cache"));

        svc.ensureBootstrapStaged("cid-cache", deadline, () -> {});
        assertTrue(svc.isBootstrapCached("cid-cache"));
        verify(execExecutor, times(10)).executeAsUser(any(), any(), anyList(), any(), any(), any(), any(), any());
    }

    private static ExecResult ok(String stdout) {
        return new ExecResult(TerminationReason.COMPLETED, 0, stdout.length(), 0, stdout, "", stdout);
    }
}
