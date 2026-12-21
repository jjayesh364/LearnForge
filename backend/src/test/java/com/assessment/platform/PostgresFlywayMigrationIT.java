package com.assessment.platform;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.assessment.platform.entity.AccountStatus;
import com.assessment.platform.entity.User;
import com.assessment.platform.entity.UserRole;
import com.assessment.platform.repository.UserRepository;
import com.assessment.platform.security.LoginRateLimiter;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.Cookie;
import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import javax.sql.DataSource;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest
@AutoConfigureMockMvc
class PostgresFlywayMigrationIT {

    private static final String MIGRATOR_PASS = "mig_" + UUID.randomUUID().toString().replace("-", "");
    private static final String APP_PASS = "app_" + UUID.randomUUID().toString().replace("-", "");
    private static final String WORKER_PASS = "wrk_" + UUID.randomUUID().toString().replace("-", "");
    private static final String STUDENT_PASS = "stu_" + UUID.randomUUID().toString().replace("-", "");
    private static final String FACULTY_PASS = "fac_" + UUID.randomUUID().toString().replace("-", "");
    private static final byte[] SIGNING_KEY_1_BYTES = "0123456789abcdef0123456789abcdef"
            .getBytes(java.nio.charset.StandardCharsets.UTF_8);
    private static final String SIGNING_KEY_1_B64 =
            java.util.Base64.getEncoder().encodeToString(SIGNING_KEY_1_BYTES);

    @Container
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine")
            .withDatabaseName("assessment_platform")
            .withUsername("postgres")
            .withPassword("pg_" + UUID.randomUUID().toString().replace("-", ""));

    @BeforeAll
    static void provisionCanonicalRolesAndPgcrypto() throws Exception {
        try (Connection dba = DriverManager.getConnection(
                     postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
             Statement st = dba.createStatement()) {
            st.execute("CREATE ROLE assessment_migrator LOGIN NOINHERIT NOSUPERUSER NOCREATEDB NOCREATEROLE NOBYPASSRLS PASSWORD '" + MIGRATOR_PASS + "'");
            st.execute("CREATE ROLE assessment_worker LOGIN NOINHERIT NOSUPERUSER NOCREATEDB NOCREATEROLE NOBYPASSRLS PASSWORD '" + WORKER_PASS + "'");
            st.execute("CREATE ROLE assessment_proc_owner NOLOGIN NOINHERIT NOSUPERUSER NOCREATEDB NOCREATEROLE NOREPLICATION NOBYPASSRLS");
            st.execute("CREATE ROLE assessment_app LOGIN NOINHERIT NOSUPERUSER NOCREATEDB NOCREATEROLE NOBYPASSRLS PASSWORD '" + APP_PASS + "'");
            st.execute("CREATE ROLE assessment_student LOGIN NOINHERIT NOSUPERUSER NOCREATEDB NOCREATEROLE NOBYPASSRLS PASSWORD '" + STUDENT_PASS + "'");
            st.execute("CREATE ROLE assessment_faculty LOGIN NOINHERIT NOSUPERUSER NOCREATEDB NOCREATEROLE NOBYPASSRLS PASSWORD '" + FACULTY_PASS + "'");

            st.execute("REVOKE CREATE ON SCHEMA public FROM PUBLIC");
            st.execute("GRANT USAGE, CREATE ON SCHEMA public TO assessment_migrator");
            st.execute("GRANT USAGE ON SCHEMA public TO assessment_app, assessment_worker, assessment_proc_owner, assessment_student, assessment_faculty");

            st.execute("CREATE SCHEMA security_internal AUTHORIZATION assessment_migrator");
            st.execute("REVOKE ALL ON SCHEMA security_internal FROM PUBLIC");
            st.execute("GRANT USAGE ON SCHEMA security_internal TO assessment_proc_owner, assessment_student, assessment_faculty, assessment_app");
            st.execute("CREATE EXTENSION pgcrypto WITH SCHEMA security_internal");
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
        try (var in = PostgresFlywayMigrationIT.class.getResourceAsStream("/db/dba/post_v3_transfer_proc_ownership.sql")) {
            if (in == null) {
                throw new IllegalStateException("Missing /db/dba/post_v3_transfer_proc_ownership.sql");
            }
            postV3DbaSql = new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
        }
        String postV4DbaSql;
        try (var in = PostgresFlywayMigrationIT.class.getResourceAsStream("/db/dba/post_v4_transfer_proc_ownership.sql")) {
            if (in == null) {
                throw new IllegalStateException("Missing /db/dba/post_v4_transfer_proc_ownership.sql");
            }
            postV4DbaSql = new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
        }
        String postV5DbaSql;
        try (var in = PostgresFlywayMigrationIT.class.getResourceAsStream("/db/dba/post_v5_transfer_proc_ownership.sql")) {
            if (in == null) {
                throw new IllegalStateException("Missing /db/dba/post_v5_transfer_proc_ownership.sql");
            }
            postV5DbaSql = new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
        }
        try (Connection dba = DriverManager.getConnection(
                     postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
             Statement st = dba.createStatement()) {
            st.execute(postV3DbaSql);
            st.execute(postV4DbaSql);
            st.execute(postV5DbaSql);
            try (var ps = dba.prepareStatement(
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
            st.execute("GRANT INSERT ON public.audit_logs TO assessment_worker");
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
        registry.add("spring.flyway.enabled", () -> "false");
    }

    @Autowired
    private DataSource dataSource;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private TestSupport testSupport;

    @Autowired
    private LoginRateLimiter loginRateLimiter;

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @BeforeEach
    void setUp() throws Exception {
        loginRateLimiter.clearAll();
        try (Connection admin = DriverManager.getConnection(
                     postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
             Statement st = admin.createStatement()) {
            st.execute("TRUNCATE public.audit_logs, public.account_locks, public.auth_tokens, public.users, public.spring_session_attributes, public.spring_session CASCADE");
        }
    }

    @Test
    void flywayMigratesAllPhase1TablesAgainstCleanPostgreSQL() throws Exception {
        Set<String> tables = new HashSet<>();
        try (Connection conn = dataSource.getConnection()) {
            DatabaseMetaData meta = conn.getMetaData();
            try (ResultSet rs = meta.getTables(null, "public", "%", new String[]{"TABLE"})) {
                while (rs.next()) {
                    tables.add(rs.getString("TABLE_NAME").toLowerCase());
                }
            }
        }
        assertThat(tables).contains(
                "users",
                "auth_tokens",
                "account_locks",
                "audit_logs",
                "spring_session",
                "spring_session_attributes",
                "flyway_schema_history",
                "coding_problems",
                "coding_test_cases",
                "coding_submissions",
                "execution_jobs",
                "coding_test_case_results",
                "courses",
                "course_edit_permissions",
                "course_versions",
                "chapters",
                "lessons",
                "learning_materials",
                "assessments",
                "assessment_questions",
                "question_options",
                "course_offerings",
                "course_offering_versions",
                "course_offering_faculty",
                "student_groups",
                "student_group_members",
                "course_offering_group_mappings",
                "course_offering_enrollments",
                "course_offering_enrollment_sources",
                "course_offering_transfers",
                "chapter_deadlines",
                "chapter_deadline_history",
                "student_chapter_unlocks",
                "assessment_attempts",
                "attempt_answers",
                "assessment_attempt_adjustments",
                "course_import_jobs",
                "course_import_errors",
                "ai_generation_jobs",
                "ai_generation_proposals",
                "ai_proposal_review_history");
    }

    @Test
    void searchUsersAndAdminUsersEndpointHandleNullAndFilteredSearchOnPostgreSQL() throws Exception {
        User admin = testSupport.createActiveUser(
                "Platform Admin", "admin@localhost", "AdminPassSecret#2026", UserRole.ADMIN, false);
        testSupport.createActiveUser(
                "Alice Student", "alice@university.edu", "StudentPass#2026", UserRole.STUDENT, false);
        userRepository.save(new User(
                UUID.randomUUID(),
                "Prof. 100% Faculty",
                "bob@university.edu",
                null,
                UserRole.FACULTY,
                AccountStatus.INVITED,
                true));

        PageRequest pageable = PageRequest.of(0, 20, Sort.by(Sort.Direction.DESC, "createdAt"));

        // Exact failure case from production PostgreSQL: null role, null status, null search
        Page<User> allUsers = userRepository.searchUsers(null, null, null, pageable);
        assertThat(allUsers.getTotalElements()).isEqualTo(3);

        // Role + status filter without search
        Page<User> activeStudents = userRepository.searchUsers(
                UserRole.STUDENT, AccountStatus.ACTIVE, null, pageable);
        assertThat(activeStudents.getContent())
                .extracting(User::getEmail)
                .containsExactly("alice@university.edu");

        // Case-insensitive search by name and email + escaped LIKE literal
        assertThat(userRepository.searchUsers(null, null, "ALICE", pageable).getContent())
                .extracting(User::getEmail)
                .containsExactly("alice@university.edu");
        assertThat(userRepository.searchUsers(null, null, "BOB@UNIVERSITY.EDU", pageable).getContent())
                .extracting(User::getEmail)
                .containsExactly("bob@university.edu");
        assertThat(userRepository.searchUsers(UserRole.FACULTY, AccountStatus.INVITED, "100%", pageable).getContent())
                .extracting(User::getEmail)
                .containsExactly("bob@university.edu");

        // End-to-end HTTP call to /api/v1/admin/users backed by PostgreSQL 16
        MvcResult loginResult = mockMvc.perform(post("/api/v1/auth/login")
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "email", admin.getEmail(),
                                "password", "AdminPassSecret#2026"))))
                .andExpect(status().isOk())
                .andReturn();

        Cookie adminSession = loginResult.getResponse().getCookie("ASSESSMENT_SESSION");
        assertThat(adminSession).isNotNull();

        mockMvc.perform(get("/api/v1/admin/users").cookie(adminSession))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(3))
                .andExpect(jsonPath("$.items[0].passwordHash").doesNotExist());

        mockMvc.perform(get("/api/v1/admin/users")
                        .cookie(adminSession)
                        .param("role", "STUDENT")
                        .param("status", "ACTIVE")
                        .param("search", "alice"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(1))
                .andExpect(jsonPath("$.items[0].email").value("alice@university.edu"));
    }
}
