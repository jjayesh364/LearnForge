package com.assessment.worker.execution;

import com.assessment.worker.docker.DockerLifecycleException;
import com.assessment.worker.docker.DockerLifecycleException.Reason;
import org.apache.commons.compress.archivers.tar.TarArchiveEntry;
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Objects;

/**
 * Stage 1 workspace preparation inside an already started hardened sandbox container:
 * <ol>
 *   <li>Create {@code /workspace/src} and {@code /workspace/out} via {@code exec} as {@code 65534:65534} (no {@code chown}).</li>
 *   <li>Deliver worker-generated {@code Main.java} TAR stream over bounded {@code docker exec} stdin
 *       via {@code ["/bin/tar", "-m", "-xf", "-", "-C", "/workspace/src"]}.</li>
 *   <li>Enforce final permissions ({@code Main.java} {@code 0444}, {@code src} {@code 0555}, {@code out} {@code 0755}).</li>
 *   <li>Verify ownership and permissions read-only with {@code stat} before compilation.</li>
 * </ol>
 */
public class SandboxWorkspaceService {

    public static final String WORKSPACE_SRC = "/workspace/src";
    public static final String WORKSPACE_OUT = "/workspace/out";
    public static final String MAIN_JAVA_FILE = "Main.java";
    public static final String MAIN_JAVA_PATH = WORKSPACE_SRC + "/" + MAIN_JAVA_FILE;
    public static final int MAX_SOURCE_BYTES = 65_536;

    private static final int SANDBOX_UID = 65_534;
    private static final int SANDBOX_GID = 65_534;
    private static final Duration SETUP_STEP_TIMEOUT = Duration.ofSeconds(5);

    private static final List<String> EXPECTED_STAT_LINES = List.of(
            WORKSPACE_SRC + ":65534:65534:555",
            WORKSPACE_OUT + ":65534:65534:755",
            MAIN_JAVA_PATH + ":65534:65534:444"
    );

    private final DockerExecExecutor execExecutor;

    public SandboxWorkspaceService(DockerExecExecutor execExecutor) {
        this.execExecutor = Objects.requireNonNull(execExecutor, "execExecutor must not be null");
    }

    public void prepareWorkspace(String containerId, String mainJavaSource, Runnable onTimeoutKill) {
        prepareWorkspace(containerId, mainJavaSource, JobDeadline.startNow(), onTimeoutKill);
    }

    public void prepareWorkspace(
            String containerId,
            String mainJavaSource,
            JobDeadline deadline,
            Runnable onTimeoutKill
    ) {
        Objects.requireNonNull(containerId, "containerId must not be null");
        Objects.requireNonNull(deadline, "deadline must not be null");
        Objects.requireNonNull(onTimeoutKill, "onTimeoutKill must not be null");
        validateSource(mainJavaSource);

        // 1. Create /workspace/src and /workspace/out as UID/GID 65534:65534 on mounted tmpfs (no chown)
        runSetupCommand(containerId, List.of("/bin/mkdir", "-p", WORKSPACE_SRC, WORKSPACE_OUT), null,
                deadline, onTimeoutKill, "create workspace directories");

        // 2. Deliver Main.java TAR stream directly into running container's mounted /workspace/src via exec stdin (-m skips utimensat)
        byte[] tarBytes = buildSingleFileTar(MAIN_JAVA_FILE, mainJavaSource.getBytes(StandardCharsets.UTF_8));
        runSetupCommand(containerId, List.of("/bin/tar", "-m", "-xf", "-", "-C", WORKSPACE_SRC), tarBytes,
                deadline, onTimeoutKill, "deliver Main.java tar stream via stdin");

        // 3. Enforce final POSIX permissions (no shell interpolation, no chown)
        runSetupCommand(containerId, List.of("/bin/chmod", "0444", MAIN_JAVA_PATH), null,
                deadline, onTimeoutKill, "set Main.java read-only permissions");
        runSetupCommand(containerId, List.of("/bin/chmod", "0555", WORKSPACE_SRC), null,
                deadline, onTimeoutKill, "set /workspace/src read-only permissions");
        runSetupCommand(containerId, List.of("/bin/chmod", "0755", WORKSPACE_OUT), null,
                deadline, onTimeoutKill, "set /workspace/out writable permissions");

        // 4. Read-only stat verification before compilation
        Duration statBudget = requireExecutionBudget(deadline, onTimeoutKill, "verify workspace stat permissions");
        ExecResult statResult = execExecutor.execute(
                containerId,
                List.of("/usr/bin/stat", "-c", "%n:%u:%g:%a", WORKSPACE_SRC, WORKSPACE_OUT, MAIN_JAVA_PATH),
                null,
                statBudget,
                deadline,
                onTimeoutKill
        );
        if (!statResult.completedNormally() || statResult.exitCode() != 0) {
            Reason reason = statResult.terminationReason() == ExecResult.TerminationReason.TIMED_OUT
                    ? Reason.LIFECYCLE_TIMEOUT
                    : Reason.CREATE_FAILED;
            if (reason == Reason.LIFECYCLE_TIMEOUT) {
                safeKill(onTimeoutKill);
            }
            throw new DockerLifecycleException(
                    reason,
                    "Workspace stat ownership/permission verification failed (reason="
                            + statResult.terminationReason() + ", exit=" + statResult.exitCode()
                            + ", stderr=" + sanitizeStderr(statResult.stderrExcerpt()) + ")"
            );
        }

        List<String> actualLines = statResult.stdoutExcerpt()
                .replace("\r\n", "\n")
                .lines()
                .map(String::trim)
                .filter(s -> !s.isEmpty())
                .toList();

        if (!EXPECTED_STAT_LINES.equals(actualLines)) {
            throw new DockerLifecycleException(
                    Reason.INSPECT_MISMATCH,
                    "Workspace stat verification mismatch: expected " + EXPECTED_STAT_LINES + " but got " + actualLines
            );
        }
    }

    private static final int TAR_BLOCK_BYTES = 10_240;

    public static byte[] buildSingleFileTar(String fileName, byte[] content) {
        return buildSingleFileTar(fileName, content, SANDBOX_UID, SANDBOX_GID, 0100444);
    }

    /**
     * Builds a GNU-tar padded archive for a single file with explicit owner UID/GID and POSIX mode.
     */
    public static byte[] buildSingleFileTar(String fileName, byte[] content, int uid, int gid, int mode) {
        Objects.requireNonNull(fileName, "fileName must not be null");
        Objects.requireNonNull(content, "content must not be null");
        try (ByteArrayOutputStream baos = new ByteArrayOutputStream();
             TarArchiveOutputStream tarOut = new TarArchiveOutputStream(baos)) {
            TarArchiveEntry entry = new TarArchiveEntry(fileName);
            entry.setSize(content.length);
            entry.setMode(mode);
            entry.setUserId(uid);
            entry.setGroupId(gid);
            tarOut.putArchiveEntry(entry);
            tarOut.write(content);
            tarOut.closeArchiveEntry();
            tarOut.finish();
            byte[] rawTar = baos.toByteArray();
            // Pad to GNU tar's default 10,240-byte record block so tar reads end-of-archive zero blocks in one full block read.
            int remainder = rawTar.length % TAR_BLOCK_BYTES;
            if (remainder == 0) {
                return rawTar;
            }
            byte[] padded = new byte[rawTar.length + (TAR_BLOCK_BYTES - remainder)];
            System.arraycopy(rawTar, 0, padded, 0, rawTar.length);
            return padded;
        } catch (IOException ex) {
            throw new DockerLifecycleException(Reason.CREATE_FAILED, "Failed to build workspace TAR archive", ex);
        }
    }

    public static void validateSource(String source) {
        if (source == null || source.isBlank()) {
            throw new IllegalArgumentException("Main.java source must not be blank");
        }
        byte[] bytes = source.getBytes(StandardCharsets.UTF_8);
        if (bytes.length > MAX_SOURCE_BYTES) {
            throw new IllegalArgumentException("Main.java exceeds 65,536-byte limit: " + bytes.length);
        }
    }

    private Duration requireExecutionBudget(JobDeadline deadline, Runnable onTimeoutKill, String description) {
        Duration stepBudget = deadline.capToExecutionBudget(SETUP_STEP_TIMEOUT);
        if (stepBudget.isZero()) {
            safeKill(onTimeoutKill);
            throw new DockerLifecycleException(
                    Reason.LIFECYCLE_TIMEOUT,
                    "Execution cutoff expired before " + description
            );
        }
        return stepBudget;
    }

    private void runSetupCommand(
            String containerId,
            List<String> cmd,
            byte[] stdinBytes,
            JobDeadline deadline,
            Runnable onTimeoutKill,
            String description
    ) {
        Duration stepBudget = requireExecutionBudget(deadline, onTimeoutKill, description);
        ExecResult res = execExecutor.execute(containerId, cmd, stdinBytes, stepBudget, deadline, onTimeoutKill);
        if (!res.completedNormally() || res.exitCode() != 0) {
            Reason reason = res.terminationReason() == ExecResult.TerminationReason.TIMED_OUT
                    ? Reason.LIFECYCLE_TIMEOUT
                    : Reason.CREATE_FAILED;
            if (reason == Reason.LIFECYCLE_TIMEOUT) {
                safeKill(onTimeoutKill);
            }
            throw new DockerLifecycleException(
                    reason,
                    "Failed to " + description + " (reason=" + res.terminationReason()
                            + ", exit=" + res.exitCode()
                            + ", stderr=" + sanitizeStderr(res.stderrExcerpt()) + ")"
            );
        }
    }

    private static void safeKill(Runnable onTimeoutKill) {
        try {
            onTimeoutKill.run();
        } catch (RuntimeException ignored) {
            // Preserve original LIFECYCLE_TIMEOUT exception if cleanup also fails.
        }
    }

    private static String sanitizeStderr(String stderr) {
        if (stderr == null || stderr.isBlank()) {
            return "<empty>";
        }
        return stderr.replace("\r", " ").replace("\n", " ").trim();
    }
}
