package com.assessment.worker.db;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.util.Objects;

/**
 * Fail-closed PostgreSQL-backed {@link LeaseLookupPort} used by {@code OrphanContainerReaper}.
 * Never authorizes deletion on missing rows, SQL errors, timeouts, or inconsistent ownership metadata.
 */
public final class JdbcLeaseLookupPort implements LeaseLookupPort {

    private static final Logger log = LoggerFactory.getLogger(JdbcLeaseLookupPort.class);

    static final String LOOKUP_SQL = """
            SELECT status, worker_id, fencing_token, locked_until
            FROM execution_jobs
            WHERE id = ?
            """;

    private final DataSource dataSource;
    private final int queryTimeoutSeconds;

    public JdbcLeaseLookupPort(DataSource dataSource, int queryTimeoutSeconds) {
        this.dataSource = Objects.requireNonNull(dataSource, "dataSource must not be null");
        if (queryTimeoutSeconds < 1 || queryTimeoutSeconds > 15) {
            throw new IllegalArgumentException("queryTimeoutSeconds must be between 1 and 15");
        }
        this.queryTimeoutSeconds = queryTimeoutSeconds;
    }

    @Override
    public LeaseStatus lookupLease(ContainerLeaseQuery query) {
        if (query == null || query.jobId() == null || query.workerInstanceId() == null) {
            return LeaseStatus.UNKNOWN;
        }
        try (Connection conn = dataSource.getConnection()) {
            conn.setReadOnly(true);
            try (PreparedStatement ps = conn.prepareStatement(LOOKUP_SQL)) {
                ps.setQueryTimeout(queryTimeoutSeconds);
                ps.setObject(1, query.jobId());
                try (ResultSet rs = ps.executeQuery()) {
                    if (!rs.next()) {
                        return LeaseStatus.UNKNOWN;
                    }
                    String status = rs.getString("status");
                    String workerId = rs.getString("worker_id");
                    long dbToken = rs.getLong("fencing_token");
                    Timestamp lockedUntil = rs.getTimestamp("locked_until");
                    if (!conn.getAutoCommit()) {
                        conn.rollback();
                    }
                    return evaluateLeaseRow(query, status, workerId, dbToken, lockedUntil != null);
                }
            }
        } catch (SQLException | RuntimeException ex) {
            log.warn("Fail-closed lease lookup returned UNKNOWN for job {}: {}", query.jobId(), ex.getMessage());
            return LeaseStatus.UNKNOWN;
        }
    }

    static LeaseStatus evaluateLeaseRow(
            ContainerLeaseQuery query,
            String dbStatus,
            String dbWorkerId,
            long dbToken,
            boolean hasLockedUntil
    ) {
        if (dbStatus == null || dbToken < query.fencingToken()) {
            return LeaseStatus.UNKNOWN;
        }
        return switch (dbStatus) {
            case "COMPLETED", "DEAD_LETTER", "CANCELLED" -> LeaseStatus.EXPIRED;
            case "PENDING" -> (dbWorkerId == null && dbToken >= query.fencingToken())
                    ? LeaseStatus.EXPIRED
                    : LeaseStatus.UNKNOWN;
            case "LEASED" -> {
                if (!hasLockedUntil) {
                    yield LeaseStatus.UNKNOWN;
                }
                if (dbToken > query.fencingToken()) {
                    yield LeaseStatus.EXPIRED;
                }
                // dbToken == query.fencingToken()
                yield query.workerInstanceId().equals(dbWorkerId)
                        ? LeaseStatus.ACTIVE
                        : LeaseStatus.UNKNOWN;
            }
            default -> LeaseStatus.UNKNOWN;
        };
    }
}
