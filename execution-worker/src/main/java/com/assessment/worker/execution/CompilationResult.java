package com.assessment.worker.execution;

import java.util.List;
import java.util.Objects;

/**
 * Immutable result of Stage 2 Java compilation inside an isolated sandbox container.
 *
 * <p>Diagnostics are sanitized and bounded to prevent leaking host paths, Docker internals,
 * infrastructure details, or secrets.</p>
 */
public record CompilationResult(
        CompilationOutcome outcome,
        int exitCode,
        String diagnostics,
        long rawStdoutBytes,
        long rawStderrBytes,
        boolean outputTruncated,
        List<String> generatedClassFiles
) {
    public CompilationResult {
        Objects.requireNonNull(outcome, "outcome must not be null");
        diagnostics = diagnostics == null ? "" : diagnostics;
        generatedClassFiles = generatedClassFiles == null ? List.of() : List.copyOf(generatedClassFiles);
    }

    public boolean isSuccess() {
        return outcome == CompilationOutcome.COMPILE_SUCCESS;
    }
}
