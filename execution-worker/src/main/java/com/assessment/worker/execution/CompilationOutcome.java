package com.assessment.worker.execution;

/**
 * Distinct outcomes for Stage 2 Java 21 compilation inside the hardened sandbox.
 */
public enum CompilationOutcome {
    COMPILE_SUCCESS,
    COMPILE_ERROR,
    COMPILE_TIMEOUT,
    OUTPUT_LIMIT_EXCEEDED,
    SYSTEM_ERROR
}
