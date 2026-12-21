package com.assessment.worker.db;

/**
 * Result of verifying database lease ownership for an existing sandbox container.
 */
public enum LeaseStatus {
    /** An active lease still owns the job and container. */
    ACTIVE,
    /** Database lookup succeeded and conclusively proved no valid worker still owns the job/fencing token. */
    EXPIRED,
    /** Ownership could not be conclusively verified (DB unavailable, timeout, missing/inconsistent metadata). Fail closed. */
    UNKNOWN
}
