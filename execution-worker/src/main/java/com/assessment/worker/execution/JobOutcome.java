package com.assessment.worker.execution;

/**
 * Distinct Stage 4 job-level outcomes coordinating lifecycle, workspace, compilation, execution, and cleanup.
 */
public enum JobOutcome {
    COMPLETED,
    INVALID_INPUT,
    CONTAINER_INIT_FAILED,
    WORKSPACE_FAILED,
    COMPILATION_FAILED,
    TERMINATED_ON_TEST_TIMEOUT,
    TERMINATED_ON_JOB_CUTOFF,
    TERMINATED_ON_OUTPUT_LIMIT,
    TERMINATED_ON_MEMORY_LIMIT,
    INFRASTRUCTURE_FAILURE,
    CLEANUP_FAILED
}
