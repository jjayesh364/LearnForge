package com.assessment.platform;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.assessment.platform.audit.AuditAction;
import com.assessment.platform.audit.AuditService;
import com.assessment.platform.config.NoncePurgeScheduler;
import com.assessment.platform.entity.User;
import com.assessment.platform.entity.UserRole;
import com.assessment.platform.exception.ApiError;
import com.assessment.platform.exception.GlobalExceptionHandler;
import com.assessment.platform.repository.UserRepository;
import com.assessment.platform.security.ActorDbContextExecutor;
import com.assessment.platform.security.DbAssertionSigner;
import com.assessment.platform.security.LoginRateLimiter;
import com.assessment.platform.security.PlatformUserDetails;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import javax.sql.DataSource;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest
@AutoConfigureMockMvc
class TripleDatasourceAndBindingIT {

    private static final String MIGRATOR_PASS = "mig_" + UUID.randomUUID().toString().replace("-", "");
    private static final String APP_PASS = "app_" + UUID.randomUUID().toString().replace("-", "");
    private static final String WORKER_PASS = "wrk_" + UUID.randomUUID().toString().replace("-", "");
    private static final String STUDENT_PASS = "stu_" + UUID.randomUUID().toString().replace("-", "");
    private static final String FACULTY_PASS = "fac_" + UUID.randomUUID().toString().replace("-", "");
    private static final byte[] SIGNING_KEY_1_BYTES = "0123456789abcdef0123456789abcdef".getBytes(StandardCharsets.UTF_8);
    private static final String SIGNING_KEY_1_B64 = Base64.getEncoder().encodeToString(SIGNING_KEY_1_BYTES);

    @Container
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine")
            .withDatabaseName("assessment_platform")
            .withUsername("postgres")
            .withPassword("postgres_dba_pass");

    @BeforeAll
    static void bootstrapAndMigrate() throws Exception {
        try (Connection admin = DriverManager.getConnection(
                     postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
             Statement st = admin.createStatement()) {
            st.execute("CREATE ROLE assessment_migrator LOGIN NOINHERIT NOSUPERUSER NOCREATEDB NOCREATEROLE NOBYPASSRLS PASSWORD '" + MIGRATOR_PASS + "'");
            st.execute("CREATE ROLE assessment_app LOGIN NOINHERIT NOSUPERUSER NOCREATEDB NOCREATEROLE NOBYPASSRLS PASSWORD '" + APP_PASS + "'");
            st.execute("CREATE ROLE assessment_worker LOGIN NOINHERIT NOSUPERUSER NOCREATEDB NOCREATEROLE NOBYPASSRLS PASSWORD '" + WORKER_PASS + "'");
            st.execute("CREATE ROLE assessment_student LOGIN NOINHERIT NOSUPERUSER NOCREATEDB NOCREATEROLE NOBYPASSRLS PASSWORD '" + STUDENT_PASS + "'");
            st.execute("CREATE ROLE assessment_faculty LOGIN NOINHERIT NOSUPERUSER NOCREATEDB NOCREATEROLE NOBYPASSRLS PASSWORD '" + FACULTY_PASS + "'");
            st.execute("CREATE ROLE assessment_proc_owner NOLOGIN NOINHERIT NOSUPERUSER NOCREATEDB NOCREATEROLE NOREPLICATION NOBYPASSRLS");

            st.execute("REVOKE CREATE ON SCHEMA public FROM PUBLIC");
            st.execute("GRANT USAGE, CREATE ON SCHEMA public TO assessment_migrator");
            st.execute("GRANT USAGE ON SCHEMA public TO assessment_app, assessment_worker, assessment_proc_owner, assessment_student, assessment_faculty");

            st.execute("CREATE SCHEMA IF NOT EXISTS security_internal AUTHORIZATION assessment_migrator");
            st.execute("REVOKE ALL ON SCHEMA security_internal FROM PUBLIC");
            st.execute("GRANT USAGE ON SCHEMA security_internal TO assessment_proc_owner, assessment_student, assessment_faculty, assessment_app");
            st.execute("CREATE EXTENSION IF NOT EXISTS pgcrypto WITH SCHEMA security_internal");
            st.execute("REVOKE ALL ON ALL FUNCTIONS IN SCHEMA security_internal FROM PUBLIC");
            st.execute("GRANT EXECUTE ON FUNCTION security_internal.hmac(bytea, bytea, text) TO assessment_proc_owner");
        }

        Flyway.configure()
                .dataSource(postgres.getJdbcUrl(), "assessment_migrator", MIGRATOR_PASS)
                .locations("classpath:db/migration/common", "classpath:db/migration/postgresql")
                .baselineOnMigrate(false)
                .load()
                .migrate();

        String postV3DbaSql;
        try (var in = TripleDatasourceAndBindingIT.class.getResourceAsStream("/db/dba/post_v3_transfer_proc_ownership.sql")) {
            if (in == null) {
                throw new IllegalStateException("Missing /db/dba/post_v3_transfer_proc_ownership.sql");
            }
            postV3DbaSql = new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
        String postV4DbaSql;
        try (var in = TripleDatasourceAndBindingIT.class.getResourceAsStream("/db/dba/post_v4_transfer_proc_ownership.sql")) {
            if (in == null) {
                throw new IllegalStateException("Missing /db/dba/post_v4_transfer_proc_ownership.sql");
            }
            postV4DbaSql = new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
        String postV5DbaSql;
        try (var in = TripleDatasourceAndBindingIT.class.getResourceAsStream("/db/dba/post_v5_transfer_proc_ownership.sql")) {
            if (in == null) {
                throw new IllegalStateException("Missing /db/dba/post_v5_transfer_proc_ownership.sql");
            }
            postV5DbaSql = new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
        try (Connection dba = DriverManager.getConnection(
                     postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
             Statement st = dba.createStatement()) {
            st.execute(postV3DbaSql);
            st.execute(postV4DbaSql);
            st.execute(postV5DbaSql);
            try (PreparedStatement ps = dba.prepareStatement(
                    "INSERT INTO security_internal.signing_keys (key_version, key_secret, status) VALUES (1, ?, 'ACTIVE')")) {
                ps.setBytes(1, SIGNING_KEY_1_BYTES);
                ps.executeUpdate();
            }
        }

        try (Connection mig = DriverManager.getConnection(
                     postgres.getJdbcUrl(), "assessment_migrator", MIGRATOR_PASS);
             Statement st = mig.createStatement()) {
            st.execute("GRANT SELECT, INSERT, UPDATE ON public.users, public.auth_tokens, public.account_locks TO assessment_app");
            st.execute("GRANT SELECT, INSERT ON public.audit_logs TO assessment_app");
            st.execute("GRANT SELECT, INSERT, UPDATE, DELETE ON public.spring_session, public.spring_session_attributes TO assessment_app");
            st.execute("GRANT SELECT ON public.flyway_schema_history TO assessment_app");
        }
    }

    @DynamicPropertySource
    static void configureProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", postgres::getJdbcUrl);
        registry.add("spring.datasource.username", () -> "assessment_app");
        registry.add("spring.datasource.password", () -> APP_PASS);
        registry.add("app.datasource.triple-pool.enabled", () -> "true");
        registry.add("app.datasource.faculty.url", postgres::getJdbcUrl);
        registry.add("app.datasource.faculty.username", () -> "assessment_faculty");
        registry.add("app.datasource.faculty.password", () -> FACULTY_PASS);
        registry.add("app.datasource.student.url", postgres::getJdbcUrl);
        registry.add("app.datasource.student.username", () -> "assessment_student");
        registry.add("app.datasource.student.password", () -> STUDENT_PASS);
        registry.add("app.db-assertion.enabled", () -> "true");
        registry.add("app.db-assertion.active-key-version", () -> "1");
        registry.add("app.db-assertion.database-name", postgres::getDatabaseName);
        registry.add("app.db-assertion.hmac-keys.1", () -> SIGNING_KEY_1_B64);
        registry.add("app.nonce-purge.enabled", () -> "true");
        registry.add("app.nonce-purge.batch-size", () -> "100");
        registry.add("spring.flyway.enabled", () -> "false");
    }

    @Autowired
    private DataSource primaryDataSource;

    @Autowired
    @Qualifier("facultyDataSource")
    private DataSource facultyDataSource;

    @Autowired
    @Qualifier("studentDataSource")
    private DataSource studentDataSource;

    @Autowired
    @Qualifier("jdbcTemplate")
    private JdbcTemplate primaryJdbcTemplate;

    @Autowired
    private ActorDbContextExecutor actorDbContextExecutor;

    @Autowired
    private DbAssertionSigner signer;

    @Autowired
    private NoncePurgeScheduler noncePurgeScheduler;

    @Autowired
    private GlobalExceptionHandler globalExceptionHandler;

    @Autowired
    private TestSupport testSupport;

    @Autowired
    private LoginRateLimiter loginRateLimiter;

    @Autowired
    private AuditService auditService;

    @Autowired
    private MockMvc mockMvc;

    @BeforeEach
    void setUp() throws Exception {
        loginRateLimiter.clearAll();
        try (Connection dba = DriverManager.getConnection(
                     postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
             Statement st = dba.createStatement()) {
            st.execute("TRUNCATE security_internal.used_identity_nonces, public.audit_logs, public.account_locks, public.auth_tokens, public.users, public.spring_session_attributes, public.spring_session CASCADE");
        }
    }

    @Test
    void tripleDatasourcesConnectUnderDistinctSessionUsersWithoutSetRole() throws Exception {
        assertRoleIdentity(primaryDataSource, "assessment_app");
        assertRoleIdentity(facultyDataSource, "assessment_faculty");
        assertRoleIdentity(studentDataSource, "assessment_student");

        assertThatThrownBy(() -> primaryJdbcTemplate.queryForObject(
                "SELECT key_version FROM security_internal.signing_keys LIMIT 1", Integer.class))
                .isInstanceOf(DataAccessException.class);
    }

    @Test
    void actorDbContextExecutorBindsIdentityEnforcesReadWritePreventsReplayAndLeavesNoPoolLeakage() throws Exception {
        User student = saveActiveUser("Student One", "stu1@u.edu", UserRole.STUDENT);
        User faculty = saveActiveUser("Faculty One", "fac1@u.edu", UserRole.FACULTY);
        User admin = saveActiveUser("Admin One", "adm1@u.edu", UserRole.ADMIN);

        PlatformUserDetails studentDetails = new PlatformUserDetails(student);
        PlatformUserDetails facultyDetails = new PlatformUserDetails(faculty);
        PlatformUserDetails adminDetails = new PlatformUserDetails(admin);

        MockHttpSession studentSession = new MockHttpSession();
        MockHttpSession facultySession = new MockHttpSession();

        // 1. Student read-only binding succeeds, verifies tx read-only, and blocks writes with SQLSTATE 25006
        UUID readSid = actorDbContextExecutor.inStudentReadTx(studentDetails, studentSession, jdbc -> {
            assertThat(jdbc.queryForObject("SELECT SESSION_USER::text", String.class)).isEqualTo("assessment_student");
            assertThat(jdbc.queryForObject("SELECT current_setting('transaction_read_only')", String.class))
                    .isEqualTo("on");
            UUID verified = jdbc.queryForObject("SELECT security_internal.fn_current_verified_student_id()", UUID.class);
            assertThat(verified).isEqualTo(student.getId());

            assertThatThrownBy(() -> jdbc.queryForObject(
                    "SELECT security_internal.fn_bind_student_context(?)",
                    UUID.class,
                    signer.signForStudent(student.getId(), postgres.getDatabaseName(), studentSession.getId())))
                    .isInstanceOf(DataAccessException.class)
                    .satisfies(ex -> {
                        ResponseEntity<ApiError> mapped = globalExceptionHandler.handleDataAccess(
                                (DataAccessException) ex, new MockHttpServletRequest("POST", "/api/v1/test"));
                        assertThat(mapped.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
                        assertThat(mapped.getBody().errorCode()).isEqualTo("READ_ONLY_TRANSACTION");
                    });
            return verified;
        });
        assertThat(readSid).isEqualTo(student.getId());

        // 2. Pool checkout hygiene: no residual app.actor_assertion leaked outside TX
        assertCleanPooledConnection(studentDataSource);

        // 3. Student write TX binds fn_sid() and records single-use nonce in used_identity_nonces
        UUID writeSid = actorDbContextExecutor.inStudentWriteTx(studentDetails, studentSession, jdbc -> {
            assertThat(jdbc.queryForObject("SELECT current_setting('transaction_read_only')", String.class))
                    .isEqualTo("off");
            return jdbc.queryForObject("SELECT security_internal.fn_current_verified_student_id()", UUID.class);
        });
        assertThat(writeSid).isEqualTo(student.getId());
        assertThat(countNonces(student.getId())).isEqualTo(1);
        assertCleanPooledConnection(studentDataSource);

        // 4. Write assertion replay protection (SQLSTATE 42501 -> 403 DB_ACCESS_DENIED)
        String oneTimeAssertion = signer.signForStudent(student.getId(), postgres.getDatabaseName(), studentSession.getId());
        try (Connection conn = studentDataSource.getConnection()) {
            conn.setAutoCommit(false);
            try (PreparedStatement ps = conn.prepareStatement("SELECT security_internal.fn_bind_student_context(?)")) {
                ps.setString(1, oneTimeAssertion);
                ps.execute();
            }
            conn.commit();

            conn.setAutoCommit(false);
            assertThatThrownBy(() -> {
                try (PreparedStatement ps = conn.prepareStatement("SELECT security_internal.fn_bind_student_context(?)")) {
                    ps.setString(1, oneTimeAssertion);
                    ps.execute();
                }
            }).isInstanceOf(SQLException.class)
                    .satisfies(sqlEx -> assertThat(((SQLException) sqlEx).getSQLState()).isEqualTo("42501"));
            conn.rollback();
        }

        // 5. Faculty read & write context bindings
        UUID facReadId = actorDbContextExecutor.inFacultyReadTx(facultyDetails, facultySession, jdbc -> {
            assertThat(jdbc.queryForObject("SELECT SESSION_USER::text", String.class)).isEqualTo("assessment_faculty");
            assertThat(jdbc.queryForObject("SELECT current_setting('transaction_read_only')", String.class))
                    .isEqualTo("on");
            return jdbc.queryForObject("SELECT security_internal.fn_current_verified_faculty_id()", UUID.class);
        });
        assertThat(facReadId).isEqualTo(faculty.getId());

        UUID facWriteId = actorDbContextExecutor.inFacultyWriteTx(facultyDetails, facultySession, jdbc -> {
            assertThat(jdbc.queryForObject("SELECT current_setting('transaction_read_only')", String.class))
                    .isEqualTo("off");
            return jdbc.queryForObject("SELECT security_internal.fn_current_verified_faculty_id()", UUID.class);
        });
        assertThat(facWriteId).isEqualTo(faculty.getId());
        assertCleanPooledConnection(facultyDataSource);

        // 6. Role & session guards + nested cross-pool prohibition
        assertThatThrownBy(() -> actorDbContextExecutor.inFacultyReadTx(studentDetails, studentSession, j -> null))
                .isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> actorDbContextExecutor.inStudentReadTx(facultyDetails, facultySession, j -> null))
                .isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> actorDbContextExecutor.inStudentReadTx(adminDetails, studentSession, j -> null))
                .isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> actorDbContextExecutor.inStudentReadTx(studentDetails, null, j -> null))
                .isInstanceOf(AccessDeniedException.class);

        actorDbContextExecutor.inStudentReadTx(studentDetails, studentSession, jdbc -> {
            assertThatThrownBy(() -> actorDbContextExecutor.inFacultyReadTx(facultyDetails, facultySession, inner -> null))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("Nested or cross-pool");
            return null;
        });
    }

    @Test
    void noncePurgeSchedulerDeletesExpiredNoncesUsingPrimaryPoolOnly() throws Exception {
        User student = saveActiveUser("Purge Student", "purge@u.edu", UserRole.STUDENT);
        UUID expiredNonce1 = UUID.randomUUID();
        UUID expiredNonce2 = UUID.randomUUID();
        UUID activeNonce = UUID.randomUUID();

        try (Connection dba = DriverManager.getConnection(
                     postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
             PreparedStatement ps = dba.prepareStatement(
                     "INSERT INTO security_internal.used_identity_nonces (nonce, user_id, db_role, expires_at) "
                             + "VALUES (?, ?, 'assessment_student', NOW() + (? * INTERVAL '1 second'))")) {
            ps.setObject(1, expiredNonce1);
            ps.setObject(2, student.getId());
            ps.setInt(3, -30);
            ps.addBatch();

            ps.setObject(1, expiredNonce2);
            ps.setObject(2, student.getId());
            ps.setInt(3, -20);
            ps.addBatch();

            ps.setObject(1, activeNonce);
            ps.setObject(2, student.getId());
            ps.setInt(3, 60);
            ps.addBatch();

            ps.executeBatch();
        }

        int purged = noncePurgeScheduler.purgeExpiredOnce();
        assertThat(purged).isEqualTo(2);
        assertThat(countNonces(student.getId())).isEqualTo(1);
    }

    @Test
    void concurrentActorTransactionsMaintainStrictIdentityIsolation() throws Exception {
        User stuA = saveActiveUser("Stu A", "stua@u.edu", UserRole.STUDENT);
        User stuB = saveActiveUser("Stu B", "stub@u.edu", UserRole.STUDENT);
        User facA = saveActiveUser("Fac A", "faca@u.edu", UserRole.FACULTY);

        PlatformUserDetails detailsStuA = new PlatformUserDetails(stuA);
        PlatformUserDetails detailsStuB = new PlatformUserDetails(stuB);
        PlatformUserDetails detailsFacA = new PlatformUserDetails(facA);

        MockHttpSession sessionStuA = new MockHttpSession();
        MockHttpSession sessionStuB = new MockHttpSession();
        MockHttpSession sessionFacA = new MockHttpSession();

        ExecutorService pool = Executors.newFixedThreadPool(6);
        try {
            List<Callable<Boolean>> tasks = new ArrayList<>();
            for (int i = 0; i < 6; i++) {
                final int idx = i;
                tasks.add(() -> {
                    if (idx % 3 == 0) {
                        UUID got = actorDbContextExecutor.inStudentWriteTx(detailsStuA, sessionStuA,
                                jdbc -> jdbc.queryForObject("SELECT security_internal.fn_current_verified_student_id()", UUID.class));
                        return stuA.getId().equals(got);
                    } else if (idx % 3 == 1) {
                        UUID got = actorDbContextExecutor.inStudentReadTx(detailsStuB, sessionStuB,
                                jdbc -> jdbc.queryForObject("SELECT security_internal.fn_current_verified_student_id()", UUID.class));
                        return stuB.getId().equals(got);
                    } else {
                        UUID got = actorDbContextExecutor.inFacultyWriteTx(detailsFacA, sessionFacA,
                                jdbc -> jdbc.queryForObject("SELECT security_internal.fn_current_verified_faculty_id()", UUID.class));
                        return facA.getId().equals(got);
                    }
                });
            }
            List<Future<Boolean>> results = pool.invokeAll(tasks);
            for (Future<Boolean> future : results) {
                assertThat(future.get()).isTrue();
            }
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void phase1AuthCsrfSessionAndAuditRedactionContinueWorkingOnTriplePoolPostgres() throws Exception {
        saveActiveUser("Student Login", "login.stu@u.edu", UserRole.STUDENT);

        mockMvc.perform(get("/api/v1/auth/me"))
                .andExpect(status().isUnauthorized());

        // Missing CSRF must still be rejected
        mockMvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"login.stu@u.edu\",\"password\":\"SecretPass#2026\"}"))
                .andExpect(status().isForbidden());

        // Valid CSRF login succeeds under PostgreSQL + triple datasource wiring
        mockMvc.perform(post("/api/v1/auth/login")
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"login.stu@u.edu\",\"password\":\"SecretPass#2026\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.email").value("login.stu@u.edu"))
                .andExpect(jsonPath("$.role").value("STUDENT"));

        auditService.recordEvent(
                null,
                AuditAction.DB_SIGNING_KEY_ROTATED,
                "SIGNING_KEY",
                "1",
                Map.of("keySecret", "must-not-leak", "assertion", "v1|secret", "keyVersion", 1),
                "127.0.0.1");

        String storedDetails = primaryJdbcTemplate.queryForObject(
                "SELECT details::text FROM public.audit_logs WHERE action = 'DB_SIGNING_KEY_ROTATED' LIMIT 1",
                String.class);
        assertThat(storedDetails)
                .doesNotContain("must-not-leak")
                .doesNotContain("v1|secret")
                .contains("[REDACTED]");
    }

    private User saveActiveUser(String name, String email, UserRole role) {
        return testSupport.createActiveUser(name, email, "SecretPass#2026", role, false);
    }

    private static void assertRoleIdentity(DataSource ds, String expectedRole) throws Exception {
        try (Connection conn = ds.getConnection();
             Statement st = conn.createStatement();
             ResultSet rs = st.executeQuery("SELECT SESSION_USER::text, CURRENT_USER::text")) {
            assertThat(rs.next()).isTrue();
            assertThat(rs.getString(1)).isEqualTo(expectedRole);
            assertThat(rs.getString(2)).isEqualTo(expectedRole);
        }
    }

    private static void assertCleanPooledConnection(DataSource ds) throws Exception {
        try (Connection conn = ds.getConnection();
             Statement st = conn.createStatement();
             ResultSet rs = st.executeQuery(
                     "SELECT NULLIF(current_setting('app.actor_assertion', true), ''), current_setting('transaction_read_only')")) {
            assertThat(rs.next()).isTrue();
            assertThat(rs.getString(1)).isNull();
            assertThat(rs.getString(2)).isEqualTo("off");
        }
    }

    private int countNonces(UUID userId) throws Exception {
        try (Connection dba = DriverManager.getConnection(
                     postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
             PreparedStatement ps = dba.prepareStatement(
                     "SELECT COUNT(*) FROM security_internal.used_identity_nonces WHERE user_id = ?")) {
            ps.setObject(1, userId);
            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                return rs.getInt(1);
            }
        }
    }
}
