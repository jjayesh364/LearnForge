package com.assessment.worker.db;

import com.assessment.worker.config.WorkerDatabaseConfig;
import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.Objects;
import java.util.Properties;

/**
 * Builds bounded {@link HikariDataSource} instances for {@code execution-worker}
 * with {@code autoCommit=false} and startup role verification ensuring {@code current_user}
 * matches {@code assessment_worker}.
 */
public final class WorkerDataSourceFactory {

    private WorkerDataSourceFactory() {
    }

    public static HikariDataSource create(WorkerDatabaseConfig config) {
        Objects.requireNonNull(config, "config must not be null");

        HikariConfig hc = new HikariConfig();
        hc.setPoolName("execution-worker-pg");
        hc.setJdbcUrl(config.jdbcUrl());
        hc.setUsername(config.username());
        hc.setPassword(config.password());
        hc.setDriverClassName("org.postgresql.Driver");
        hc.setAutoCommit(false);
        hc.setMaximumPoolSize(config.maxPoolSize());
        hc.setMinimumIdle(Math.min(2, config.maxPoolSize()));
        hc.setConnectionTimeout(config.connectTimeoutMs());
        hc.setValidationTimeout(Math.min(2_000L, config.connectTimeoutMs()));
        hc.setLeakDetectionThreshold(0L);

        Properties dsProps = new Properties();
        int connectSec = Math.max(1, (config.connectTimeoutMs() + 999) / 1_000);
        int socketSec = Math.max(1, (config.socketTimeoutMs() + 999) / 1_000);
        dsProps.setProperty("connectTimeout", Integer.toString(connectSec));
        dsProps.setProperty("socketTimeout", Integer.toString(socketSec));
        dsProps.setProperty("loginTimeout", Integer.toString(connectSec));
        hc.setDataSourceProperties(dsProps);

        HikariDataSource dataSource = new HikariDataSource(hc);
        try {
            verifyStartupRole(dataSource, config);
        } catch (RuntimeException ex) {
            dataSource.close();
            throw ex;
        }
        return dataSource;
    }

    static void verifyStartupRole(DataSource dataSource, WorkerDatabaseConfig config) {
        if (!config.requireWorkerRole()) {
            return;
        }
        try (Connection conn = dataSource.getConnection();
             Statement st = conn.createStatement();
             ResultSet rs = st.executeQuery("SELECT CURRENT_USER")) {
            if (!rs.next()) {
                throw new IllegalStateException("Unable to verify PostgreSQL CURRENT_USER at startup");
            }
            String currentUser = rs.getString(1);
            if (!WorkerDatabaseConfig.EXPECTED_WORKER_ROLE.equals(currentUser)) {
                throw new IllegalStateException("Worker must connect as " + WorkerDatabaseConfig.EXPECTED_WORKER_ROLE
                        + ", refusing startup as " + currentUser);
            }
            if (!conn.getAutoCommit()) {
                conn.rollback();
            }
        } catch (SQLException ex) {
            throw new IllegalStateException("Failed PostgreSQL worker startup verification: " + ex.getMessage(), ex);
        }
    }
}
