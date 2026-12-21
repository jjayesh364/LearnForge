package com.assessment.worker.execution;

/**
 * Explicit outcome of sandbox container teardown after a job finishes or fails.
 */
public enum CleanupStatus {
    NOT_NEEDED,
    CLEANUP_SUCCEEDED,
    CLEANUP_PENDING_OR_UNKNOWN,
    CLEANUP_FAILED
}
