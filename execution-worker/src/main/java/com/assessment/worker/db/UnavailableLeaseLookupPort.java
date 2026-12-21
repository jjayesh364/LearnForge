package com.assessment.worker.db;

/**
 * Pre-PostgreSQL default {@link LeaseLookupPort} that fails closed by returning {@link LeaseStatus#UNKNOWN}.
 * Ensures startup cleanup never removes containers owned by other worker instances before DB verification exists.
 */
public final class UnavailableLeaseLookupPort implements LeaseLookupPort {

    @Override
    public LeaseStatus lookupLease(ContainerLeaseQuery query) {
        return LeaseStatus.UNKNOWN;
    }
}
