package com.assessment.worker.db;

import org.junit.jupiter.api.Test;

import javax.sql.DataSource;
import java.sql.SQLException;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class JdbcLeaseLookupPortTest {

    @Test
    void mapsEveryLeaseStateAndFailsClosedOnInconsistentOrUnavailableMetadata() throws Exception {
        UUID jobId = UUID.randomUUID();
        ContainerLeaseQuery query = new ContainerLeaseQuery(jobId, "worker-A", 2L);

        assertEquals(LeaseStatus.ACTIVE, JdbcLeaseLookupPort.evaluateLeaseRow(query, "LEASED", "worker-A", 2L, true));
        assertEquals(LeaseStatus.EXPIRED, JdbcLeaseLookupPort.evaluateLeaseRow(query, "LEASED", "worker-B", 3L, true));
        assertEquals(LeaseStatus.EXPIRED, JdbcLeaseLookupPort.evaluateLeaseRow(query, "COMPLETED", "worker-A", 2L, false));
        assertEquals(LeaseStatus.EXPIRED, JdbcLeaseLookupPort.evaluateLeaseRow(query, "DEAD_LETTER", null, 2L, false));
        assertEquals(LeaseStatus.EXPIRED, JdbcLeaseLookupPort.evaluateLeaseRow(query, "CANCELLED", null, 2L, false));
        assertEquals(LeaseStatus.EXPIRED, JdbcLeaseLookupPort.evaluateLeaseRow(query, "PENDING", null, 2L, false));

        // Ambiguous / inconsistent -> UNKNOWN (fail closed!)
        assertEquals(LeaseStatus.UNKNOWN, JdbcLeaseLookupPort.evaluateLeaseRow(query, "LEASED", "worker-B", 2L, true));
        assertEquals(LeaseStatus.UNKNOWN, JdbcLeaseLookupPort.evaluateLeaseRow(query, "LEASED", "worker-A", 2L, false));
        assertEquals(LeaseStatus.UNKNOWN, JdbcLeaseLookupPort.evaluateLeaseRow(query, "LEASED", "worker-A", 1L, true));
        assertEquals(LeaseStatus.UNKNOWN, JdbcLeaseLookupPort.evaluateLeaseRow(query, "PENDING", "worker-A", 2L, false));
        assertEquals(LeaseStatus.UNKNOWN, JdbcLeaseLookupPort.evaluateLeaseRow(query, null, "worker-A", 2L, true));

        // DB failure -> UNKNOWN
        DataSource brokenDs = mock(DataSource.class);
        when(brokenDs.getConnection()).thenThrow(new SQLException("DB offline"));
        JdbcLeaseLookupPort port = new JdbcLeaseLookupPort(brokenDs, 2);
        assertEquals(LeaseStatus.UNKNOWN, port.lookupLease(query));
        assertEquals(LeaseStatus.UNKNOWN, port.lookupLease(null));
    }
}
