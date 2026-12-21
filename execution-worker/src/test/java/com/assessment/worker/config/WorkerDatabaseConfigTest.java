package com.assessment.worker.config;

import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class WorkerDatabaseConfigTest {

    @Test
    void parsesDefaultsRedactsPasswordAndValidatesConcurrencyPoolBounds() {
        WorkerDatabaseConfig cfg = WorkerDatabaseConfig.fromEnvironment(
                Map.of(
                        "DB_HOST", "127.0.0.1",
                        "DB_PORT", "5433",
                        "DB_NAME", "assessment_platform",
                        "WORKER_DB_PASSWORD", "secret-val-123"
                ),
                2
        );

        assertEquals("jdbc:postgresql://127.0.0.1:5433/assessment_platform", cfg.jdbcUrl());
        assertEquals("assessment_worker", cfg.username());
        assertEquals(6, cfg.maxPoolSize());
        assertTrue(cfg.requireWorkerRole());
        assertFalse(cfg.toString().contains("secret-val-123"));
        assertTrue(cfg.toString().contains("<redacted>"));

        assertThrows(IllegalArgumentException.class, () -> WorkerDatabaseConfig.fromEnvironment(Map.of(), 2));
        assertThrows(IllegalArgumentException.class, () -> new WorkerDatabaseConfig(
                "jdbc:mysql://localhost/db", "assessment_worker", "pw", 6, 2000, 5000, 5, true));
    }

    @Test
    void enforcesUniquePerProcessWorkerIdAndBoundedRuntimeParameters() {
        String id1 = WorkerRuntimeConfig.buildUniquePerProcessId("worker-node-a");
        String id2 = WorkerRuntimeConfig.buildUniquePerProcessId("worker-node-a");
        assertFalse(id1.equals(id2));
        assertTrue(id1.startsWith("worker-node-a-"));
        assertTrue(id1.length() <= WorkerRuntimeConfig.MAX_WORKER_ID_LENGTH);

        String longPrefix = "w".repeat(150);
        assertEquals(WorkerRuntimeConfig.MAX_WORKER_ID_LENGTH,
                WorkerRuntimeConfig.buildUniquePerProcessId(longPrefix).length());

        WorkerRuntimeConfig runtime = WorkerRuntimeConfig.fromEnvironment(Map.of("WORKER_CONCURRENCY", "3"));
        assertEquals(3, runtime.concurrency());
        assertEquals(50, runtime.sweepBatchSize());

        assertThrows(IllegalArgumentException.class,
                () -> WorkerRuntimeConfig.fromEnvironment(Map.of("WORKER_CONCURRENCY", "4")));
        assertThrows(IllegalArgumentException.class,
                () -> WorkerRuntimeConfig.fromEnvironment(Map.of("WORKER_CONCURRENCY", "0")));
    }
}
