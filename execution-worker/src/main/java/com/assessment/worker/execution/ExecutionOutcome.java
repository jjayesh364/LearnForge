package com.assessment.worker.execution;

/**
 * Distinct outcomes for Stage 3 Java 21 program execution inside the hardened sandbox.
 */
public enum ExecutionOutcome {
    EXECUTION_SUCCESS,
    RUNTIME_ERROR,
    TIME_LIMIT_EXCEEDED,
    OUTPUT_LIMIT_EXCEEDED,
    MEMORY_LIMIT_EXCEEDED,
    SYSTEM_ERROR
}
