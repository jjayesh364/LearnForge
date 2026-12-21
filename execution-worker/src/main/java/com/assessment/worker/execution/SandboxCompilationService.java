package com.assessment.worker.execution;

import com.assessment.worker.execution.ExecResult.TerminationReason;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;

/**
 * Stage 2 Java 21 compilation inside an already verified hardened sandbox container and workspace:
 * <ul>
 *   <li>Runs {@code javac -proc:none -d /workspace/out /workspace/src/Main.java} as UID/GID {@code 65534:65534}.</li>
 *   <li>Enforces a strict 10-second wall-clock timeout and bounded concurrent output draining.</li>
 *   <li>Verifies non-zero vs {@code 0} inspected exit codes and confirms {@code .class} outputs exist only under {@code /workspace/out}.</li>
 *   <li>Sanitizes diagnostics to omit host paths, Docker internals, and infrastructure details.</li>
 * </ul>
 */
public class SandboxCompilationService {

    private static final Logger log = LoggerFactory.getLogger(SandboxCompilationService.class);

    public static final Duration DEFAULT_COMPILE_TIMEOUT = Duration.ofSeconds(10);
    private static final Duration CLASS_CHECK_TIMEOUT = Duration.ofSeconds(5);

    static final List<String> COMPILE_COMMAND = List.of(
            "javac", "-proc:none", "-d", SandboxWorkspaceService.WORKSPACE_OUT, SandboxWorkspaceService.MAIN_JAVA_PATH
    );

    private static final List<String> FIND_CLASSES_COMMAND = List.of(
            "/usr/bin/find", "/workspace", "-maxdepth", "6", "-type", "f", "-name", "*.class"
    );

    private static final String TIMEOUT_MESSAGE = "Compilation timed out after 10 seconds.";
    private static final String OUTPUT_LIMIT_MESSAGE =
            "Compiler output exceeded maximum allowed size (262,144 bytes).";
    private static final String SYSTEM_ERROR_MESSAGE =
            "Compilation failed due to an internal execution environment error.";

    private final DockerExecExecutor execExecutor;
    private final Duration compileTimeout;

    public SandboxCompilationService(DockerExecExecutor execExecutor) {
        this(execExecutor, DEFAULT_COMPILE_TIMEOUT);
    }

    SandboxCompilationService(DockerExecExecutor execExecutor, Duration compileTimeout) {
        this.execExecutor = Objects.requireNonNull(execExecutor, "execExecutor must not be null");
        Objects.requireNonNull(compileTimeout, "compileTimeout must not be null");
        if (compileTimeout.isZero() || compileTimeout.isNegative()
                || compileTimeout.compareTo(DEFAULT_COMPILE_TIMEOUT) > 0) {
            throw new IllegalArgumentException(
                    "compileTimeout must be between 1ms and " + DEFAULT_COMPILE_TIMEOUT.toSeconds() + "s");
        }
        this.compileTimeout = compileTimeout;
    }

    public CompilationResult compile(String containerId, Runnable onKillRequired) {
        return compile(containerId, JobDeadline.startNow(), onKillRequired);
    }

    public CompilationResult compile(String containerId, JobDeadline deadline, Runnable onKillRequired) {
        return compile(containerId, deadline, onKillRequired, null);
    }

    public CompilationResult compile(
            String containerId,
            JobDeadline deadline,
            Runnable onKillRequired,
            JobCancellationSignal cancellationSignal
    ) {
        Objects.requireNonNull(containerId, "containerId must not be null");
        Objects.requireNonNull(deadline, "deadline must not be null");
        Objects.requireNonNull(onKillRequired, "onKillRequired must not be null");

        if (cancellationSignal != null && cancellationSignal.isCancelled()) {
            safeKill(onKillRequired);
            return new CompilationResult(
                    CompilationOutcome.SYSTEM_ERROR,
                    -1,
                    SYSTEM_ERROR_MESSAGE,
                    0L,
                    0L,
                    false,
                    List.of()
            );
        }

        Duration effectiveCompileTimeout = deadline.capToExecutionBudget(compileTimeout);
        if (effectiveCompileTimeout.isZero()) {
            safeKill(onKillRequired);
            return new CompilationResult(
                    CompilationOutcome.COMPILE_TIMEOUT,
                    -1,
                    "Compilation skipped: execution cutoff reached.",
                    0L,
                    0L,
                    false,
                    List.of()
            );
        }

        ExecResult compileExec = cancellationSignal == null
                ? execExecutor.execute(
                        containerId,
                        COMPILE_COMMAND,
                        null,
                        effectiveCompileTimeout,
                        deadline,
                        onKillRequired
                )
                : execExecutor.execute(
                        containerId,
                        COMPILE_COMMAND,
                        null,
                        null,
                        effectiveCompileTimeout,
                        deadline,
                        onKillRequired,
                        cancellationSignal
                );

        if (cancellationSignal != null && cancellationSignal.isCancelled()) {
            safeKill(onKillRequired);
            return new CompilationResult(
                    CompilationOutcome.SYSTEM_ERROR,
                    -1,
                    SYSTEM_ERROR_MESSAGE,
                    compileExec.rawStdoutBytes(),
                    compileExec.rawStderrBytes(),
                    isTruncated(compileExec),
                    List.of()
            );
        }

        return switch (compileExec.terminationReason()) {
            case TIMED_OUT -> new CompilationResult(
                    CompilationOutcome.COMPILE_TIMEOUT,
                    -1,
                    TIMEOUT_MESSAGE,
                    compileExec.rawStdoutBytes(),
                    compileExec.rawStderrBytes(),
                    isTruncated(compileExec),
                    List.of()
            );
            case OUTPUT_LIMIT_EXCEEDED -> new CompilationResult(
                    CompilationOutcome.OUTPUT_LIMIT_EXCEEDED,
                    -1,
                    OUTPUT_LIMIT_MESSAGE,
                    compileExec.rawStdoutBytes(),
                    compileExec.rawStderrBytes(),
                    true,
                    List.of()
            );
            case EXEC_FAILED -> new CompilationResult(
                    CompilationOutcome.SYSTEM_ERROR,
                    compileExec.exitCode(),
                    SYSTEM_ERROR_MESSAGE,
                    compileExec.rawStdoutBytes(),
                    compileExec.rawStderrBytes(),
                    isTruncated(compileExec),
                    List.of()
            );
            case COMPLETED -> handleCompletedCompile(containerId, deadline, compileExec, onKillRequired);
        };
    }

    private CompilationResult handleCompletedCompile(
            String containerId,
            JobDeadline deadline,
            ExecResult compileExec,
            Runnable onKillRequired
    ) {
        int exitCode = compileExec.exitCode();
        if (exitCode == 0) {
            return verifyGeneratedClassLocations(containerId, deadline, compileExec, onKillRequired);
        }

        // OpenJDK javac returns 1 (ERROR) for syntax/semantic errors and 2 (CMDERR) for missing/invalid source files.
        // Exit codes < 0, 3 (SYSERR), 4 (ABNORMAL), or >= 126 (missing binary / signal termination) indicate infra/JVM faults.
        if (exitCode == 1 || exitCode == 2) {
            String diagnostics = sanitizeDiagnostics(compileExec.stderrExcerpt(), compileExec.stdoutExcerpt());
            return new CompilationResult(
                    CompilationOutcome.COMPILE_ERROR,
                    exitCode,
                    diagnostics,
                    compileExec.rawStdoutBytes(),
                    compileExec.rawStderrBytes(),
                    isTruncated(compileExec),
                    List.of()
            );
        }

        log.warn("Compiler process exited abnormally for {} with exitCode={}", containerId, exitCode);
        safeKill(onKillRequired);
        return new CompilationResult(
                CompilationOutcome.SYSTEM_ERROR,
                exitCode,
                SYSTEM_ERROR_MESSAGE,
                compileExec.rawStdoutBytes(),
                compileExec.rawStderrBytes(),
                isTruncated(compileExec),
                List.of()
        );
    }

    private CompilationResult verifyGeneratedClassLocations(
            String containerId,
            JobDeadline deadline,
            ExecResult compileExec,
            Runnable onKillRequired
    ) {
        Duration checkBudget = deadline.capToExecutionBudget(CLASS_CHECK_TIMEOUT);
        if (checkBudget.isZero()) {
            log.warn("Execution cutoff reached before post-compile class verification for {}", containerId);
            safeKill(onKillRequired);
            return new CompilationResult(
                    CompilationOutcome.COMPILE_TIMEOUT,
                    -1,
                    "Compilation timed out before class verification.",
                    compileExec.rawStdoutBytes(),
                    compileExec.rawStderrBytes(),
                    isTruncated(compileExec),
                    List.of()
            );
        }

        ExecResult findResult = execExecutor.execute(
                containerId,
                FIND_CLASSES_COMMAND,
                null,
                checkBudget,
                deadline,
                onKillRequired
        );
        if (findResult.terminationReason() == TerminationReason.TIMED_OUT) {
            safeKill(onKillRequired);
            return new CompilationResult(
                    CompilationOutcome.COMPILE_TIMEOUT,
                    -1,
                    TIMEOUT_MESSAGE,
                    compileExec.rawStdoutBytes(),
                    compileExec.rawStderrBytes(),
                    isTruncated(compileExec),
                    List.of()
            );
        }
        if (findResult.terminationReason() == TerminationReason.OUTPUT_LIMIT_EXCEEDED) {
            safeKill(onKillRequired);
            return new CompilationResult(
                    CompilationOutcome.OUTPUT_LIMIT_EXCEEDED,
                    -1,
                    OUTPUT_LIMIT_MESSAGE,
                    compileExec.rawStdoutBytes(),
                    compileExec.rawStderrBytes(),
                    true,
                    List.of()
            );
        }
        if (!findResult.completedNormally() || findResult.exitCode() != 0) {
            log.warn("Post-compile class location check failed for {}: reason={}, exit={}",
                    containerId, findResult.terminationReason(), findResult.exitCode());
            safeKill(onKillRequired);
            return new CompilationResult(
                    CompilationOutcome.SYSTEM_ERROR,
                    0,
                    SYSTEM_ERROR_MESSAGE,
                    compileExec.rawStdoutBytes(),
                    compileExec.rawStderrBytes(),
                    isTruncated(compileExec),
                    List.of()
            );
        }

        String outPrefix = SandboxWorkspaceService.WORKSPACE_OUT + "/";
        List<String> lines = findResult.stdoutExcerpt()
                .replace("\r\n", "\n")
                .lines()
                .map(String::trim)
                .filter(s -> !s.isEmpty())
                .toList();

        List<String> relativeClasses = new ArrayList<>();
        for (String path : lines) {
            if (!path.startsWith(outPrefix)) {
                log.error("Security check failed: .class artifact generated outside {}: {}", outPrefix, path);
                safeKill(onKillRequired);
                return new CompilationResult(
                        CompilationOutcome.SYSTEM_ERROR,
                        0,
                        SYSTEM_ERROR_MESSAGE,
                        compileExec.rawStdoutBytes(),
                        compileExec.rawStderrBytes(),
                        isTruncated(compileExec),
                        List.of()
                );
            }
            relativeClasses.add(path.substring(outPrefix.length()));
        }
        Collections.sort(relativeClasses);
        String diagnostics = sanitizeDiagnostics(compileExec.stderrExcerpt(), compileExec.stdoutExcerpt());
        return new CompilationResult(
                CompilationOutcome.COMPILE_SUCCESS,
                0,
                diagnostics,
                compileExec.rawStdoutBytes(),
                compileExec.rawStderrBytes(),
                isTruncated(compileExec),
                relativeClasses
        );
    }

    static String sanitizeDiagnostics(String stderrExcerpt, String stdoutExcerpt) {
        StringBuilder combined = new StringBuilder();
        appendIfNotBlank(combined, stderrExcerpt);
        appendIfNotBlank(combined, stdoutExcerpt);
        if (combined.isEmpty()) {
            return "";
        }

        String sanitized = combined.toString()
                .replace(SandboxWorkspaceService.MAIN_JAVA_PATH, SandboxWorkspaceService.MAIN_JAVA_FILE)
                .replace(SandboxWorkspaceService.WORKSPACE_SRC + "/", "")
                .replace(SandboxWorkspaceService.WORKSPACE_OUT + "/", "");
        return OutputSanitizer.sanitizeAndCap(sanitized).trim();
    }

    private static void appendIfNotBlank(StringBuilder sb, String part) {
        if (part != null && !part.isBlank()) {
            if (!sb.isEmpty()) {
                sb.append('\n');
            }
            sb.append(part.trim());
        }
    }

    private static boolean isTruncated(ExecResult exec) {
        return exec.terminationReason() == TerminationReason.OUTPUT_LIMIT_EXCEEDED
                || exec.totalRawBytes() > BoundedOutputCollector.MAX_COMBINED_PERSISTED_BYTES
                || exec.stdoutExcerpt().contains(BoundedOutputCollector.TRUNCATION_MARKER)
                || exec.stderrExcerpt().contains(BoundedOutputCollector.TRUNCATION_MARKER);
    }

    private static void safeKill(Runnable onKillRequired) {
        try {
            onKillRequired.run();
        } catch (RuntimeException ex) {
            log.warn("Kill callback during post-compile error threw: {}", ex.getMessage());
        }
    }
}
