package com.assessment.worker.execution;

/**
 * Identifies whether the execution worker actively aborted an exec process,
 * taking strict classification precedence over container exit codes or OOM state.
 */
public enum WorkerKillReason {
    NONE,
    TIMEOUT,
    OUTPUT_LIMIT
}
