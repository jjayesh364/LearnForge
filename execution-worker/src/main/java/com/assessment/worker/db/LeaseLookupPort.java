package com.assessment.worker.db;

/**
 * Fail-closed abstraction for verifying PostgreSQL job lease ownership prior to cross-worker orphan cleanup.
 * Implementations and callers must ensure DB unavailability, timeouts, or ambiguous metadata map to {@link LeaseStatus#UNKNOWN}.
 */
public interface LeaseLookupPort {

    LeaseStatus lookupLease(ContainerLeaseQuery query);
}
