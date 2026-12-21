package com.assessment.worker.db;

import org.junit.jupiter.api.Test;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

@Testcontainers
class WorkerPostgresRbacIT {

    @Container
    static final PostgreSQLContainer<?> PG = PostgresTestSupport.newPostgresContainer();

    @Test
    void enforcesOutOfBandRolesPhase1AclPreservationZeroPublicGrantsAnd42501Isolation() throws Exception {
        String migPass = "mig_" + UUID.randomUUID().toString().replace("-", "");
        String wrkPass = "wrk_" + UUID.randomUUID().toString().replace("-", "");
        String appPass = "app_" + UUID.randomUUID().toString().replace("-", "");

        // 1. Verify V2 fails clearly when assessment_worker role is missing
        try (PostgreSQLContainer<?> missingRolePg = PostgresTestSupport.newPostgresContainer()) {
            missingRolePg.start();
            try (Connection admin = DriverManager.getConnection(
                    missingRolePg.getJdbcUrl(), missingRolePg.getUsername(), missingRolePg.getPassword());
                 Statement st = admin.createStatement()) {
                st.execute("CREATE ROLE assessment_migrator LOGIN NOINHERIT NOSUPERUSER NOCREATEDB NOCREATEROLE PASSWORD '" + migPass + "'");
                st.execute("GRANT USAGE, CREATE ON SCHEMA public TO assessment_migrator");
            }
            try (Connection mig = DriverManager.getConnection(missingRolePg.getJdbcUrl(), "assessment_migrator", migPass);
                 Statement st = mig.createStatement()) {
                st.execute(PostgresTestSupport.readMigrationFile("V1__phase1_foundation.sql"));
                SQLException ex = assertThrows(SQLException.class,
                        () -> st.execute(PostgresTestSupport.readMigrationFile("V2__phase2_m2_execution_schema.sql")));
                assertTrue(ex.getMessage().contains("assessment_worker"),
                        "Expected explicit precondition error, got: " + ex.getMessage());
            }
        }

        // 2. Fresh-DB ordered provisioning & Phase 1 ACL preservation snapshot
        try (Connection admin = DriverManager.getConnection(PG.getJdbcUrl(), PG.getUsername(), PG.getPassword());
             Statement st = admin.createStatement()) {
            st.execute("CREATE ROLE assessment_migrator LOGIN NOINHERIT NOSUPERUSER NOCREATEDB NOCREATEROLE PASSWORD '" + migPass + "'");
            st.execute("CREATE ROLE assessment_worker LOGIN NOINHERIT NOSUPERUSER NOCREATEDB NOCREATEROLE PASSWORD '" + wrkPass + "'");
            st.execute("CREATE ROLE assessment_app LOGIN NOINHERIT NOSUPERUSER NOCREATEDB NOCREATEROLE PASSWORD '" + appPass + "'");
            st.execute("GRANT USAGE, CREATE ON SCHEMA public TO assessment_migrator");
            st.execute("""
                    CREATE TABLE public.flyway_schema_history (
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
            st.execute("ALTER TABLE public.flyway_schema_history OWNER TO assessment_migrator");
        }

        // Apply unchanged V1 as assessment_migrator
        try (Connection mig = DriverManager.getConnection(PG.getJdbcUrl(), "assessment_migrator", migPass);
             Statement st = mig.createStatement()) {
            st.execute(PostgresTestSupport.readMigrationFile("V1__phase1_foundation.sql"));
            st.execute("GRANT USAGE ON SCHEMA public TO assessment_worker");
            st.execute("GRANT INSERT ON public.audit_logs TO assessment_worker");
            st.execute("GRANT USAGE ON SCHEMA public TO assessment_app");
            st.execute("GRANT SELECT, INSERT, UPDATE, DELETE ON public.users, public.auth_tokens, "
                    + "public.account_locks, public.audit_logs, public.spring_session, public.spring_session_attributes TO assessment_app");
            st.execute("GRANT SELECT ON public.flyway_schema_history TO assessment_app");
        }

        Map<String, String> phase1AclBeforeV2 = snapshotAcls(PG.getJdbcUrl(), PG.getUsername(), PG.getPassword());

        // Apply V2 as assessment_migrator
        try (Connection mig = DriverManager.getConnection(PG.getJdbcUrl(), "assessment_migrator", migPass);
             Statement st = mig.createStatement()) {
            st.execute(PostgresTestSupport.readMigrationFile("V2__phase2_m2_execution_schema.sql"));
        }

        Map<String, String> phase1AclAfterV2 = snapshotAcls(PG.getJdbcUrl(), PG.getUsername(), PG.getPassword());
        assertEquals(phase1AclBeforeV2, phase1AclAfterV2,
                "V2 must never alter schema public ACL or existing Phase 1 table ACLs");

        // 3. Seed one job and verify Section 6 reconciliation query & complete 42501 matrix as assessment_worker
        UUID jobId;
        UUID subId;
        try (Connection admin = DriverManager.getConnection(PG.getJdbcUrl(), PG.getUsername(), PG.getPassword())) {
            UUID userId = PostgresTestSupport.seedUser(admin, "rbac@example.edu");
            UUID probId = PostgresTestSupport.seedProblem(admin, userId, 60, 2000);
            PostgresTestSupport.seedTestCase(admin, probId, 1, true, "1\n", "1\n", 10);
            var seeded = PostgresTestSupport.seedSubmissionAndPendingJob(
                    admin, probId, userId, "Main.java", "public class Main {}", false, 2, Instant.now());
            jobId = seeded.jobId();
            subId = seeded.submissionId();
            try (PreparedStatement ps = admin.prepareStatement(
                    "UPDATE coding_submissions SET completed_at = NOW() WHERE id = ?")) {
                ps.setObject(1, subId);
                ps.executeUpdate();
            }
        }

        // Future objects created by assessment_migrator must expose 0 PUBLIC grants & remain unreadable to worker
        try (Connection mig = DriverManager.getConnection(PG.getJdbcUrl(), "assessment_migrator", migPass);
             Statement st = mig.createStatement()) {
            st.execute("CREATE TABLE public.future_sensitive_records (id UUID PRIMARY KEY, secret TEXT)");
            st.execute("CREATE SEQUENCE public.future_token_seq");
        }

        try (Connection wrk = DriverManager.getConnection(PG.getJdbcUrl(), "assessment_worker", wrkPass);
             Statement st = wrk.createStatement()) {
            // Role hygiene assertions
            assertSingleBoolean(st, "SELECT rolinherit FROM pg_roles WHERE rolname = 'assessment_worker'", false);
            assertSingleBoolean(st, "SELECT rolsuper FROM pg_roles WHERE rolname = 'assessment_worker'", false);
            assertSingleBoolean(st, "SELECT rolcreaterole FROM pg_roles WHERE rolname = 'assessment_worker'", false);
            assertSingleBoolean(st, "SELECT rolcreatedb FROM pg_roles WHERE rolname = 'assessment_worker'", false);
            assertSingleBoolean(st, "SELECT pg_has_role('assessment_worker', 'assessment_app', 'MEMBER')", false);
            assertSingleBoolean(st, "SELECT pg_has_role('assessment_worker', 'assessment_migrator', 'MEMBER')", false);
            assertSingleBoolean(st, "SELECT has_schema_privilege('assessment_worker', 'public', 'CREATE')", false);
            assertSingleBoolean(st, "SELECT has_schema_privilege('assessment_worker', 'public', 'USAGE')", true);

            // Zero PUBLIC (grantee = 0) grants on all V2 tables and future objects
            try (ResultSet rs = st.executeQuery("""
                    SELECT c.relname, a.privilege_type
                    FROM pg_class c
                    JOIN pg_namespace n ON n.oid = c.relnamespace,
                    LATERAL aclexplode(COALESCE(c.relacl, acldefault(
                        CASE WHEN c.relkind = 'S' THEN 'S'::"char" ELSE 'r'::"char" END, c.relowner))) a
                    WHERE n.nspname = 'public'
                      AND a.grantee = 0
                      AND c.relname IN (
                          'coding_problems','coding_test_cases','coding_submissions',
                          'execution_jobs','coding_test_case_results',
                          'future_sensitive_records','future_token_seq'
                      )""")) {
                assertFalse(rs.next(), "PUBLIC (grantee = 0) must have zero grants on V2 and future objects");
            }

            // Execute COMPLETE Section 6 ambiguous-COMMIT reconciliation query as assessment_worker
            try (PreparedStatement ps = wrk.prepareStatement("""
                    SELECT ej.status AS job_status, ej.fencing_token, ej.worker_id,
                           ej.cancel_requested, ej.last_error_code, ej.locked_until, NOW() AS db_now,
                           cs.status AS sub_status, cs.completed_at,
                           (SELECT COUNT(*) FROM coding_test_case_results r WHERE r.submission_id = ej.submission_id) AS result_count
                    FROM execution_jobs ej
                    LEFT JOIN coding_submissions cs ON cs.id = ej.submission_id
                    WHERE ej.id = ?""")) {
                ps.setObject(1, jobId);
                try (ResultSet rs = ps.executeQuery()) {
                    assertTrue(rs.next());
                    assertEquals("PENDING", rs.getString("job_status"));
                    assertEquals("QUEUED", rs.getString("sub_status"));
                    assertNotNull(rs.getTimestamp("completed_at"), "assessment_worker must be able to read cs.completed_at");
                    assertEquals(0L, rs.getLong("result_count"));
                }
            }

            // Unauthorized column on coding_submissions MUST fail 42501
            assertSqlState42501(() -> st.executeQuery("SELECT idempotency_key FROM public.coding_submissions"));
            assertSqlState42501(() -> st.executeQuery("SELECT score_percent FROM public.coding_submissions"));

            // Schema DDL MUST fail 42501
            assertSqlState42501(() -> st.execute("CREATE TABLE public.evil_table (id INT)"));

            // audit_logs: INSERT (+ ON CONFLICT DO NOTHING) succeeds with INSERT-only privilege; SELECT/UPDATE/DELETE fail 42501
            UUID auditId = UUID.randomUUID();
            try (PreparedStatement psAudit = wrk.prepareStatement("""
                    INSERT INTO public.audit_logs (id, actor_user_id, action, entity_type, entity_id, details, ip_address, created_at)
                    VALUES (?, NULL, 'CODING_EXECUTION_COMPLETED', 'CODING_SUBMISSION', ?, '{"ok":true}', NULL, NOW())
                    ON CONFLICT DO NOTHING""")) {
                psAudit.setObject(1, auditId);
                psAudit.setString(2, subId.toString());
                assertEquals(1, psAudit.executeUpdate());
                assertEquals(0, psAudit.executeUpdate());
            }
            assertSqlState42501(() -> st.executeQuery("SELECT * FROM public.audit_logs"));
            assertSqlState42501(() -> st.executeUpdate("UPDATE public.audit_logs SET action = 'X'"));
            assertSqlState42501(() -> st.executeUpdate("DELETE FROM public.audit_logs"));

            // Denied Phase 1 & future tables: all verbs fail 42501 & effective privilege checks return false
            Map<String, String> deniedTableColumns = Map.of(
                    "users", "id",
                    "auth_tokens", "id",
                    "account_locks", "id",
                    "spring_session", "primary_id",
                    "spring_session_attributes", "session_primary_id",
                    "flyway_schema_history", "installed_rank",
                    "future_sensitive_records", "id"
            );
            for (var entry : deniedTableColumns.entrySet()) {
                String table = entry.getKey();
                String col = entry.getValue();
                for (String priv : List.of("SELECT", "INSERT", "UPDATE", "DELETE")) {
                    assertSingleBoolean(st,
                            "SELECT has_table_privilege('assessment_worker', 'public." + table + "', '" + priv + "')",
                            false);
                }
                assertSqlState42501(() -> st.executeQuery("SELECT * FROM public." + table));
                assertSqlState42501(() -> st.executeUpdate("DELETE FROM public." + table));
                assertSqlState42501(() -> st.executeUpdate("INSERT INTO public." + table + " DEFAULT VALUES"));
                assertSqlState42501(() -> st.executeUpdate("UPDATE public." + table + " SET " + col + " = NULL"));
            }
            assertSqlState42501(() -> st.executeQuery("SELECT nextval('public.future_token_seq')"));
        }

        // Confirm existing Phase 1 runtime role (assessment_app) continues reading users/sessions unaffected
        try (Connection app = DriverManager.getConnection(PG.getJdbcUrl(), "assessment_app", appPass);
             Statement st = app.createStatement();
             ResultSet rs = st.executeQuery("SELECT COUNT(*) FROM public.users")) {
            assertTrue(rs.next());
            assertEquals(1, rs.getInt(1));
        }
    }

    @Test
    void migratesExistingPhase1DbOwnedByAppRoleWithNarrowReferencesOnly() throws Exception {
        String migPass = "mig_" + UUID.randomUUID().toString().replace("-", "");
        String wrkPass = "wrk_" + UUID.randomUUID().toString().replace("-", "");
        String appPass = "app_" + UUID.randomUUID().toString().replace("-", "");

        try (PostgreSQLContainer<?> existingPg = PostgresTestSupport.newPostgresContainer()) {
            existingPg.start();
            // Simulate pre-existing Phase 1 DB where assessment_app originally created and owns V1 + flyway_schema_history
            try (Connection admin = DriverManager.getConnection(
                    existingPg.getJdbcUrl(), existingPg.getUsername(), existingPg.getPassword());
                 Statement st = admin.createStatement()) {
                st.execute("CREATE ROLE assessment_app LOGIN NOINHERIT NOSUPERUSER NOCREATEDB NOCREATEROLE PASSWORD '" + appPass + "'");
                st.execute("CREATE ROLE assessment_migrator LOGIN NOINHERIT NOSUPERUSER NOCREATEDB NOCREATEROLE PASSWORD '" + migPass + "'");
                st.execute("CREATE ROLE assessment_worker LOGIN NOINHERIT NOSUPERUSER NOCREATEDB NOCREATEROLE PASSWORD '" + wrkPass + "'");
                st.execute("GRANT USAGE, CREATE ON SCHEMA public TO assessment_app");
                st.execute("""
                        CREATE TABLE public.flyway_schema_history (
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
                st.execute("ALTER TABLE public.flyway_schema_history OWNER TO assessment_app");
            }

            try (Connection app = DriverManager.getConnection(existingPg.getJdbcUrl(), "assessment_app", appPass);
                 Statement st = app.createStatement()) {
                st.execute(PostgresTestSupport.readMigrationFile("V1__phase1_foundation.sql"));
                // Procedure A narrow grants only — NO REASSIGN OWNED, NO SELECT on Phase 1 data
                st.execute("GRANT USAGE ON SCHEMA public TO assessment_worker");
                st.execute("GRANT INSERT ON public.audit_logs TO assessment_worker");
                st.execute("GRANT REFERENCES (id) ON public.users TO assessment_migrator");
                st.execute("GRANT SELECT, INSERT, UPDATE, DELETE ON public.flyway_schema_history TO assessment_migrator");
            }
            try (Connection admin = DriverManager.getConnection(
                    existingPg.getJdbcUrl(), existingPg.getUsername(), existingPg.getPassword());
                 Statement st = admin.createStatement()) {
                st.execute("GRANT USAGE, CREATE ON SCHEMA public TO assessment_migrator");
            }

            try (Connection mig = DriverManager.getConnection(existingPg.getJdbcUrl(), "assessment_migrator", migPass);
                 Statement st = mig.createStatement()) {
                st.execute(PostgresTestSupport.readMigrationFile("V2__phase2_m2_execution_schema.sql"));
            }

            // assessment_migrator still cannot SELECT Phase 1 PII (users.email, auth_tokens, spring_session)
            try (Connection mig = DriverManager.getConnection(existingPg.getJdbcUrl(), "assessment_migrator", migPass);
                 Statement st = mig.createStatement()) {
                assertSqlState42501(() -> st.executeQuery("SELECT email FROM public.users"));
                assertSqlState42501(() -> st.executeQuery("SELECT * FROM public.auth_tokens"));
                assertSqlState42501(() -> st.executeQuery("SELECT * FROM public.spring_session"));
            }

            // assessment_worker has working column-scoped grants on V2 + INSERT-only on audit_logs
            try (Connection wrk = DriverManager.getConnection(existingPg.getJdbcUrl(), "assessment_worker", wrkPass);
                 Statement st = wrk.createStatement();
                 ResultSet rs = st.executeQuery("SELECT COUNT(*) FROM public.execution_jobs")) {
                assertTrue(rs.next());
                assertEquals(0, rs.getInt(1));
            }
        }
    }

    private static Map<String, String> snapshotAcls(String url, String user, String pass) throws SQLException {
        Map<String, String> map = new LinkedHashMap<>();
        try (Connection c = DriverManager.getConnection(url, user, pass);
             Statement st = c.createStatement()) {
            try (ResultSet rs = st.executeQuery("SELECT COALESCE(nspacl::text, '<null>') FROM pg_namespace WHERE nspname = 'public'")) {
                assertTrue(rs.next());
                map.put("schema:public", rs.getString(1));
            }
            try (ResultSet rs = st.executeQuery("""
                    SELECT c.relname, COALESCE(c.relacl::text, '<null>') AS acl
                    FROM pg_class c
                    JOIN pg_namespace n ON n.oid = c.relnamespace
                    WHERE n.nspname = 'public'
                      AND c.relname IN ('users','auth_tokens','account_locks','audit_logs','spring_session','spring_session_attributes')
                    ORDER BY c.relname""")) {
                while (rs.next()) {
                    map.put("table:" + rs.getString("relname"), rs.getString("acl"));
                }
            }
        }
        return map;
    }

    private static void assertSingleBoolean(Statement st, String sql, boolean expected) throws SQLException {
        try (ResultSet rs = st.executeQuery(sql)) {
            assertTrue(rs.next());
            assertEquals(expected, rs.getBoolean(1), "Assertion failed for SQL: " + sql);
        }
    }

    @FunctionalInterface
    private interface SqlWork {
        void run() throws SQLException;
    }

    private static void assertSqlState42501(SqlWork work) {
        SQLException ex = assertThrows(SQLException.class, work::run);
        assertEquals("42501", ex.getSQLState(), "Expected SQLSTATE 42501, got " + ex.getSQLState() + ": " + ex.getMessage());
    }
}
