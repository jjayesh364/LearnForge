package com.assessment.worker.db;

/**
 * Result of renewing an active worker job lease via fenced heartbeat SQL.
 */
public enum HeartbeatResult {
    RENEWED,
    LEASE_LOST_OR_CANCELLED,
    TRANSIENT_DB_ERROR
}
