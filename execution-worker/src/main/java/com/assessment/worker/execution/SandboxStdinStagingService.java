package com.assessment.worker.execution;

import com.assessment.worker.docker.DockerLifecycleException;
import com.assessment.worker.docker.DockerLifecycleException.Reason;
import com.assessment.worker.sandbox.SandboxStdinBootstrap;

import java.io.IOException;
import java.io.InputStream;
import java.time.Duration;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Trusted {@code 65533:65533} staging service for {@code /sandbox-io}:
 * <ul>
 *   <li>Stages {@link SandboxStdinBootstrap} at {@value #BOOTSTRAP_CLASS_PATH} with {@code 0555}
 *       directories and {@code 0444} class permissions, verified via {@code stat} across every
 *       intermediate directory.</li>
 *   <li>Stages only the active non-empty test case input at {@value #STAGED_STDIN_PATH} ({@code 0444},
 *       {@code 65533:65533}), verified for ownership, permissions, regular-file type, parent directory,
 *       and exact byte length prior to execution.</li>
 *   <li>Clears {@value #STAGED_STDIN_PATH} before empty-stdin execution and after completed runs.</li>
 * </ul>
 */
public class SandboxStdinStagingService {

    public static final String SANDBOX_IO_ROOT = "/sandbox-io";
    public static final String BOOTSTRAP_ROOT = SANDBOX_IO_ROOT + "/bootstrap";
    public static final String BOOTSTRAP_COM_DIR = BOOTSTRAP_ROOT + "/com";
    public static final String BOOTSTRAP_ASSESSMENT_DIR = BOOTSTRAP_COM_DIR + "/assessment";
    public static final String BOOTSTRAP_WORKER_DIR = BOOTSTRAP_ASSESSMENT_DIR + "/worker";
    public static final String BOOTSTRAP_SANDBOX_DIR = BOOTSTRAP_WORKER_DIR + "/sandbox";
    public static final String BOOTSTRAP_CLASS_FILE = "SandboxStdinBootstrap.class";
    public static final String BOOTSTRAP_CLASS_PATH = BOOTSTRAP_SANDBOX_DIR + "/" + BOOTSTRAP_CLASS_FILE;
    public static final String BOOTSTRAP_CLASS_NAME = "com.assessment.worker.sandbox.SandboxStdinBootstrap";
    public static final String STAGED_STDIN_FILE = "in";
    public static final String STAGED_STDIN_PATH = SANDBOX_IO_ROOT + "/" + STAGED_STDIN_FILE;

    static final int STAGING_UID = 65_533;
    static final int STAGING_GID = 65_533;
    private static final String STAGING_USER = DockerExecExecutor.TRUSTED_STAGING_USER;
    private static final Duration STAGING_STEP_TIMEOUT = Duration.ofSeconds(5);
    private static final int MAX_TRACKED_CONTAINERS = 1024;

    private static final List<String> BOOTSTRAP_STAT_TARGETS = List.of(
            SANDBOX_IO_ROOT,
            BOOTSTRAP_ROOT,
            BOOTSTRAP_COM_DIR,
            BOOTSTRAP_ASSESSMENT_DIR,
            BOOTSTRAP_WORKER_DIR,
            BOOTSTRAP_SANDBOX_DIR,
            BOOTSTRAP_CLASS_PATH
    );

    private static final List<String> EXPECTED_BOOTSTRAP_STAT_LINES = List.of(
            SANDBOX_IO_ROOT + ":65533:65533:755:directory",
            BOOTSTRAP_ROOT + ":65533:65533:555:directory",
            BOOTSTRAP_COM_DIR + ":65533:65533:555:directory",
            BOOTSTRAP_ASSESSMENT_DIR + ":65533:65533:555:directory",
            BOOTSTRAP_WORKER_DIR + ":65533:65533:555:directory",
            BOOTSTRAP_SANDBOX_DIR + ":65533:65533:555:directory",
            BOOTSTRAP_CLASS_PATH + ":65533:65533:444:regular file"
    );

    private static final String BOOTSTRAP_RESOURCE_PATH =
            "/com/assessment/worker/sandbox/SandboxStdinBootstrap.class";

    private final DockerExecExecutor execExecutor;
    private final byte[] bootstrapClassBytes;
    private final Set<String> bootstrapStagedContainers = Collections.synchronizedSet(
            Collections.newSetFromMap(new LinkedHashMap<>(64, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<String, Boolean> eldest) {
                    return size() > MAX_TRACKED_CONTAINERS;
                }
            })
    );

    public SandboxStdinStagingService(DockerExecExecutor execExecutor) {
        this(execExecutor, loadBootstrapClassBytes());
    }

    SandboxStdinStagingService(DockerExecExecutor execExecutor, byte[] bootstrapClassBytes) {
        this.execExecutor = Objects.requireNonNull(execExecutor, "execExecutor must not be null");
        if (bootstrapClassBytes == null || bootstrapClassBytes.length == 0) {
            throw new IllegalArgumentException("bootstrapClassBytes must not be empty");
        }
        this.bootstrapClassBytes = bootstrapClassBytes.clone();
    }

    /**
     * Ensures {@link SandboxStdinBootstrap} is staged and metadata-verified in {@code containerId}.
     */
    public void ensureBootstrapStaged(String containerId, JobDeadline deadline, Runnable onKillRequired) {
        Objects.requireNonNull(containerId, "containerId must not be null");
        Objects.requireNonNull(deadline, "deadline must not be null");
        Objects.requireNonNull(onKillRequired, "onKillRequired must not be null");

        if (bootstrapStagedContainers.contains(containerId)) {
            return;
        }

        // 1. Create package hierarchy under /sandbox-io/bootstrap as 65533:65533.
        runStagingCommand(
                containerId,
                List.of("/bin/mkdir", "-p", BOOTSTRAP_SANDBOX_DIR),
                null,
                deadline,
                onKillRequired,
                "create /sandbox-io/bootstrap directories"
        );

        // 2. Stage compiled SandboxStdinBootstrap.class via TAR stream as 65533:65533 mode 0444.
        byte[] bootstrapTar = SandboxWorkspaceService.buildSingleFileTar(
                BOOTSTRAP_CLASS_FILE, bootstrapClassBytes, STAGING_UID, STAGING_GID, 0100444
        );
        runStagingCommand(
                containerId,
                List.of("/bin/tar", "-m", "-xf", "-", "-C", BOOTSTRAP_SANDBOX_DIR),
                bootstrapTar,
                deadline,
                onKillRequired,
                "deliver SandboxStdinBootstrap.class tar stream"
        );

        // 3. Enforce strict read-only permissions on class file and every bootstrap directory.
        runStagingCommand(
                containerId,
                List.of("/bin/chmod", "0444", BOOTSTRAP_CLASS_PATH),
                null,
                deadline,
                onKillRequired,
                "set SandboxStdinBootstrap.class read-only permissions"
        );
        runStagingCommand(
                containerId,
                List.of(
                        "/bin/chmod", "0555",
                        BOOTSTRAP_ROOT,
                        BOOTSTRAP_COM_DIR,
                        BOOTSTRAP_ASSESSMENT_DIR,
                        BOOTSTRAP_WORKER_DIR,
                        BOOTSTRAP_SANDBOX_DIR
                ),
                null,
                deadline,
                onKillRequired,
                "set /sandbox-io/bootstrap directories read-only"
        );

        // 4. Verify every intermediate directory and the bootstrap class via stat metadata (no symlink following).
        List<String> statCmd = new java.util.ArrayList<>(2 + BOOTSTRAP_STAT_TARGETS.size());
        statCmd.add("/usr/bin/stat");
        statCmd.add("-c");
        statCmd.add("%n:%u:%g:%a:%F");
        statCmd.addAll(BOOTSTRAP_STAT_TARGETS);

        ExecResult statResult = executeStatCommand(containerId, statCmd, deadline, onKillRequired, "verify bootstrap stat metadata");
        List<String> actualLines = parseLines(statResult.stdoutExcerpt());
        if (!EXPECTED_BOOTSTRAP_STAT_LINES.equals(actualLines)) {
            throw new DockerLifecycleException(
                    Reason.INSPECT_MISMATCH,
                    "Bootstrap /sandbox-io stat verification mismatch: expected "
                            + EXPECTED_BOOTSTRAP_STAT_LINES + " but got " + actualLines
            );
        }

        bootstrapStagedContainers.add(containerId);
    }

    /**
     * Replaces {@value #STAGED_STDIN_PATH} with only the current non-empty test case input and verifies
     * parent directory and file ownership, permissions, regular-file type, and exact byte length.
     */
    public void stageInput(String containerId, byte[] stdinBytes, JobDeadline deadline, Runnable onKillRequired) {
        Objects.requireNonNull(containerId, "containerId must not be null");
        Objects.requireNonNull(deadline, "deadline must not be null");
        Objects.requireNonNull(onKillRequired, "onKillRequired must not be null");
        if (stdinBytes == null || stdinBytes.length == 0 || stdinBytes.length > JobTestCase.MAX_STDIN_BYTES_PER_TEST) {
            throw new IllegalArgumentException(
                    "stdinBytes length must be between 1 and " + JobTestCase.MAX_STDIN_BYTES_PER_TEST);
        }

        // Remove any prior 0444 input file before extracting fresh input.
        runStagingCommand(
                containerId,
                List.of("/bin/rm", "-f", STAGED_STDIN_PATH),
                null,
                deadline,
                onKillRequired,
                "clear previous staged stdin before staging"
        );

        byte[] stdinTar = SandboxWorkspaceService.buildSingleFileTar(
                STAGED_STDIN_FILE, stdinBytes, STAGING_UID, STAGING_GID, 0100444
        );
        runStagingCommand(
                containerId,
                List.of("/bin/tar", "-m", "-xf", "-", "-C", SANDBOX_IO_ROOT),
                stdinTar,
                deadline,
                onKillRequired,
                "deliver staged stdin tar stream"
        );

        runStagingCommand(
                containerId,
                List.of("/bin/chmod", "0444", STAGED_STDIN_PATH),
                null,
                deadline,
                onKillRequired,
                "set staged stdin read-only permissions"
        );

        ExecResult statResult = executeStatCommand(
                containerId,
                List.of("/usr/bin/stat", "-c", "%n:%u:%g:%a:%F:%s", SANDBOX_IO_ROOT, STAGED_STDIN_PATH),
                deadline,
                onKillRequired,
                "verify staged stdin stat metadata"
        );
        List<String> lines = parseLines(statResult.stdoutExcerpt());
        String expectedFileLine = STAGED_STDIN_PATH + ":65533:65533:444:regular file:" + stdinBytes.length;
        if (lines.size() != 2
                || !lines.get(0).startsWith(SANDBOX_IO_ROOT + ":65533:65533:755:directory:")
                || !expectedFileLine.equals(lines.get(1))) {
            throw new DockerLifecycleException(
                    Reason.INSPECT_MISMATCH,
                    "Staged stdin stat verification mismatch: expected [" + SANDBOX_IO_ROOT
                            + ":65533:65533:755:directory:*, " + expectedFileLine + "] but got " + lines
            );
        }
    }

    /**
     * Deletes any previous staged input file so empty-stdin execution sees {@code /dev/null} EOF only
     * and completed/failed runs leave no stale input in {@code /sandbox-io}.
     */
    public void clearInput(String containerId, JobDeadline deadline, Runnable onKillRequired) {
        Objects.requireNonNull(containerId, "containerId must not be null");
        Objects.requireNonNull(deadline, "deadline must not be null");
        Objects.requireNonNull(onKillRequired, "onKillRequired must not be null");

        runStagingCommand(
                containerId,
                List.of("/bin/rm", "-f", STAGED_STDIN_PATH),
                null,
                deadline,
                onKillRequired,
                "clear staged stdin file"
        );
    }

    /**
     * Clears any cached bootstrap tracking when a container is no longer in use.
     */
    public void forgetContainer(String containerId) {
        if (containerId != null) {
            bootstrapStagedContainers.remove(containerId);
        }
    }

    boolean isBootstrapCached(String containerId) {
        return containerId != null && bootstrapStagedContainers.contains(containerId);
    }

    static byte[] loadBootstrapClassBytes() {
        try (InputStream in = SandboxStdinBootstrap.class.getResourceAsStream(BOOTSTRAP_RESOURCE_PATH)) {
            if (in == null) {
                throw new IllegalStateException("Missing compiled bootstrap resource: " + BOOTSTRAP_RESOURCE_PATH);
            }
            byte[] bytes = in.readAllBytes();
            if (bytes.length == 0) {
                throw new IllegalStateException("Empty compiled bootstrap resource: " + BOOTSTRAP_RESOURCE_PATH);
            }
            return bytes;
        } catch (IOException ex) {
            throw new IllegalStateException("Failed to read compiled bootstrap resource: " + BOOTSTRAP_RESOURCE_PATH, ex);
        }
    }

    private ExecResult executeStatCommand(
            String containerId,
            List<String> cmd,
            JobDeadline deadline,
            Runnable onKillRequired,
            String description
    ) {
        Duration statBudget = requireExecutionBudget(deadline, onKillRequired, description);
        ExecResult res = execExecutor.executeAsUser(
                containerId, STAGING_USER, cmd, null, null, statBudget, deadline, onKillRequired
        );
        if (!res.completedNormally() || res.exitCode() != 0) {
            throw failureException(res, "Staging stat verification failed during " + description, onKillRequired);
        }
        return res;
    }

    private void runStagingCommand(
            String containerId,
            List<String> cmd,
            byte[] stdinBytes,
            JobDeadline deadline,
            Runnable onKillRequired,
            String description
    ) {
        Duration stepBudget = requireExecutionBudget(deadline, onKillRequired, description);
        ExecResult res = execExecutor.executeAsUser(
                containerId, STAGING_USER, cmd, null, stdinBytes, stepBudget, deadline, onKillRequired
        );
        if (!res.completedNormally() || res.exitCode() != 0) {
            throw failureException(res, "Failed to " + description, onKillRequired);
        }
    }

    private Duration requireExecutionBudget(JobDeadline deadline, Runnable onKillRequired, String description) {
        Duration stepBudget = deadline.capToExecutionBudget(STAGING_STEP_TIMEOUT);
        if (stepBudget.isZero()) {
            safeKill(onKillRequired);
            throw new DockerLifecycleException(
                    Reason.LIFECYCLE_TIMEOUT,
                    "Execution cutoff expired before " + description
            );
        }
        return stepBudget;
    }

    private static DockerLifecycleException failureException(ExecResult res, String prefix, Runnable onKillRequired) {
        Reason reason = res.terminationReason() == ExecResult.TerminationReason.TIMED_OUT
                ? Reason.LIFECYCLE_TIMEOUT
                : Reason.CREATE_FAILED;
        if (reason == Reason.LIFECYCLE_TIMEOUT) {
            safeKill(onKillRequired);
        }
        return new DockerLifecycleException(
                reason,
                prefix + " (reason=" + res.terminationReason() + ", exit=" + res.exitCode()
                        + ", stderr=" + sanitizeStderr(res.stderrExcerpt()) + ")"
        );
    }

    private static List<String> parseLines(String output) {
        if (output == null) {
            return List.of();
        }
        return output.replace("\r\n", "\n")
                .lines()
                .map(String::trim)
                .filter(s -> !s.isEmpty())
                .toList();
    }

    private static void safeKill(Runnable onKillRequired) {
        try {
            onKillRequired.run();
        } catch (RuntimeException ignored) {
            // Preserve original staging failure exception.
        }
    }

    private static String sanitizeStderr(String stderr) {
        if (stderr == null || stderr.isBlank()) {
            return "<empty>";
        }
        return stderr.replace("\r", " ").replace("\n", " ").trim();
    }
}
