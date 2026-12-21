package com.assessment.worker.db;

import com.assessment.worker.config.WorkerDatabaseConfig;
import com.zaxxer.hikari.HikariDataSource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Instant;
import java.util.UUID;

/**
 * Shared Testcontainers PostgreSQL 16 test fixture implementing the approved out-of-band
 * role provisioning order and executing verbatim {@code V1} and {@code V2} Flyway SQL files.
 */
final class PostgresTestSupport {

    static final DockerImageName POSTGRES_IMAGE =
            DockerImageName.parse("postgres:16-alpine").asCompatibleSubstituteFor("postgres");

    static final String MIGRATOR_ROLE = "assessment_migrator";
    static final String WORKER_ROLE = "assessment_worker";
    static final String APP_ROLE = "assessment_app";

    private PostgresTestSupport() {
    }

    static PostgreSQLContainer<?> newPostgresContainer() {
        return new PostgreSQLContainer<>(POSTGRES_IMAGE)
                .withDatabaseName("assessment_platform")
                .withUsername("postgres")
                .withPassword("pg_" + UUID.randomUUID().toString().replace("-", ""));
    }

    record ProvisionedCredentials(String migratorPassword, String workerPassword, String appPassword) {
    }

    static ProvisionedCredentials provisionFreshV1ThenV2(PostgreSQLContainer<?> pg) throws Exception {
        String migPass = "mig_" + UUID.randomUUID().toString().replace("-", "");
        String wrkPass = "wrk_" + UUID.randomUUID().toString().replace("-", "");
        String appPass = "app_" + UUID.randomUUID().toString().replace("-", "");

        // Step 1: Out-of-band role & schema privileges before V1
        try (Connection admin = DriverManager.getConnection(pg.getJdbcUrl(), pg.getUsername(), pg.getPassword());
             Statement st = admin.createStatement()) {
            st.execute("CREATE ROLE " + MIGRATOR_ROLE + " LOGIN NOINHERIT NOSUPERUSER NOCREATEDB NOCREATEROLE PASSWORD '" + migPass + "'");
            st.execute("CREATE ROLE " + WORKER_ROLE + " LOGIN NOINHERIT NOSUPERUSER NOCREATEDB NOCREATEROLE PASSWORD '" + wrkPass + "'");
            st.execute("CREATE ROLE " + APP_ROLE + " LOGIN NOINHERIT NOSUPERUSER NOCREATEDB NOCREATEROLE PASSWORD '" + appPass + "'");
            st.execute("GRANT USAGE, CREATE ON SCHEMA public TO " + MIGRATOR_ROLE);
            // Simulate existing flyway_schema_history owned by assessment_migrator (as Flyway creates it on V1)
            st.execute("""
                    CREATE TABLE IF NOT EXISTS public.flyway_schema_history (
                        installed_rank INT NOT NULL PRIMARY KEY,
                        version VARCHAR(50),
                        description VARCHAR(200) NOT NULL,
                        type VARCHAR(20) NOT NULL,
                        script VARCHAR(1000) NOT NULL,
                        checksum INT,
                        installed_by VARCHAR(100) NOT NULL,
                        installed_on TIMESTAMP NOT NULL DEFAULT now(),
                        execution_time INT NOT NULL,
                        success BOOLEAN NOT NULL
                    )""");
            st.execute("ALTER TABLE public.flyway_schema_history OWNER TO " + MIGRATOR_ROLE);
        }

        // Step 2: Apply unchanged V1 strictly as assessment_migrator
        String v1Sql = readMigrationFile("V1__phase1_foundation.sql");
        try (Connection mig = DriverManager.getConnection(pg.getJdbcUrl(), MIGRATOR_ROLE, migPass)) {
            mig.setAutoCommit(false);
            try (Statement st = mig.createStatement()) {
                st.execute(v1Sql);
                st.execute("""
                        INSERT INTO public.flyway_schema_history
                        (installed_rank, version, description, type, script, checksum, installed_by, execution_time, success)
                        VALUES (1, '1', 'phase1 foundation', 'SQL', 'V1__phase1_foundation.sql', 1, CURRENT_USER, 1, TRUE)""");
            }
            mig.commit();
        }

        // Step 3: Narrow post-V1 runtime grants before V2
        try (Connection mig = DriverManager.getConnection(pg.getJdbcUrl(), MIGRATOR_ROLE, migPass);
             Statement st = mig.createStatement()) {
            st.execute("GRANT USAGE ON SCHEMA public TO " + WORKER_ROLE);
            st.execute("GRANT INSERT ON public.audit_logs TO " + WORKER_ROLE);
            st.execute("GRANT USAGE ON SCHEMA public TO " + APP_ROLE);
            st.execute("GRANT SELECT, INSERT, UPDATE, DELETE ON public.users, public.auth_tokens, "
                    + "public.account_locks, public.audit_logs, public.spring_session, public.spring_session_attributes TO " + APP_ROLE);
            st.execute("GRANT SELECT ON public.flyway_schema_history TO " + APP_ROLE);
        }

        // Step 4: Apply V2 strictly as assessment_migrator
        String v2Sql = readMigrationFile("V2__phase2_m2_execution_schema.sql");
        try (Connection mig = DriverManager.getConnection(pg.getJdbcUrl(), MIGRATOR_ROLE, migPass)) {
            mig.setAutoCommit(false);
            try (Statement st = mig.createStatement()) {
                st.execute(v2Sql);
                st.execute("""
                        INSERT INTO public.flyway_schema_history
                        (installed_rank, version, description, type, script, checksum, installed_by, execution_time, success)
                        VALUES (2, '2', 'phase2 m2 execution schema', 'SQL', 'V2__phase2_m2_execution_schema.sql', 2, CURRENT_USER, 1, TRUE)""");
            }
            mig.commit();
        }

        return new ProvisionedCredentials(migPass, wrkPass, appPass);
    }

    static String readMigrationFile(String filename) throws IOException {
        for (String sub : new String[]{"common", "postgresql", ""}) {
            Path direct = (sub.isEmpty()
                    ? Path.of("..", "backend", "src", "main", "resources", "db", "migration", filename)
                    : Path.of("..", "backend", "src", "main", "resources", "db", "migration", sub, filename)).normalize();
            if (Files.exists(direct)) {
                return Files.readString(direct, StandardCharsets.UTF_8);
            }
            Path rootRel = (sub.isEmpty()
                    ? Path.of("backend", "src", "main", "resources", "db", "migration", filename)
                    : Path.of("backend", "src", "main", "resources", "db", "migration", sub, filename)).normalize();
            if (Files.exists(rootRel)) {
                return Files.readString(rootRel, StandardCharsets.UTF_8);
            }
        }
        throw new IOException("Migration file not found: " + filename);
    }

    static UUID seedUser(Connection adminConn, String email) throws SQLException {
        UUID id = UUID.randomUUID();
        try (PreparedStatement ps = adminConn.prepareStatement("""
                INSERT INTO users (id, name, email, password_hash, role, status, must_change_password, created_at, updated_at)
                VALUES (?, ?, ?, 'hash', 'STUDENT', 'ACTIVE', FALSE, NOW(), NOW())""")) {
            ps.setObject(1, id);
            ps.setString(2, "Test User");
            ps.setString(3, email);
            ps.executeUpdate();
        }
        return id;
    }

    static UUID seedProblem(Connection adminConn, UUID authorId, int passingScorePercent, int timeLimitMs) throws SQLException {
        UUID id = UUID.randomUUID();
        try (PreparedStatement ps = adminConn.prepareStatement("""
                INSERT INTO coding_problems
                (id, chapter_id, title, prompt_markdown, starter_code, passing_score_percent, time_limit_ms, memory_limit_mb, created_by_user_id, created_at, updated_at)
                VALUES (?, NULL, 'Test Problem', 'Solve it', 'public class Main {}', ?, ?, 256, ?, NOW(), NOW())""")) {
            ps.setObject(1, id);
            ps.setInt(2, passingScorePercent);
            ps.setInt(3, timeLimitMs);
            ps.setObject(4, authorId);
            ps.executeUpdate();
        }
        return id;
    }

    static UUID seedTestCase(
            Connection adminConn,
            UUID problemId,
            int order,
            boolean isPublic,
            String stdin,
            String expectedStdout,
            int weight
    ) throws SQLException {
        UUID id = UUID.randomUUID();
        try (PreparedStatement ps = adminConn.prepareStatement("""
                INSERT INTO coding_test_cases (id, problem_id, case_order, is_public, input_data, expected_output, weight, created_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, NOW())""")) {
            ps.setObject(1, id);
            ps.setObject(2, problemId);
            ps.setInt(3, order);
            ps.setBoolean(4, isPublic);
            ps.setString(5, stdin);
            ps.setString(6, expectedStdout);
            ps.setInt(7, weight);
            ps.executeUpdate();
        }
        return id;
    }

    static record SeededJob(UUID jobId, UUID submissionId) {
    }

    static SeededJob seedSubmissionAndPendingJob(
            Connection adminConn,
            UUID problemId,
            UUID studentId,
            String fileName,
            String sourceCode,
            boolean cancelRequested,
            int maxAttempts,
            Instant createdAt
    ) throws SQLException {
        UUID submissionId = UUID.randomUUID();
        UUID jobId = UUID.randomUUID();
        try (PreparedStatement psSub = adminConn.prepareStatement("""
                INSERT INTO coding_submissions (id, problem_id, student_user_id, file_name, source_code, status, submitted_at)
                VALUES (?, ?, ?, ?, ?, 'QUEUED', NOW())""")) {
            psSub.setObject(1, submissionId);
            psSub.setObject(2, problemId);
            psSub.setObject(3, studentId);
            psSub.setString(4, fileName);
            psSub.setString(5, sourceCode);
            psSub.executeUpdate();
        }
        try (PreparedStatement psJob = adminConn.prepareStatement("""
                INSERT INTO execution_jobs (id, submission_id, status, attempt_count, max_attempts, fencing_token, cancel_requested, created_at, updated_at)
                VALUES (?, ?, 'PENDING', 0, ?, 0, ?, ?, ?)""")) {
            psJob.setObject(1, jobId);
            psJob.setObject(2, submissionId);
            psJob.setInt(3, maxAttempts);
            psJob.setBoolean(4, cancelRequested);
            psJob.setObject(5, java.sql.Timestamp.from(createdAt));
            psJob.setObject(6, java.sql.Timestamp.from(createdAt));
            psJob.executeUpdate();
        }
        return new SeededJob(jobId, submissionId);
    }

    static WorkerDatabaseConfig workerDbConfig(PostgreSQLContainer<?> pg, String workerPassword, int poolSize) {
        return new WorkerDatabaseConfig(
                pg.getJdbcUrl(),
                WORKER_ROLE,
                workerPassword,
                poolSize,
                WorkerDatabaseConfig.DEFAULT_CONNECT_TIMEOUT_MS,
                WorkerDatabaseConfig.DEFAULT_SOCKET_TIMEOUT_MS,
                WorkerDatabaseConfig.DEFAULT_QUERY_TIMEOUT_SECONDS,
                true
        );
    }

    static HikariDataSource workerDataSource(PostgreSQLContainer<?> pg, String workerPassword, int poolSize) {
        return WorkerDataSourceFactory.create(workerDbConfig(pg, workerPassword, poolSize));
    }
}
