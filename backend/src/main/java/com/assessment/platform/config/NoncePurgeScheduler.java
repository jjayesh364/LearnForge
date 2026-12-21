package com.assessment.platform.config;

import java.sql.SQLException;
import java.util.concurrent.atomic.AtomicBoolean;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(prefix = "app.nonce-purge", name = "enabled", havingValue = "true")
public class NoncePurgeScheduler {

    private static final Logger log = LoggerFactory.getLogger(NoncePurgeScheduler.class);
    private static final String SQL_PURGE_NONCES =
            "SELECT security_internal.fn_purge_expired_identity_nonces(?)";

    private final JdbcTemplate primaryJdbcTemplate;
    private final NoncePurgeProperties properties;
    private final AtomicBoolean running = new AtomicBoolean(false);

    public NoncePurgeScheduler(
            @Qualifier("jdbcTemplate") JdbcTemplate primaryJdbcTemplate,
            NoncePurgeProperties properties) {
        this.primaryJdbcTemplate = primaryJdbcTemplate;
        this.properties = properties;
    }

    @Scheduled(fixedDelayString = "${app.nonce-purge.fixed-delay-ms:60000}")
    public void scheduledPurge() {
        purgeExpiredOnce();
    }

    public int purgeExpiredOnce() {
        if (!running.compareAndSet(false, true)) {
            return 0;
        }
        try {
            int batchLimit = Math.max(1, Math.min(properties.getBatchSize(), 5_000));
            Integer deleted = primaryJdbcTemplate.queryForObject(SQL_PURGE_NONCES, Integer.class, batchLimit);
            int count = deleted == null ? 0 : deleted;
            if (count > 0) {
                log.debug("Purged {} expired DB identity nonces", count);
            }
            return count;
        } catch (DataAccessException ex) {
            log.warn("Failed expired DB identity nonce purge (sqlState={})", extractSqlState(ex));
            return 0;
        } finally {
            running.set(false);
        }
    }

    private static String extractSqlState(Throwable throwable) {
        Throwable cursor = throwable;
        while (cursor != null) {
            if (cursor instanceof SQLException sqlEx && sqlEx.getSQLState() != null) {
                return sqlEx.getSQLState();
            }
            cursor = cursor.getCause();
        }
        return "UNKNOWN";
    }
}
