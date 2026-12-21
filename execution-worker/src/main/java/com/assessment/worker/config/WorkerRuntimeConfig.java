package com.assessment.worker.config;

import java.time.Duration;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * Validated per-worker-process runtime concurrency, polling, lease, and sweeper configuration.
 * Enforces unique per-process {@code workerInstanceId} identity (&lt;= 100 chars) across restarts.
 */
public record WorkerRuntimeConfig(
        String workerInstanceId,
        int concurrency,
        Duration pollInterval,
        Duration maxPollBackoff,
        Duration heartbeatInterval,
        Duration leaseDuration,
        Duration sweeperInterval,
        Duration orphanReapInterval,
        int sweepBatchSize,
        int maxSweepBatchesPerTick
) {
    public static final int MIN_CONCURRENCY = 1;
    public static final int MAX_CONCURRENCY = 3;
    public static final int DEFAULT_CONCURRENCY = 2;
    public static final int MAX_WORKER_ID_LENGTH = 100;
    public static final Duration DEFAULT_POLL_INTERVAL = Duration.ofMillis(250);
    public static final Duration DEFAULT_MAX_POLL_BACKOFF = Duration.ofSeconds(2);
    public static final Duration DEFAULT_HEARTBEAT_INTERVAL = Duration.ofSeconds(15);
    public static final Duration DEFAULT_LEASE_DURATION = Duration.ofSeconds(60);
    public static final Duration DEFAULT_SWEEPER_INTERVAL = Duration.ofSeconds(15);
    public static final Duration DEFAULT_ORPHAN_REAP_INTERVAL = Duration.ofSeconds(15);
    public static final int DEFAULT_SWEEP_BATCH_SIZE = 50;
    public static final int DEFAULT_MAX_SWEEP_BATCHES_PER_TICK = 10;

    public WorkerRuntimeConfig {
        if (workerInstanceId == null || workerInstanceId.isBlank() || workerInstanceId.length() > MAX_WORKER_ID_LENGTH) {
            throw new IllegalArgumentException("workerInstanceId must be 1..100 characters");
        }
        if (concurrency < MIN_CONCURRENCY || concurrency > MAX_CONCURRENCY) {
            throw new IllegalArgumentException("concurrency must be between " + MIN_CONCURRENCY + " and " + MAX_CONCURRENCY);
        }
        pollInterval = requirePositive(pollInterval, "pollInterval");
        maxPollBackoff = requirePositive(maxPollBackoff, "maxPollBackoff");
        if (maxPollBackoff.compareTo(pollInterval) < 0) {
            throw new IllegalArgumentException("maxPollBackoff must be >= pollInterval");
        }
        heartbeatInterval = requirePositive(heartbeatInterval, "heartbeatInterval");
        leaseDuration = requirePositive(leaseDuration, "leaseDuration");
        sweeperInterval = requirePositive(sweeperInterval, "sweeperInterval");
        orphanReapInterval = requirePositive(orphanReapInterval, "orphanReapInterval");
        if (sweepBatchSize < 1 || sweepBatchSize > 500) {
            throw new IllegalArgumentException("sweepBatchSize must be between 1 and 500");
        }
        if (maxSweepBatchesPerTick < 1 || maxSweepBatchesPerTick > 50) {
            throw new IllegalArgumentException("maxSweepBatchesPerTick must be between 1 and 50");
        }
    }

    public static WorkerRuntimeConfig fromEnvironment(Map<String, String> env) {
        Objects.requireNonNull(env, "env must not be null");
        String prefix = trimToNull(env.get("WORKER_INSTANCE_PREFIX"));
        if (prefix == null) {
            prefix = trimToNull(env.get("WORKER_INSTANCE_ID"));
        }
        String instanceId = buildUniquePerProcessId(prefix);
        int concurrency = parseBoundedInt(env.get("WORKER_CONCURRENCY"), DEFAULT_CONCURRENCY, MIN_CONCURRENCY, MAX_CONCURRENCY, "WORKER_CONCURRENCY");
        Duration pollMs = parseMillis(env.get("WORKER_POLL_INTERVAL_MS"), DEFAULT_POLL_INTERVAL, 25, 5_000, "WORKER_POLL_INTERVAL_MS");
        Duration backoffMs = parseMillis(env.get("WORKER_MAX_POLL_BACKOFF_MS"), DEFAULT_MAX_POLL_BACKOFF, (int) pollMs.toMillis(), 15_000, "WORKER_MAX_POLL_BACKOFF_MS");
        int batchSize = parseBoundedInt(env.get("WORKER_SWEEP_BATCH_SIZE"), DEFAULT_SWEEP_BATCH_SIZE, 1, 500, "WORKER_SWEEP_BATCH_SIZE");
        return new WorkerRuntimeConfig(
                instanceId,
                concurrency,
                pollMs,
                backoffMs,
                DEFAULT_HEARTBEAT_INTERVAL,
                DEFAULT_LEASE_DURATION,
                DEFAULT_SWEEPER_INTERVAL,
                DEFAULT_ORPHAN_REAP_INTERVAL,
                batchSize,
                DEFAULT_MAX_SWEEP_BATCHES_PER_TICK
        );
    }

    public static String buildUniquePerProcessId(String optionalPrefix) {
        String bootSuffix = UUID.randomUUID().toString().substring(0, 8);
        String trimmed = trimToNull(optionalPrefix);
        if (trimmed == null) {
            return UUID.randomUUID().toString();
        }
        int maxPrefix = MAX_WORKER_ID_LENGTH - 1 - bootSuffix.length();
        String clipped = trimmed.length() > maxPrefix ? trimmed.substring(0, maxPrefix) : trimmed;
        return clipped + "-" + bootSuffix;
    }

    private static Duration requirePositive(Duration value, String name) {
        Objects.requireNonNull(value, name + " must not be null");
        if (value.isZero() || value.isNegative()) {
            throw new IllegalArgumentException(name + " must be positive");
        }
        return value;
    }

    private static int parseBoundedInt(String raw, int defaultVal, int min, int max, String name) {
        String trimmed = trimToNull(raw);
        if (trimmed == null) {
            return defaultVal;
        }
        int val = Integer.parseInt(trimmed);
        if (val < min || val > max) {
            throw new IllegalArgumentException(name + " must be between " + min + " and " + max);
        }
        return val;
    }

    private static Duration parseMillis(String raw, Duration defaultVal, int minMs, int maxMs, String name) {
        String trimmed = trimToNull(raw);
        if (trimmed == null) {
            return defaultVal;
        }
        return Duration.ofMillis(parseBoundedInt(trimmed, (int) defaultVal.toMillis(), minMs, maxMs, name));
    }

    private static String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }
}
