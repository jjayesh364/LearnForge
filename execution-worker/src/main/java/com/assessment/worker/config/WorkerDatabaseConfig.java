package com.assessment.worker.config;

import java.util.Map;
import java.util.Objects;

/**
 * Validated PostgreSQL connection and pool settings for {@code execution-worker}.
 * Connects strictly as the least-privilege {@code assessment_worker} role and redacts
 * credentials from {@link #toString()}.
 */
public record WorkerDatabaseConfig(
        String jdbcUrl,
        String username,
        String password,
        int maxPoolSize,
        int connectTimeoutMs,
        int socketTimeoutMs,
        int queryTimeoutSeconds,
        boolean requireWorkerRole
) {
    public static final String EXPECTED_WORKER_ROLE = "assessment_worker";
    public static final int DEFAULT_CONNECT_TIMEOUT_MS = 2_000;
    public static final int DEFAULT_SOCKET_TIMEOUT_MS = 5_000;
    public static final int DEFAULT_QUERY_TIMEOUT_SECONDS = 5;

    public WorkerDatabaseConfig {
        if (jdbcUrl == null || !jdbcUrl.startsWith("jdbc:postgresql://")) {
            throw new IllegalArgumentException("jdbcUrl must start with jdbc:postgresql://");
        }
        username = requireNonBlank(username, "username");
        password = requireNonBlank(password, "password");
        if (maxPoolSize < 1 || maxPoolSize > 32) {
            throw new IllegalArgumentException("maxPoolSize must be between 1 and 32");
        }
        if (connectTimeoutMs < 500 || connectTimeoutMs > 15_000) {
            throw new IllegalArgumentException("connectTimeoutMs must be between 500 and 15000");
        }
        if (socketTimeoutMs < 500 || socketTimeoutMs > 30_000) {
            throw new IllegalArgumentException("socketTimeoutMs must be between 500 and 30000");
        }
        if (queryTimeoutSeconds < 1 || queryTimeoutSeconds > 15) {
            throw new IllegalArgumentException("queryTimeoutSeconds must be between 1 and 15");
        }
    }

    public static WorkerDatabaseConfig fromEnvironment(Map<String, String> env, int workerConcurrency) {
        Objects.requireNonNull(env, "env must not be null");
        String explicitUrl = trimToNull(env.get("WORKER_DB_JDBC_URL"));
        String jdbcUrl;
        if (explicitUrl != null) {
            jdbcUrl = explicitUrl;
        } else {
            String host = firstNonBlank(env.get("DB_HOST"), "localhost");
            String port = firstNonBlank(env.get("DB_PORT"), "5433");
            String dbName = firstNonBlank(env.get("DB_NAME"), "assessment_platform");
            jdbcUrl = "jdbc:postgresql://" + host + ":" + port + "/" + dbName;
        }
        String username = firstNonBlank(env.get("WORKER_DB_USERNAME"), EXPECTED_WORKER_ROLE);
        String password = requireNonBlank(env.get("WORKER_DB_PASSWORD"), "WORKER_DB_PASSWORD");
        int defaultPool = Math.max(6, Math.min(32, workerConcurrency + 4));
        int maxPool = parseBoundedInt(env.get("WORKER_DB_MAX_POOL_SIZE"), defaultPool, 1, 32, "WORKER_DB_MAX_POOL_SIZE");
        int connMs = parseBoundedInt(env.get("WORKER_DB_CONNECT_TIMEOUT_MS"), DEFAULT_CONNECT_TIMEOUT_MS, 500, 15_000, "WORKER_DB_CONNECT_TIMEOUT_MS");
        int sockMs = parseBoundedInt(env.get("WORKER_DB_SOCKET_TIMEOUT_MS"), DEFAULT_SOCKET_TIMEOUT_MS, 500, 30_000, "WORKER_DB_SOCKET_TIMEOUT_MS");
        int querySec = parseBoundedInt(env.get("WORKER_DB_QUERY_TIMEOUT_SECONDS"), DEFAULT_QUERY_TIMEOUT_SECONDS, 1, 15, "WORKER_DB_QUERY_TIMEOUT_SECONDS");
        return new WorkerDatabaseConfig(jdbcUrl, username, password, maxPool, connMs, sockMs, querySec, true);
    }

    @Override
    public String toString() {
        return "WorkerDatabaseConfig[jdbcUrl=" + jdbcUrl
                + ", username=" + username
                + ", password=<redacted>"
                + ", maxPoolSize=" + maxPoolSize
                + ", connectTimeoutMs=" + connectTimeoutMs
                + ", socketTimeoutMs=" + socketTimeoutMs
                + ", queryTimeoutSeconds=" + queryTimeoutSeconds
                + ", requireWorkerRole=" + requireWorkerRole + "]";
    }

    private static int parseBoundedInt(String raw, int defaultValue, int min, int max, String name) {
        String trimmed = trimToNull(raw);
        if (trimmed == null) {
            return defaultValue;
        }
        int parsed = Integer.parseInt(trimmed);
        if (parsed < min || parsed > max) {
            throw new IllegalArgumentException(name + " must be between " + min + " and " + max);
        }
        return parsed;
    }

    private static String requireNonBlank(String value, String name) {
        String trimmed = trimToNull(value);
        if (trimmed == null) {
            throw new IllegalArgumentException(name + " must not be blank");
        }
        return trimmed;
    }

    private static String firstNonBlank(String value, String fallback) {
        String trimmed = trimToNull(value);
        return trimmed != null ? trimmed : fallback;
    }

    private static String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }
}
