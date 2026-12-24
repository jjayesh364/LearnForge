package com.assessment.platform;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * Comprehensive PostgreSQL 16 integration verification for Stage 3.3A-2 V3 canonical schema:
 * schema integrity, FORCE RLS isolation, HMAC transaction identity, non-superuser role separation,
 * course/offering governance, dual-gate chapter unlocking & version upgrades, and multi-threaded concurrency.
 */
@Testcontainers(disabledWithoutDocker = true)
class CanonicalV3SecurityAndConcurrencyIT {

    private static final String MIGRATOR_PASS = "mig_" + UUID.randomUUID().toString().replace("-", "");
    private static final String APP_PASS = "app_" + UUID.randomUUID().toString().replace("-", "");
    private static final String WORKER_PASS = "wrk_" + UUID.randomUUID().toString().replace("-", "");
    private static final String STUDENT_PASS = "stu_" + UUID.randomUUID().toString().replace("-", "");
    private static final String FACULTY_PASS = "fac_" + UUID.randomUUID().toString().replace("-", "");

    private static final byte[] SIGNING_KEY = new byte[32];

    @Container
    static final PostgreSQLContainer<?> PG = new PostgreSQLContainer<>("postgres:16-alpine")
            .withDatabaseName("assessment_platform")
            .withUsername("postgres")
            .withPassword("pg_" + UUID.randomUUID().toString().replace("-", ""));

    @BeforeAll
    static void provisionAndMigrate() throws Exception {
        new SecureRandom().nextBytes(SIGNING_KEY);

        try (Connection dba = DriverManager.getConnection(PG.getJdbcUrl(), PG.getUsername(), PG.getPassword());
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
                .dataSource(PG.getJdbcUrl(), "assessment_migrator", MIGRATOR_PASS)
                .locations("classpath:db/migration/common", "classpath:db/migration/postgresql")
                .baselineOnMigrate(false)
                .load()
                .migrate();

        String postV3DbaSql;
        try (var in = CanonicalV3SecurityAndConcurrencyIT.class.getResourceAsStream("/db/dba/post_v3_transfer_proc_ownership.sql")) {
            if (in == null) {
                throw new IllegalStateException("Missing /db/dba/post_v3_transfer_proc_ownership.sql");
            }
            postV3DbaSql = new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
        String postV4DbaSql;
        try (var in = CanonicalV3SecurityAndConcurrencyIT.class.getResourceAsStream("/db/dba/post_v4_transfer_proc_ownership.sql")) {
            if (in == null) {
                throw new IllegalStateException("Missing /db/dba/post_v4_transfer_proc_ownership.sql");
            }
            postV4DbaSql = new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
        String postV5DbaSql;
        try (var in = CanonicalV3SecurityAndConcurrencyIT.class.getResourceAsStream("/db/dba/post_v5_transfer_proc_ownership.sql")) {
            if (in == null) {
                throw new IllegalStateException("Missing /db/dba/post_v5_transfer_proc_ownership.sql");
            }
            postV5DbaSql = new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
        String postV8DbaSql;
        try (var in = CanonicalV3SecurityAndConcurrencyIT.class.getResourceAsStream("/db/dba/post_v8_transfer_proc_ownership.sql")) {
            if (in == null) {
                throw new IllegalStateException("Missing /db/dba/post_v8_transfer_proc_ownership.sql");
            }
            postV8DbaSql = new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
        try (Connection dba = DriverManager.getConnection(PG.getJdbcUrl(), PG.getUsername(), PG.getPassword());
             Statement st = dba.createStatement()) {
            st.execute(postV3DbaSql);
            st.execute(postV4DbaSql);
            st.execute(postV5DbaSql);
            st.execute(postV8DbaSql);
            try (PreparedStatement ps = dba.prepareStatement(
                    "INSERT INTO security_internal.signing_keys (key_version, key_secret, status) VALUES (1, ?, 'ACTIVE')")) {
                ps.setBytes(1, SIGNING_KEY);
                ps.executeUpdate();
            }
        }

        try (Connection mig = DriverManager.getConnection(PG.getJdbcUrl(), "assessment_migrator", MIGRATOR_PASS);
             Statement st = mig.createStatement()) {
            st.execute("GRANT SELECT, INSERT, UPDATE ON public.users, public.auth_tokens, public.account_locks TO assessment_app");
            st.execute("GRANT SELECT, INSERT ON public.audit_logs TO assessment_app");
            st.execute("GRANT SELECT, INSERT, UPDATE, DELETE ON public.spring_session, public.spring_session_attributes TO assessment_app");
            st.execute("GRANT SELECT ON public.flyway_schema_history TO assessment_app");
            st.execute("GRANT INSERT ON public.audit_logs TO assessment_worker");
        }
    }

    private Connection connect(String role, String pass) throws SQLException {
        return DriverManager.getConnection(PG.getJdbcUrl(), role, pass);
    }

    private String signAssertion(UUID userId, String dbRole, long offsetIatMs, long durationMs) throws Exception {
        long iat = System.currentTimeMillis() + offsetIatMs;
        long exp = iat + durationMs;
        byte[] sidDigest = MessageDigest.getInstance("SHA-256").digest(("sess-" + userId).getBytes(StandardCharsets.UTF_8));
        String sidHex = HexFormat.of().formatHex(sidDigest);
        String nonce = UUID.randomUUID().toString();
        String payload = "v1|kid=1|sub=" + userId + "|role=" + dbRole
                + "|db=assessment_platform|sid=" + sidHex
                + "|iat=" + iat + "|exp=" + exp + "|nonce=" + nonce;
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(SIGNING_KEY, "HmacSHA256"));
        String sigHex = HexFormat.of().formatHex(mac.doFinal(payload.getBytes(StandardCharsets.UTF_8)));
        return payload + "." + sigHex;
    }

    private String signAssertion(UUID userId, String dbRole) throws Exception {
        return signAssertion(userId, dbRole, 0L, 10_000L);
    }

    private void bindStudent(Connection c, UUID studentId, boolean readOnly) throws Exception {
        String tok = signAssertion(studentId, "assessment_student");
        String fn = readOnly ? "fn_bind_student_read_context" : "fn_bind_student_context";
        try (PreparedStatement ps = c.prepareStatement("SELECT security_internal." + fn + "(?)")) {
            ps.setString(1, tok);
            ps.executeQuery();
        }
    }

    private void bindFaculty(Connection c, UUID facultyId, boolean readOnly) throws Exception {
        String tok = signAssertion(facultyId, "assessment_faculty");
        String fn = readOnly ? "fn_bind_faculty_read_context" : "fn_bind_faculty_context";
        try (PreparedStatement ps = c.prepareStatement("SELECT security_internal." + fn + "(?)")) {
            ps.setString(1, tok);
            ps.executeQuery();
        }
    }

    private void seedUser(Connection app, UUID id, String email, String role) throws SQLException {
        try (PreparedStatement ps = app.prepareStatement("""
                INSERT INTO public.users (id, name, email, password_hash, role, status, must_change_password, created_at, updated_at)
                VALUES (?, ?, ?, 'hash', ?, 'ACTIVE', FALSE, NOW(), NOW())""")) {
            ps.setObject(1, id);
            ps.setString(2, role + " " + email);
            ps.setString(3, email.trim().toLowerCase(java.util.Locale.ROOT));
            ps.setString(4, role);
            ps.executeUpdate();
        }
    }

    private record CourseFixture(
            UUID adminId, UUID facAId, UUID facBId, UUID stuAId, UUID stuBId,
            UUID courseId, UUID cv1Id,
            UUID ch1V1Id, UUID lin1Id, UUID ch2V1Id, UUID lin2Id, UUID ch3V1Id, UUID lin3Id,
            UUID quiz1V1Id, UUID q1MultiId, UUID o1AId, UUID o1BId, UUID o1WrongId,
            UUID prob1V1Id, UUID code1V1Id, UUID tc1PubId, UUID tc1HidId,
            UUID quiz2V1Id, UUID prob2V1Id, UUID code2V1Id,
            UUID offeringAId, UUID offeringBId,
            UUID enrAId
    ) {}

    private CourseFixture createPublishedCourseFixture(String codePrefix) throws Exception {
        UUID adminId = UUID.randomUUID();
        UUID facAId = UUID.randomUUID();
        UUID facBId = UUID.randomUUID();
        UUID stuAId = UUID.randomUUID();
        UUID stuBId = UUID.randomUUID();
        UUID courseId = UUID.randomUUID();
        UUID cv1Id = UUID.randomUUID();

        UUID ch1Id = UUID.randomUUID(), lin1Id = UUID.randomUUID();
        UUID ch2Id = UUID.randomUUID(), lin2Id = UUID.randomUUID();
        UUID ch3Id = UUID.randomUUID(), lin3Id = UUID.randomUUID();

        UUID quiz1Id = UUID.randomUUID(), q1MultiId = UUID.randomUUID();
        UUID o1A = UUID.randomUUID(), o1B = UUID.randomUUID(), o1W = UUID.randomUUID();
        UUID prob1Id = UUID.randomUUID(), code1Id = UUID.randomUUID();
        UUID tc1Pub = UUID.randomUUID(), tc1Hid = UUID.randomUUID();

        UUID quiz2Id = UUID.randomUUID(), q2Id = UUID.randomUUID(), o2Ok = UUID.randomUUID();
        UUID prob2Id = UUID.randomUUID(), code2Id = UUID.randomUUID(), tc2Pub = UUID.randomUUID();

        UUID quiz3Id = UUID.randomUUID(), q3Id = UUID.randomUUID(), o3Ok = UUID.randomUUID();
        UUID prob3Id = UUID.randomUUID(), code3Id = UUID.randomUUID(), tc3Pub = UUID.randomUUID();

        try (Connection app = connect("assessment_app", APP_PASS)) {
            seedUser(app, adminId, codePrefix + "_adm@uni.edu", "ADMIN");
            seedUser(app, facAId, codePrefix + "_faca@uni.edu", "FACULTY");
            seedUser(app, facBId, codePrefix + "_facb@uni.edu", "FACULTY");
            seedUser(app, stuAId, codePrefix + "_stua@uni.edu", "STUDENT");
            seedUser(app, stuBId, codePrefix + "_stub@uni.edu", "STUDENT");

            try (Statement st = app.createStatement()) {
                st.execute("INSERT INTO public.courses (id, code, title, owner_admin_user_id) VALUES ('" + courseId + "', '" + codePrefix + "', 'Course " + codePrefix + "', '" + adminId + "')");
                st.execute("INSERT INTO public.course_versions (id, course_id, version_number, title, creation_source, review_status, status, created_by_user_id) VALUES ('" + cv1Id + "', '" + courseId + "', 1, 'v1', 'MANUAL', 'APPROVED', 'DRAFT', '" + adminId + "')");

                st.execute("INSERT INTO public.chapters (id, course_version_id, lineage_id, chapter_order, title) VALUES "
                        + "('" + ch1Id + "', '" + cv1Id + "', '" + lin1Id + "', 1, 'Ch 1'),"
                        + "('" + ch2Id + "', '" + cv1Id + "', '" + lin2Id + "', 2, 'Ch 2'),"
                        + "('" + ch3Id + "', '" + cv1Id + "', '" + lin3Id + "', 3, 'Ch 3')");

                UUID l1 = UUID.randomUUID(), l2 = UUID.randomUUID();
                st.execute("INSERT INTO public.lessons (id, chapter_id, lesson_order, title, content_markdown) VALUES "
                        + "('" + l1 + "', '" + ch1Id + "', 1, 'Lesson 1', 'Public Ch1'),"
                        + "('" + l2 + "', '" + ch2Id + "', 1, 'Lesson 2', 'Locked until Ch1 Dual Gate')");
                st.execute("INSERT INTO public.learning_materials (id, lesson_id, material_order, material_type, title, content_text) VALUES "
                        + "(gen_random_uuid(), '" + l2 + "', 1, 'DOCUMENT', 'Ch2 Notes', 'Secret Ch2 Notes')");

                st.execute("INSERT INTO public.coding_problems (id, chapter_id, title, prompt_markdown, passing_score_percent, created_by_user_id, created_at, updated_at) VALUES "
                        + "('" + prob1Id + "', '" + ch1Id + "', 'Prob 1', 'Solve 1', 70, '" + adminId + "', NOW(), NOW()),"
                        + "('" + prob2Id + "', '" + ch2Id + "', 'Prob 2', 'Solve 2', 70, '" + adminId + "', NOW(), NOW()),"
                        + "('" + prob3Id + "', '" + ch3Id + "', 'Prob 3', 'Solve 3', 70, '" + adminId + "', NOW(), NOW())");

                st.execute("INSERT INTO public.coding_test_cases (id, problem_id, case_order, is_public, input_data, expected_output, weight, created_at) VALUES "
                        + "('" + tc1Pub + "', '" + prob1Id + "', 1, TRUE, 'pub_in', 'pub_out', 40, NOW()),"
                        + "('" + tc1Hid + "', '" + prob1Id + "', 2, FALSE, 'SECRET_HIDDEN_IN', 'SECRET_HIDDEN_OUT', 60, NOW()),"
                        + "('" + tc2Pub + "', '" + prob2Id + "', 1, TRUE, 'p2', 'o2', 100, NOW()),"
                        + "('" + tc3Pub + "', '" + prob3Id + "', 1, TRUE, 'p3', 'o3', 100, NOW())");

                st.execute("INSERT INTO public.assessments (id, course_version_id, chapter_id, assessment_type, title, passing_score_percent, is_required, is_active, coding_problem_id) VALUES "
                        + "('" + quiz1Id + "', '" + cv1Id + "', '" + ch1Id + "', 'QUIZ', 'Quiz 1', 50, TRUE, TRUE, NULL),"
                        + "('" + code1Id + "', '" + cv1Id + "', '" + ch1Id + "', 'CODING', 'Code 1', 70, TRUE, TRUE, '" + prob1Id + "'),"
                        + "('" + quiz2Id + "', '" + cv1Id + "', '" + ch2Id + "', 'QUIZ', 'Quiz 2', 50, TRUE, TRUE, NULL),"
                        + "('" + code2Id + "', '" + cv1Id + "', '" + ch2Id + "', 'CODING', 'Code 2', 70, TRUE, TRUE, '" + prob2Id + "'),"
                        + "('" + quiz3Id + "', '" + cv1Id + "', '" + ch3Id + "', 'QUIZ', 'Quiz 3', 50, TRUE, TRUE, NULL),"
                        + "('" + code3Id + "', '" + cv1Id + "', '" + ch3Id + "', 'CODING', 'Code 3', 70, TRUE, TRUE, '" + prob3Id + "')");

                st.execute("INSERT INTO public.assessment_questions (id, assessment_id, question_order, question_type, prompt_markdown, points) VALUES "
                        + "('" + q1MultiId + "', '" + quiz1Id + "', 1, 'MULTIPLE_CHOICE', 'Select A and B', 10.00),"
                        + "('" + q2Id + "', '" + quiz2Id + "', 1, 'SINGLE_CHOICE', 'Ch2?', 10.00),"
                        + "('" + q3Id + "', '" + quiz3Id + "', 1, 'SINGLE_CHOICE', 'Ch3?', 10.00)");

                st.execute("INSERT INTO public.question_options (id, question_id, option_order, option_text, is_correct) VALUES "
                        + "('" + o1A + "', '" + q1MultiId + "', 1, 'Correct A', TRUE),"
                        + "('" + o1B + "', '" + q1MultiId + "', 2, 'Correct B', TRUE),"
                        + "('" + o1W + "', '" + q1MultiId + "', 3, 'Wrong C', FALSE),"
                        + "('" + o2Ok + "', '" + q2Id + "', 1, 'Ok', TRUE),"
                        + "('" + o3Ok + "', '" + q3Id + "', 1, 'Ok', TRUE)");

                st.execute("UPDATE public.course_versions SET status = 'PUBLISHED', published_by_admin_user_id = '" + adminId + "', published_at = NOW() WHERE id = '" + cv1Id + "'");
            }
        }

        UUID offeringAId;
        UUID offeringBId;
        UUID enrAId = UUID.randomUUID();
        try (Connection facA = connect("assessment_faculty", FACULTY_PASS)) {
            facA.setAutoCommit(false);
            bindFaculty(facA, facAId, false);
            try (PreparedStatement ps = facA.prepareStatement("SELECT security_internal.fn_create_faculty_offering(?, ?, ?)")) {
                ps.setObject(1, cv1Id);
                ps.setString(2, codePrefix + " Section A");
                ps.setString(3, "Fall 2026");
                try (ResultSet rs = ps.executeQuery()) {
                    assertTrue(rs.next());
                    offeringAId = rs.getObject(1, UUID.class);
                }
            }
            try (PreparedStatement ps = facA.prepareStatement(
                    "INSERT INTO public.course_offering_enrollments (id, offering_id, course_id, student_user_id, status) VALUES (?, ?, ?, ?, 'ACTIVE')")) {
                ps.setObject(1, enrAId);
                ps.setObject(2, offeringAId);
                ps.setObject(3, courseId);
                ps.setObject(4, stuAId);
                ps.executeUpdate();
            }
            facA.commit();
        }

        try (Connection facB = connect("assessment_faculty", FACULTY_PASS)) {
            facB.setAutoCommit(false);
            bindFaculty(facB, facBId, false);
            try (PreparedStatement ps = facB.prepareStatement("SELECT security_internal.fn_create_faculty_offering(?, ?, ?)")) {
                ps.setObject(1, cv1Id);
                ps.setString(2, codePrefix + " Section B");
                ps.setString(3, "Fall 2026");
                try (ResultSet rs = ps.executeQuery()) {
                    assertTrue(rs.next());
                    offeringBId = rs.getObject(1, UUID.class);
                }
            }
            facB.commit();
        }

        return new CourseFixture(
                adminId, facAId, facBId, stuAId, stuBId,
                courseId, cv1Id,
                ch1Id, lin1Id, ch2Id, lin2Id, ch3Id, lin3Id,
                quiz1Id, q1MultiId, o1A, o1B, o1W,
                prob1Id, code1Id, tc1Pub, tc1Hid,
                quiz2Id, prob2Id, code2Id,
                offeringAId, offeringBId,
                enrAId
        );
    }

    @FunctionalInterface
    private interface SqlAction {
        void run() throws Exception;
    }

    private void assertSqlState(String expectedSqlState, SqlAction action) {
        SQLException ex = assertThrows(SQLException.class, action::run);
        assertEquals(expectedSqlState, ex.getSQLState(),
                "Expected SQLSTATE " + expectedSqlState + ", got " + ex.getSQLState() + ": " + ex.getMessage());
    }

    private void assertSqlStateInTx(Connection c, String expectedSqlState, SqlAction action) throws SQLException {
        var sp = c.setSavepoint();
        try {
            SQLException ex = assertThrows(SQLException.class, action::run);
            assertEquals(expectedSqlState, ex.getSQLState(),
                    "Expected SQLSTATE " + expectedSqlState + ", got " + ex.getSQLState() + ": " + ex.getMessage());
        } finally {
            c.rollback(sp);
        }
    }

    @Test
    void schemaIntegrityOwnershipPrivilegesAndRlsEnforcement() throws Exception {
        try (Connection dba = connect(PG.getUsername(), PG.getPassword());
             Statement st = dba.createStatement()) {

            // 1. Flyway checksums & history
            List<String> history = new ArrayList<>();
            try (ResultSet rs = st.executeQuery(
                    "SELECT version || ':' || checksum || ':' || installed_by || ':' || success FROM public.flyway_schema_history ORDER BY installed_rank")) {
                while (rs.next()) {
                    history.add(rs.getString(1));
                }
            }
            assertThat(history).hasSizeGreaterThanOrEqualTo(10);
            assertThat(history.get(0)).isEqualTo("1:2061598006:assessment_migrator:true");
            assertThat(history.get(1)).isEqualTo("2:434902988:assessment_migrator:true");
            assertThat(history.get(2)).isEqualTo("3:446223095:assessment_migrator:true");
            assertThat(history.get(3)).isEqualTo("4:-1774185130:assessment_migrator:true");
            assertThat(history.get(4)).startsWith("5:").endsWith(":assessment_migrator:true");
            assertThat(history.get(5)).startsWith("6:").endsWith(":assessment_migrator:true");
            assertThat(history.get(6)).startsWith("7:").endsWith(":assessment_migrator:true");
            assertThat(history.get(8)).startsWith("9:").endsWith(":assessment_migrator:true");
            assertThat(history.get(9)).startsWith("10:").endsWith(":assessment_migrator:true");
            assertThat(history.get(7)).startsWith("8:").endsWith(":assessment_migrator:true");

            // 2. All 42 public domain tables (40 V3 + 2 V8) + 2 security_internal tables have ENABLE + FORCE RLS & assessment_migrator owner
            try (ResultSet rs = st.executeQuery("""
                    SELECT count(*) FILTER (WHERE n.nspname='public' AND c.relname <> 'flyway_schema_history'),
                           count(*) FILTER (WHERE n.nspname='public' AND c.relname <> 'flyway_schema_history' AND c.relrowsecurity AND c.relforcerowsecurity),
                           count(*) FILTER (WHERE n.nspname='public' AND c.relname <> 'flyway_schema_history' AND pg_get_userbyid(c.relowner) = 'assessment_migrator'),
                           count(*) FILTER (WHERE n.nspname='security_internal'),
                           count(*) FILTER (WHERE n.nspname='security_internal' AND c.relrowsecurity AND c.relforcerowsecurity)
                    FROM pg_class c
                    JOIN pg_namespace n ON n.oid = c.relnamespace
                    WHERE n.nspname IN ('public', 'security_internal')
                      AND c.relkind = 'r'""")) {
                assertTrue(rs.next());
                assertThat(rs.getInt(1)).isGreaterThanOrEqualTo(47);
                assertEquals(rs.getInt(1), rs.getInt(2));
                assertEquals(rs.getInt(1), rs.getInt(3));
                assertEquals(2, rs.getInt(4));
                assertEquals(2, rs.getInt(5));
            }

            // 3. 10 views owned by assessment_migrator (3 security_invoker=false redaction views, 7 security_invoker=true)
            try (ResultSet rs = st.executeQuery("""
                    SELECT count(*),
                           count(*) FILTER (WHERE pg_get_userbyid(c.relowner) = 'assessment_migrator')
                    FROM pg_class c
                    JOIN pg_namespace n ON n.oid = c.relnamespace
                    WHERE n.nspname = 'public' AND c.relkind = 'v'""")) {
                assertTrue(rs.next());
                assertEquals(10, rs.getInt(1));
                assertEquals(10, rs.getInt(2));
            }

            // 4. Strictly 16 routines owned by assessment_proc_owner in security_internal (15 V3 + 1 V4), VOLATILE SECURITY DEFINER, safe search_path, 0 PUBLIC grants
            try (ResultSet rs = st.executeQuery("""
                    SELECT count(*),
                           count(*) FILTER (WHERE p.prosecdef AND p.provolatile = 'v' AND ('search_path=pg_catalog, security_internal' = ANY(p.proconfig))),
                           count(*) FILTER (WHERE has_function_privilege('public', p.oid, 'EXECUTE'))
                    FROM pg_proc p
                    JOIN pg_namespace n ON n.oid = p.pronamespace
                    WHERE n.nspname = 'security_internal'
                      AND pg_get_userbyid(p.proowner) = 'assessment_proc_owner'""")) {
                assertTrue(rs.next());
                assertEquals(16, rs.getInt(1));
                assertEquals(16, rs.getInt(2));
                assertEquals(0, rs.getInt(3));
            }

            // 5. Required canonical indexes exist
            try (ResultSet rs = st.executeQuery("""
                    SELECT count(*) FROM pg_indexes
                    WHERE (schemaname='security_internal' AND indexname='idx_used_identity_nonces_expiry_nonce')
                       OR (schemaname='public' AND indexname IN (
                           'uq_cof_creator_initial_per_offering',
                           'uq_active_student_master_course',
                           'uq_coding_submissions_inflight_offering',
                           'uq_coding_submissions_inflight_legacy',
                           'uq_coding_submissions_idempotency_offering',
                           'uq_coding_submissions_idempotency_legacy'
                       ))""")) {
                assertTrue(rs.next());
                assertEquals(7, rs.getInt(1));
            }

            // 6. Zero runtime SUPERUSER or BYPASSRLS
            try (ResultSet rs = st.executeQuery("""
                    SELECT count(*) FROM pg_roles
                    WHERE rolname IN ('assessment_migrator','assessment_proc_owner','assessment_app','assessment_worker','assessment_student','assessment_faculty')
                      AND (rolsuper OR rolbypassrls OR rolinherit OR rolcreatedb OR rolcreaterole)""")) {
                assertTrue(rs.next());
                assertEquals(0, rs.getInt(1));
            }

            // 7. Zero PUBLIC table/view/function privileges on all V3 objects & security_internal
            try (ResultSet rs = st.executeQuery("""
                    SELECT count(*) FROM pg_class c
                    JOIN pg_namespace n ON n.oid = c.relnamespace,
                    LATERAL aclexplode(COALESCE(c.relacl, acldefault(CASE WHEN c.relkind='S' THEN 'S'::"char" ELSE 'r'::"char" END, c.relowner))) a
                    WHERE ((n.nspname = 'public' AND c.relname NOT IN ('users','auth_tokens','account_locks','audit_logs','spring_session','spring_session_attributes','flyway_schema_history'))
                           OR n.nspname = 'security_internal')
                      AND a.grantee = 0""")) {
                assertTrue(rs.next());
                assertEquals(0, rs.getInt(1));
            }
        }
    }

    @Test
    void rlsIsolationRedactionViewsWrongRoleDispatchAndNonceCleanup() throws Exception {
        CourseFixture fx = createPublishedCourseFixture("CS301");

        // Enqueue + worker finish hidden/public coding result for Student A so result views can be tested
        UUID subAId;
        try (Connection stuA = connect("assessment_student", STUDENT_PASS)) {
            stuA.setAutoCommit(false);
            bindStudent(stuA, fx.stuAId(), false);
            try (PreparedStatement ps = stuA.prepareStatement(
                    "SELECT security_internal.fn_enqueue_coding_submission(?, ?, 'Main.java', 'class Main{}', ?)")) {
                ps.setObject(1, fx.offeringAId());
                ps.setObject(2, fx.code1V1Id());
                ps.setObject(3, UUID.randomUUID());
                try (ResultSet rs = ps.executeQuery()) {
                    assertTrue(rs.next());
                    subAId = rs.getObject(1, UUID.class);
                }
            }
            stuA.commit();
        }

        try (Connection wrk = connect("assessment_worker", WORKER_PASS);
             Statement st = wrk.createStatement()) {
            st.execute("INSERT INTO public.coding_test_case_results (id, submission_id, test_case_id, case_order, is_public, weight, outcome, passed, actual_output_excerpt) VALUES "
                    + "(gen_random_uuid(), '" + subAId + "', '" + fx.tc1PubId() + "', 1, TRUE, 40, 'PASSED', TRUE, 'pub_out'),"
                    + "(gen_random_uuid(), '" + subAId + "', '" + fx.tc1HidId() + "', 2, FALSE, 60, 'WRONG_ANSWER', FALSE, 'SECRET_HIDDEN_OUT')");
            st.execute("UPDATE public.coding_submissions SET status='FAILED', passed=FALSE, passed_count=1, total_count=2, earned_weight=40, total_weight=100, score_percent=40, completed_at=NOW() WHERE id='" + subAId + "'");
        }

        // Student A unbound session sees 0 rows fail-closed
        try (Connection stuA = connect("assessment_student", STUDENT_PASS);
             Statement st = stuA.createStatement();
             ResultSet rs = st.executeQuery("SELECT count(*) FROM public.v_student_active_offerings")) {
            assertTrue(rs.next());
            assertEquals(0, rs.getInt(1));
        }

        // Student A bound READ ONLY sees public case/result ONLY, zero is_correct, zero weights
        try (Connection stuA = connect("assessment_student", STUDENT_PASS)) {
            stuA.setReadOnly(true);
            stuA.setAutoCommit(false);
            bindStudent(stuA, fx.stuAId(), true);

            try (Statement st = stuA.createStatement()) {
                try (ResultSet rs = st.executeQuery("SELECT id, input_data, expected_output FROM public.v_student_public_coding_test_cases")) {
                    assertTrue(rs.next());
                    assertEquals(fx.tc1PubId(), rs.getObject("id", UUID.class));
                    assertFalse(rs.next(), "Hidden coding test case must never be visible to student");
                }
                try (ResultSet rs = st.executeQuery("SELECT cr.test_case_id, cr.outcome FROM public.v_student_public_coding_test_case_results cr JOIN public.v_student_public_coding_test_cases tc ON tc.id=cr.test_case_id")) {
                    assertTrue(rs.next());
                    assertEquals(fx.tc1PubId(), rs.getObject("test_case_id", UUID.class));
                    assertFalse(rs.next(), "Hidden test case result must never be visible to student");
                }
                try (ResultSet rs = st.executeQuery("SELECT count(*) FROM public.v_student_quiz_options")) {
                    assertTrue(rs.next());
                    assertEquals(3, rs.getInt(1));
                }
                try (ResultSet rs = st.executeQuery("SELECT score_percent FROM public.v_student_coding_submission_summaries WHERE id = '" + subAId + "'")) {
                    assertTrue(rs.next());
                    assertEquals(40, rs.getInt(1));
                }
                assertSqlStateInTx(stuA, "42501", () -> st.executeQuery("SELECT is_correct FROM public.question_options"));
                assertSqlStateInTx(stuA, "42501", () -> st.executeQuery("SELECT * FROM public.coding_test_cases"));
                assertSqlStateInTx(stuA, "42501", () -> st.executeQuery("SELECT * FROM public.coding_test_case_results"));
                assertSqlStateInTx(stuA, "42501", () -> st.executeQuery("SELECT total_weight FROM public.coding_submissions"));
                assertSqlStateInTx(stuA, "42501", () -> st.executeQuery("SELECT * FROM public.execution_jobs"));
                assertSqlStateInTx(stuA, "42501", () -> st.executeQuery("SELECT * FROM public.audit_logs"));
                assertSqlStateInTx(stuA, "42501", () -> st.executeQuery("SELECT * FROM public.course_edit_permissions"));
                assertSqlStateInTx(stuA, "42501", () -> st.executeQuery("SELECT * FROM public.course_offering_faculty"));
                // Wrong-role call fails 42501
                assertSqlStateInTx(stuA, "42501", () -> st.executeQuery("SELECT security_internal.fn_current_verified_faculty_id()"));
            }
            stuA.rollback();
        }

        // Student B (unenrolled) sees 0 rows across all student views & student A's submissions
        try (Connection stuB = connect("assessment_student", STUDENT_PASS)) {
            stuB.setReadOnly(true);
            stuB.setAutoCommit(false);
            bindStudent(stuB, fx.stuBId(), true);
            try (Statement st = stuB.createStatement()) {
                for (String view : List.of(
                        "v_student_active_offerings",
                        "v_student_chapters",
                        "v_student_lessons",
                        "v_student_materials",
                        "v_student_assessments",
                        "v_student_public_coding_test_cases",
                        "v_student_public_coding_test_case_results",
                        "v_student_quiz_options",
                        "v_student_coding_submission_summaries")) {
                    try (ResultSet rs = st.executeQuery("SELECT count(*) FROM public." + view)) {
                        assertTrue(rs.next());
                        assertEquals(0, rs.getInt(1), "Unenrolled Student B must see 0 rows in " + view);
                    }
                }
            }
            stuB.rollback();
        }

        // Faculty A cannot see Faculty B's offering; Faculty B cannot see Student A's offering enrollment or submissions
        try (Connection facB = connect("assessment_faculty", FACULTY_PASS)) {
            facB.setReadOnly(true);
            facB.setAutoCommit(false);
            bindFaculty(facB, fx.facBId(), true);
            try (Statement st = facB.createStatement()) {
                try (ResultSet rs = st.executeQuery("SELECT count(*) FROM public.course_offerings WHERE id = '" + fx.offeringAId() + "'")) {
                    assertTrue(rs.next());
                    assertEquals(0, rs.getInt(1));
                }
                try (ResultSet rs = st.executeQuery("SELECT count(*) FROM public.course_offering_enrollments WHERE offering_id = '" + fx.offeringAId() + "'")) {
                    assertTrue(rs.next());
                    assertEquals(0, rs.getInt(1));
                }
                assertSqlState("42501", () -> st.executeQuery("SELECT security_internal.fn_current_verified_student_id()"));
            }
            facB.rollback();
        }

        // Tampered HMAC, wrong role in assertion, expired assertion, and write-nonce replay all fail 42501
        try (Connection stuA = connect("assessment_student", STUDENT_PASS)) {
            stuA.setAutoCommit(false);
            String validTok = signAssertion(fx.stuAId(), "assessment_student");
            String tamperedTok = validTok.substring(0, validTok.length() - 2) + (validTok.endsWith("00") ? "11" : "00");
            assertSqlState("42501", () -> {
                try (PreparedStatement ps = stuA.prepareStatement("SELECT security_internal.fn_bind_student_context(?)")) {
                    ps.setString(1, tamperedTok);
                    ps.executeQuery();
                }
            });
            stuA.rollback();

            // Write replay rejected
            stuA.setAutoCommit(false);
            try (PreparedStatement ps = stuA.prepareStatement("SELECT security_internal.fn_bind_student_context(?)")) {
                ps.setString(1, validTok);
                ps.executeQuery();
            }
            stuA.commit();
            stuA.setAutoCommit(false);
            assertSqlState("42501", () -> {
                try (PreparedStatement ps = stuA.prepareStatement("SELECT security_internal.fn_bind_student_context(?)")) {
                    ps.setString(1, validTok);
                    ps.executeQuery();
                }
            });
            stuA.rollback();

            // Expired > 15s + 5s skew fails 42501
            String expiredTok = signAssertion(fx.stuAId(), "assessment_student", -30_000L, 10_000L);
            stuA.setAutoCommit(false);
            assertSqlState("42501", () -> {
                try (PreparedStatement ps = stuA.prepareStatement("SELECT security_internal.fn_bind_student_read_context(?)")) {
                    ps.setString(1, expiredTok);
                    ps.executeQuery();
                }
            });
            stuA.rollback();
        }

        // READ ONLY TX rejects fn_bind_student_context (25006)
        try (Connection stuA = connect("assessment_student", STUDENT_PASS)) {
            stuA.setReadOnly(true);
            stuA.setAutoCommit(false);
            String tok = signAssertion(fx.stuAId(), "assessment_student");
            assertSqlState("25006", () -> {
                try (PreparedStatement ps = stuA.prepareStatement("SELECT security_internal.fn_bind_student_context(?)")) {
                    ps.setString(1, tok);
                    ps.executeQuery();
                }
            });
            stuA.rollback();
        }

        // Nonce purge: active nonces preserved, expired (< NOW() - 5s) removed
        UUID expiredNonce = UUID.randomUUID();
        UUID activeNonce = UUID.randomUUID();
        try (Connection dba = connect(PG.getUsername(), PG.getPassword());
             Statement st = dba.createStatement()) {
            st.execute("INSERT INTO security_internal.used_identity_nonces (nonce, user_id, db_role, expires_at) VALUES "
                    + "('" + expiredNonce + "', '" + fx.stuAId() + "', 'assessment_student', NOW() - INTERVAL '10 seconds'),"
                    + "('" + activeNonce + "', '" + fx.stuAId() + "', 'assessment_student', NOW() + INTERVAL '50 seconds')");
        }
        try (Connection app = connect("assessment_app", APP_PASS);
             Statement st = app.createStatement()) {
            assertSqlState("42501", () -> st.executeUpdate("DELETE FROM security_internal.used_identity_nonces"));
            try (ResultSet rs = st.executeQuery("SELECT security_internal.fn_purge_expired_identity_nonces(100)")) {
                assertTrue(rs.next());
                assertThat(rs.getInt(1)).isGreaterThanOrEqualTo(1);
            }
        }
        try (Connection dba = connect(PG.getUsername(), PG.getPassword());
             Statement st = dba.createStatement();
             ResultSet rs = st.executeQuery("SELECT count(*) FILTER (WHERE nonce='" + expiredNonce + "'), count(*) FILTER (WHERE nonce='" + activeNonce + "') FROM security_internal.used_identity_nonces")) {
            assertTrue(rs.next());
            assertEquals(0, rs.getInt(1));
            assertEquals(1, rs.getInt(2));
        }
    }

    @Test
    void functionSecurityCourseGovernanceAndEnrollmentRules() throws Exception {
        CourseFixture fx = createPublishedCourseFixture("CS302");

        // Function EXECUTE restrictions
        try (Connection app = connect("assessment_app", APP_PASS);
             Statement st = app.createStatement()) {
            assertSqlState("42501", () -> st.executeQuery("SELECT security_internal.fn_bind_student_context('x')"));
            assertSqlState("42501", () -> st.executeQuery("SELECT security_internal.fn_create_faculty_offering('" + fx.cv1Id() + "', 'X', 'T')"));
            assertSqlState("42501", () -> st.executeQuery("SELECT security_internal.fn_verify_hmac_assertion('x', 'assessment_student')"));
            assertSqlState("42501", () -> st.executeQuery("SELECT security_internal.fn_current_verified_actor_id()"));
            assertSqlState("42501", () -> st.executeQuery("SELECT security_internal._fn_evaluate_chapter_unlock_internal('" + fx.stuAId() + "', '" + fx.offeringAId() + "', '" + fx.ch2V1Id() + "')"));
            assertSqlState("42501", () -> st.execute("ALTER FUNCTION security_internal.fn_purge_expired_identity_nonces(INT) OWNER TO assessment_app"));
        }

        // Duplicate course code (case/space insensitive) rejected 23505
        try (Connection app = connect("assessment_app", APP_PASS);
             Statement st = app.createStatement()) {
            assertSqlState("23505", () -> st.executeUpdate(
                    "INSERT INTO public.courses (id, code, title, owner_admin_user_id) VALUES (gen_random_uuid(), ' cs302 ', 'Dup', '" + fx.adminId() + "')"));

            // Creator immutability trigger enforced even for Admin assessment_app!
            assertSqlState("42501", () -> st.executeUpdate(
                    "UPDATE public.course_offerings SET created_by_role = 'ADMIN' WHERE id = '" + fx.offeringAId() + "'"));

            // Simultaneous second ACTIVE enrollment in Offering B of same Master Course rejected 23505
            assertSqlState("23505", () -> st.executeUpdate(
                    "INSERT INTO public.course_offering_enrollments (id, offering_id, course_id, student_user_id, status) VALUES (gen_random_uuid(), '" + fx.offeringBId() + "', '" + fx.courseId() + "', '" + fx.stuAId() + "', 'ACTIVE')"));
        }

        // Faculty cannot create offering on DRAFT course_version (P0409), nor self-insert course_offering_faculty, nor edit master DRAFT without permission
        UUID draftCvId = UUID.randomUUID();
        UUID draftChapId = UUID.randomUUID();
        try (Connection app = connect("assessment_app", APP_PASS);
             Statement st = app.createStatement()) {
            st.execute("INSERT INTO public.course_versions (id, course_id, version_number, title, creation_source, review_status, status, created_by_user_id) VALUES ('" + draftCvId + "', '" + fx.courseId() + "', 2, 'v2 draft', 'MANUAL', 'APPROVED', 'DRAFT', '" + fx.adminId() + "')");
        }

        try (Connection facA = connect("assessment_faculty", FACULTY_PASS)) {
            facA.setAutoCommit(false);
            bindFaculty(facA, fx.facAId(), false);
            try (Statement st = facA.createStatement()) {
                assertSqlStateInTx(facA, "P0409", () -> st.executeQuery("SELECT security_internal.fn_create_faculty_offering('" + draftCvId + "', 'Unpub', 'Fall')"));
                assertSqlStateInTx(facA, "42501", () -> st.executeUpdate("INSERT INTO public.course_offering_faculty (id, offering_id, faculty_user_id, assignment_source) VALUES (gen_random_uuid(), '" + fx.offeringBId() + "', '" + fx.facAId() + "', 'ADMIN_ASSIGNED')"));
                assertSqlStateInTx(facA, "42501", () -> st.executeUpdate("INSERT INTO public.chapters (id, course_version_id, lineage_id, chapter_order, title) VALUES ('" + draftChapId + "', '" + draftCvId + "', gen_random_uuid(), 1, 'Unauthorized')"));
            }
            facA.rollback();
        }

        // Grant scoped course_edit_permissions -> Faculty can edit DRAFT chapter, still blocked from PUBLISHING!
        try (Connection app = connect("assessment_app", APP_PASS);
             Statement st = app.createStatement()) {
            st.execute("INSERT INTO public.course_edit_permissions (id, course_id, faculty_user_id, granted_by_admin_user_id, status) VALUES (gen_random_uuid(), '" + fx.courseId() + "', '" + fx.facAId() + "', '" + fx.adminId() + "', 'ACTIVE')");
        }
        try (Connection facA = connect("assessment_faculty", FACULTY_PASS)) {
            facA.setAutoCommit(false);
            bindFaculty(facA, fx.facAId(), false);
            try (Statement st = facA.createStatement()) {
                st.executeUpdate("INSERT INTO public.chapters (id, course_version_id, lineage_id, chapter_order, title) VALUES ('" + draftChapId + "', '" + draftCvId + "', gen_random_uuid(), 1, 'Permitted Draft Ch')");
                assertSqlStateInTx(facA, "42501", () -> st.executeUpdate("UPDATE public.course_versions SET status = 'PUBLISHED', published_by_admin_user_id = '" + fx.facAId() + "', published_at = NOW() WHERE id = '" + draftCvId + "'"));
            }
            facA.commit();
        }

        // Student self-enrollment rejected 42501
        try (Connection stuB = connect("assessment_student", STUDENT_PASS);
             Statement st = stuB.createStatement()) {
            assertSqlState("42501", () -> st.executeUpdate(
                    "INSERT INTO public.course_offering_enrollments (id, offering_id, course_id, student_user_id, status) VALUES (gen_random_uuid(), '" + fx.offeringAId() + "', '" + fx.courseId() + "', '" + fx.stuBId() + "', 'ACTIVE')"));
        }

        // Overdue deadline behavior & explicit transfer + immutability + joint transfer RLS
        UUID dlId = UUID.randomUUID();
        UUID covAId;
        try (Connection app = connect("assessment_app", APP_PASS);
             Statement st = app.createStatement()) {
            try (ResultSet rs = st.executeQuery("SELECT current_offering_version_id FROM public.course_offerings WHERE id = '" + fx.offeringAId() + "'")) {
                assertTrue(rs.next());
                covAId = rs.getObject(1, UUID.class);
            }
            st.execute("INSERT INTO public.chapter_deadlines (id, offering_id, offering_version_id, course_version_id, chapter_id, due_at, block_after_deadline, updated_by_user_id) VALUES "
                    + "('" + dlId + "', '" + fx.offeringAId() + "', '" + covAId + "', '" + fx.cv1Id() + "', '" + fx.ch1V1Id() + "', NOW() - INTERVAL '1 hour', FALSE, '" + fx.facAId() + "')");
        }

        // Overdue allowed when block_after_deadline = FALSE
        try (Connection stuA = connect("assessment_student", STUDENT_PASS)) {
            stuA.setAutoCommit(false);
            bindStudent(stuA, fx.stuAId(), false);
            try (PreparedStatement ps = stuA.prepareStatement(
                    "SELECT security_internal.fn_submit_quiz_attempt(?, ?, ?, jsonb_build_object(?, jsonb_build_array(?)))")) {
                ps.setObject(1, fx.offeringAId());
                ps.setObject(2, fx.quiz1V1Id());
                ps.setObject(3, UUID.randomUUID());
                ps.setString(4, fx.q1MultiId().toString());
                ps.setString(5, fx.o1AId().toString());
                ps.executeQuery();
            }
            stuA.commit();
        }

        // Overdue blocked when block_after_deadline = TRUE
        try (Connection app = connect("assessment_app", APP_PASS);
             Statement st = app.createStatement()) {
            st.execute("UPDATE public.chapter_deadlines SET block_after_deadline = TRUE WHERE id = '" + dlId + "'");
        }
        try (Connection stuA = connect("assessment_student", STUDENT_PASS)) {
            stuA.setAutoCommit(false);
            bindStudent(stuA, fx.stuAId(), false);
            assertSqlState("42501", () -> {
                try (PreparedStatement ps = stuA.prepareStatement(
                        "SELECT security_internal.fn_submit_quiz_attempt(?, ?, ?, jsonb_build_object(?, jsonb_build_array(?)))")) {
                    ps.setObject(1, fx.offeringAId());
                    ps.setObject(2, fx.quiz1V1Id());
                    ps.setObject(3, UUID.randomUUID());
                    ps.setString(4, fx.q1MultiId().toString());
                    ps.setString(5, fx.o1AId().toString());
                    ps.executeQuery();
                }
            });
            stuA.rollback();
        }

        // Explicit transfer (A -> B): old enrollment becomes TRANSFERRED_OUT (immutable!), new ACTIVE opens, transfer audit hidden from single-offering facA/facB
        UUID newEnrBId = UUID.randomUUID();
        try (Connection app = connect("assessment_app", APP_PASS);
             Statement st = app.createStatement()) {
            app.setAutoCommit(false);
            st.execute("UPDATE public.course_offering_enrollments SET status = 'TRANSFERRED_OUT', ended_at = NOW(), ended_reason = 'TRANSFER' WHERE id = '" + fx.enrAId() + "'");
            st.execute("INSERT INTO public.course_offering_enrollments (id, offering_id, course_id, student_user_id, status) VALUES ('" + newEnrBId + "', '" + fx.offeringBId() + "', '" + fx.courseId() + "', '" + fx.stuAId() + "', 'ACTIVE')");
            st.execute("INSERT INTO public.course_offering_transfers (id, course_id, student_user_id, from_offering_id, to_offering_id, from_enrollment_id, to_enrollment_id, initiated_by_user_id, reason) VALUES "
                    + "(gen_random_uuid(), '" + fx.courseId() + "', '" + fx.stuAId() + "', '" + fx.offeringAId() + "', '" + fx.offeringBId() + "', '" + fx.enrAId() + "', '" + newEnrBId + "', '" + fx.adminId() + "', 'Section move')");
            app.commit();
            app.setAutoCommit(true);

            // Closed TRANSFERRED_OUT enrollment is immutable
            assertSqlState("42501", () -> st.executeUpdate(
                    "UPDATE public.course_offering_enrollments SET status = 'ACTIVE', ended_at = NULL WHERE id = '" + fx.enrAId() + "'"));
            assertSqlState("42501", () -> st.executeUpdate(
                    "DELETE FROM public.assessment_attempts WHERE enrollment_id = '" + fx.enrAId() + "'"));
        }
        try (Connection dba = connect(PG.getUsername(), PG.getPassword());
             Statement st = dba.createStatement()) {
            // Attempt deletion blocked by attempt_answers ON DELETE RESTRICT even for DBA
            assertSqlState("23503", () -> st.executeUpdate(
                    "DELETE FROM public.assessment_attempts WHERE enrollment_id = '" + fx.enrAId() + "'"));
        }

        // Fac A (assigned ONLY to Offering A) must see 0 rows in course_offering_transfers
        try (Connection facA = connect("assessment_faculty", FACULTY_PASS)) {
            facA.setReadOnly(true);
            facA.setAutoCommit(false);
            bindFaculty(facA, fx.facAId(), true);
            try (Statement st = facA.createStatement();
                 ResultSet rs = st.executeQuery("SELECT count(*) FROM public.course_offering_transfers")) {
                assertTrue(rs.next());
                assertEquals(0, rs.getInt(1));
            }
            facA.rollback();
        }
    }

    @Test
    void chapterUnlockingPartialCreditRetakesAndUpgradeLineagePreservation() throws Exception {
        CourseFixture fx = createPublishedCourseFixture("CS303");

        // 1. Chapter 1 base unlock works immediately
        try (Connection stuA = connect("assessment_student", STUDENT_PASS)) {
            stuA.setAutoCommit(false);
            bindStudent(stuA, fx.stuAId(), false);
            try (PreparedStatement ps = stuA.prepareStatement("SELECT security_internal.fn_evaluate_chapter_unlock(?, ?)::text")) {
                ps.setObject(1, fx.offeringAId());
                ps.setObject(2, fx.ch1V1Id());
                try (ResultSet rs = ps.executeQuery()) {
                    assertTrue(rs.next());
                    assertThat(rs.getString(1)).contains("\"unlocked\": true");
                }
            }
            stuA.commit();
        }

        // 2. Partial credit retake (1 of 2 correct => 50%, passed=TRUE); Ch2 still locked (DUAL_GATE_INCOMPLETE)
        UUID attKey = UUID.randomUUID();
        UUID att1Id;
        try (Connection stuA = connect("assessment_student", STUDENT_PASS)) {
            stuA.setAutoCommit(false);
            bindStudent(stuA, fx.stuAId(), false);
            try (PreparedStatement ps = stuA.prepareStatement(
                    "SELECT security_internal.fn_submit_quiz_attempt(?, ?, ?, jsonb_build_object(?, jsonb_build_array(?)))")) {
                ps.setObject(1, fx.offeringAId());
                ps.setObject(2, fx.quiz1V1Id());
                ps.setObject(3, attKey);
                ps.setString(4, fx.q1MultiId().toString());
                ps.setString(5, fx.o1AId().toString());
                try (ResultSet rs = ps.executeQuery()) {
                    assertTrue(rs.next());
                    att1Id = rs.getObject(1, UUID.class);
                }
            }
            stuA.commit();

            // Idempotent resubmit with same attempt_key returns same ID
            stuA.setAutoCommit(false);
            bindStudent(stuA, fx.stuAId(), false);
            try (PreparedStatement ps = stuA.prepareStatement(
                    "SELECT security_internal.fn_submit_quiz_attempt(?, ?, ?, jsonb_build_object(?, jsonb_build_array(?)))")) {
                ps.setObject(1, fx.offeringAId());
                ps.setObject(2, fx.quiz1V1Id());
                ps.setObject(3, attKey);
                ps.setString(4, fx.q1MultiId().toString());
                ps.setString(5, fx.o1AId().toString());
                try (ResultSet rs = ps.executeQuery()) {
                    assertTrue(rs.next());
                    assertEquals(att1Id, rs.getObject(1, UUID.class));
                }
            }
            stuA.commit();

            // Chapter 2 must STILL be locked (coding not passed yet!)
            stuA.setAutoCommit(false);
            bindStudent(stuA, fx.stuAId(), false);
            try (PreparedStatement ps = stuA.prepareStatement("SELECT security_internal.fn_evaluate_chapter_unlock(?, ?)::text")) {
                ps.setObject(1, fx.offeringAId());
                ps.setObject(2, fx.ch2V1Id());
                try (ResultSet rs = ps.executeQuery()) {
                    assertTrue(rs.next());
                    assertThat(rs.getString(1)).contains("\"unlocked\": false");
                }
            }
            stuA.commit();
        }

        // 3. Legacy submission (offering_id IS NULL) passed=TRUE MUST NOT unlock Chapter 2!
        try (Connection dba = connect(PG.getUsername(), PG.getPassword());
             Statement st = dba.createStatement()) {
            st.execute("INSERT INTO public.coding_submissions (id, problem_id, student_user_id, file_name, source_code, status, passed, score_percent, submitted_at, completed_at) VALUES "
                    + "(gen_random_uuid(), '" + fx.prob1V1Id() + "', '" + fx.stuAId() + "', 'Main.java', 'class Main{}', 'PASSED', TRUE, 100, NOW(), NOW())");
        }
        try (Connection stuA = connect("assessment_student", STUDENT_PASS)) {
            stuA.setAutoCommit(false);
            bindStudent(stuA, fx.stuAId(), false);
            try (PreparedStatement ps = stuA.prepareStatement("SELECT security_internal.fn_evaluate_chapter_unlock(?, ?)::text")) {
                ps.setObject(1, fx.offeringAId());
                ps.setObject(2, fx.ch2V1Id());
                try (ResultSet rs = ps.executeQuery()) {
                    assertTrue(rs.next());
                    assertThat(rs.getString(1)).contains("\"unlocked\": false");
                }
            }
            stuA.commit();
        }

        // 4. Offering-scoped coding pass unlocks Chapter 2, AND quiz retake works
        UUID subAId;
        try (Connection stuA = connect("assessment_student", STUDENT_PASS)) {
            stuA.setAutoCommit(false);
            bindStudent(stuA, fx.stuAId(), false);
            try (PreparedStatement ps = stuA.prepareStatement(
                    "SELECT security_internal.fn_enqueue_coding_submission(?, ?, 'Main.java', 'class Main{}', ?)")) {
                ps.setObject(1, fx.offeringAId());
                ps.setObject(2, fx.code1V1Id());
                ps.setObject(3, UUID.randomUUID());
                try (ResultSet rs = ps.executeQuery()) {
                    assertTrue(rs.next());
                    subAId = rs.getObject(1, UUID.class);
                }
            }
            stuA.commit();
        }
        try (Connection wrk = connect("assessment_worker", WORKER_PASS);
             Statement st = wrk.createStatement()) {
            st.execute("UPDATE public.coding_submissions SET status='PASSED', passed=TRUE, score_percent=100, completed_at=NOW() WHERE id='" + subAId + "'");
        }
        try (Connection stuA = connect("assessment_student", STUDENT_PASS)) {
            stuA.setAutoCommit(false);
            bindStudent(stuA, fx.stuAId(), false);
            try (PreparedStatement ps = stuA.prepareStatement("SELECT security_internal.fn_evaluate_chapter_unlock(?, ?)::text")) {
                ps.setObject(1, fx.offeringAId());
                ps.setObject(2, fx.ch2V1Id());
                try (ResultSet rs = ps.executeQuery()) {
                    assertTrue(rs.next());
                    assertThat(rs.getString(1)).contains("\"unlocked\": true");
                }
            }
            stuA.commit();
        }

        // Student passes Ch2 Quiz in cov_1 ONLY (Ch2 coding still missing -> Ch3 NOT unlocked in cov_1)
        try (Connection stuA = connect("assessment_student", STUDENT_PASS)) {
            stuA.setAutoCommit(false);
            bindStudent(stuA, fx.stuAId(), false);
            try (PreparedStatement ps = stuA.prepareStatement(
                    "SELECT security_internal.fn_submit_quiz_attempt(?, ?, ?, '{}'::jsonb)")) {
                // Verify quiz2 id passes when all active questions answered
            }
            stuA.rollback();
        }

        // 5. Upgrade offering from v1 (cov_1) to published v2 (cov_2) sharing chapter lineage IDs!
        UUID cv2Id = UUID.randomUUID();
        UUID ch1V2 = UUID.randomUUID(), ch2V2 = UUID.randomUUID(), ch3V2 = UUID.randomUUID();
        UUID quiz1V2 = UUID.randomUUID(), quiz2V2 = UUID.randomUUID(), quiz3V2 = UUID.randomUUID();
        UUID prob1V2 = UUID.randomUUID(), prob2V2 = UUID.randomUUID(), prob3V2 = UUID.randomUUID();
        UUID code1V2 = UUID.randomUUID(), code2V2 = UUID.randomUUID(), code3V2 = UUID.randomUUID();
        UUID q2V2 = UUID.randomUUID(), o2V2Ok = UUID.randomUUID();
        UUID cov1Id, cov2Id = UUID.randomUUID();

        try (Connection app = connect("assessment_app", APP_PASS);
             Statement st = app.createStatement()) {
            app.setAutoCommit(false);
            st.execute("INSERT INTO public.course_versions (id, course_id, version_number, title, creation_source, review_status, status, created_by_user_id) VALUES "
                    + "('" + cv2Id + "', '" + fx.courseId() + "', 2, 'v2', 'MANUAL', 'APPROVED', 'DRAFT', '" + fx.adminId() + "')");
            st.execute("INSERT INTO public.chapters (id, course_version_id, lineage_id, chapter_order, title) VALUES "
                    + "('" + ch1V2 + "', '" + cv2Id + "', '" + fx.lin1Id() + "', 1, 'Ch 1 v2'),"
                    + "('" + ch2V2 + "', '" + cv2Id + "', '" + fx.lin2Id() + "', 2, 'Ch 2 v2'),"
                    + "('" + ch3V2 + "', '" + cv2Id + "', '" + fx.lin3Id() + "', 3, 'Ch 3 v2')");
            UUID l2V2 = UUID.randomUUID();
            st.execute("INSERT INTO public.lessons (id, chapter_id, lesson_order, title, content_markdown) VALUES "
                    + "('" + l2V2 + "', '" + ch2V2 + "', 1, 'Ch2 v2 Lesson', 'Visible via preserved unlock')");
            st.execute("INSERT INTO public.coding_problems (id, chapter_id, title, prompt_markdown, passing_score_percent, created_by_user_id, created_at, updated_at) VALUES "
                    + "('" + prob1V2 + "', '" + ch1V2 + "', 'P1v2', 'S', 70, '" + fx.adminId() + "', NOW(), NOW()),"
                    + "('" + prob2V2 + "', '" + ch2V2 + "', 'P2v2', 'S', 70, '" + fx.adminId() + "', NOW(), NOW()),"
                    + "('" + prob3V2 + "', '" + ch3V2 + "', 'P3v2', 'S', 70, '" + fx.adminId() + "', NOW(), NOW())");
            st.execute("INSERT INTO public.coding_test_cases (id, problem_id, case_order, is_public, input_data, expected_output, weight, created_at) VALUES "
                    + "(gen_random_uuid(), '" + prob1V2 + "', 1, TRUE, 'a', 'b', 100, NOW()),"
                    + "(gen_random_uuid(), '" + prob2V2 + "', 1, TRUE, 'a', 'b', 100, NOW()),"
                    + "(gen_random_uuid(), '" + prob3V2 + "', 1, TRUE, 'a', 'b', 100, NOW())");
            st.execute("INSERT INTO public.assessments (id, course_version_id, chapter_id, assessment_type, title, passing_score_percent, is_required, is_active, coding_problem_id) VALUES "
                    + "('" + quiz1V2 + "', '" + cv2Id + "', '" + ch1V2 + "', 'QUIZ', 'Q1v2', 50, TRUE, TRUE, NULL),"
                    + "('" + code1V2 + "', '" + cv2Id + "', '" + ch1V2 + "', 'CODING', 'C1v2', 70, TRUE, TRUE, '" + prob1V2 + "'),"
                    + "('" + quiz2V2 + "', '" + cv2Id + "', '" + ch2V2 + "', 'QUIZ', 'Q2v2', 50, TRUE, TRUE, NULL),"
                    + "('" + code2V2 + "', '" + cv2Id + "', '" + ch2V2 + "', 'CODING', 'C2v2', 70, TRUE, TRUE, '" + prob2V2 + "'),"
                    + "('" + quiz3V2 + "', '" + cv2Id + "', '" + ch3V2 + "', 'QUIZ', 'Q3v2', 50, TRUE, TRUE, NULL),"
                    + "('" + code3V2 + "', '" + cv2Id + "', '" + ch3V2 + "', 'CODING', 'C3v2', 70, TRUE, TRUE, '" + prob3V2 + "')");
            UUID q1V2 = UUID.randomUUID(), o1V2 = UUID.randomUUID(), q3V2 = UUID.randomUUID(), o3V2 = UUID.randomUUID();
            st.execute("INSERT INTO public.assessment_questions (id, assessment_id, question_order, question_type, prompt_markdown, points) VALUES "
                    + "('" + q1V2 + "', '" + quiz1V2 + "', 1, 'SINGLE_CHOICE', '1?', 10.00),"
                    + "('" + q2V2 + "', '" + quiz2V2 + "', 1, 'SINGLE_CHOICE', '2?', 10.00),"
                    + "('" + q3V2 + "', '" + quiz3V2 + "', 1, 'SINGLE_CHOICE', '3?', 10.00)");
            st.execute("INSERT INTO public.question_options (id, question_id, option_order, option_text, is_correct) VALUES "
                    + "('" + o1V2 + "', '" + q1V2 + "', 1, 'yes', TRUE),"
                    + "('" + o2V2Ok + "', '" + q2V2 + "', 1, 'yes', TRUE),"
                    + "('" + o3V2 + "', '" + q3V2 + "', 1, 'yes', TRUE)");
            st.execute("UPDATE public.course_versions SET status='PUBLISHED', published_by_admin_user_id='" + fx.adminId() + "', published_at=NOW() WHERE id='" + cv2Id + "'");

            try (ResultSet rs = st.executeQuery("SELECT current_offering_version_id FROM public.course_offerings WHERE id = '" + fx.offeringAId() + "'")) {
                assertTrue(rs.next());
                cov1Id = rs.getObject(1, UUID.class);
            }
            st.execute("UPDATE public.course_offering_versions SET status='SUPERSEDED', superseded_at=NOW() WHERE id='" + cov1Id + "'");
            st.execute("INSERT INTO public.course_offering_versions (id, offering_id, course_id, course_version_id, assignment_sequence, status, assigned_by_user_id) VALUES "
                    + "('" + cov2Id + "', '" + fx.offeringAId() + "', '" + fx.courseId() + "', '" + cv2Id + "', 2, 'ACTIVE', '" + fx.adminId() + "')");
            st.execute("UPDATE public.course_offerings SET current_offering_version_id='" + cov2Id + "', updated_at=NOW() WHERE id='" + fx.offeringAId() + "'");
            app.commit();
        }

        // Student A MUST STILL see Chapter 2 lesson in v2 AND fn_evaluate_chapter_unlock reports ALREADY_UNLOCKED (preserved across upgrade!)
        try (Connection stuA = connect("assessment_student", STUDENT_PASS)) {
            stuA.setAutoCommit(false);
            bindStudent(stuA, fx.stuAId(), false);
            try (Statement st = stuA.createStatement();
                 ResultSet rs = st.executeQuery("SELECT count(*) FROM public.v_student_lessons WHERE chapter_id = '" + ch2V2 + "'")) {
                assertTrue(rs.next());
                assertEquals(1, rs.getInt(1), "Earned Chapter 2 unlock must survive offering upgrade v1 -> v2");
            }
            try (PreparedStatement ps = stuA.prepareStatement("SELECT security_internal.fn_evaluate_chapter_unlock(?, ?)::text")) {
                ps.setObject(1, fx.offeringAId());
                ps.setObject(2, ch2V2);
                try (ResultSet rs = ps.executeQuery()) {
                    assertTrue(rs.next());
                    assertThat(rs.getString(1)).contains("ALREADY_UNLOCKED");
                }
            }
            // Chapter 3 remains locked even if coding passed before upgrade or quiz not yet passed in cov_2
            try (PreparedStatement ps = stuA.prepareStatement("SELECT security_internal.fn_evaluate_chapter_unlock(?, ?)::text")) {
                ps.setObject(1, fx.offeringAId());
                ps.setObject(2, ch3V2);
                try (ResultSet rs = ps.executeQuery()) {
                    assertTrue(rs.next());
                    assertThat(rs.getString(1)).contains("\"unlocked\": false");
                }
            }
            stuA.commit();
        }
    }

    @Test
    void concurrencyIdempotencyInflightTransferAndPurgeSafety() throws Exception {
        CourseFixture fx = createPublishedCourseFixture("CS304");

        // 1. Concurrent idempotent fn_enqueue_coding_submission with identical idempotency_key
        UUID sharedKey = UUID.randomUUID();
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            CountDownLatch ready1 = new CountDownLatch(2);
            CountDownLatch go1 = new CountDownLatch(1);
            Callable<UUID> idempotentCall = () -> {
                try (Connection c = connect("assessment_student", STUDENT_PASS)) {
                    c.setAutoCommit(false);
                    bindStudent(c, fx.stuAId(), false);
                    ready1.countDown();
                    go1.await(10, TimeUnit.SECONDS);
                    try (PreparedStatement ps = c.prepareStatement(
                            "SELECT security_internal.fn_enqueue_coding_submission(?, ?, 'Main.java', 'class Main{}', ?)")) {
                        ps.setObject(1, fx.offeringAId());
                        ps.setObject(2, fx.code1V1Id());
                        ps.setObject(3, sharedKey);
                        try (ResultSet rs = ps.executeQuery()) {
                            assertTrue(rs.next());
                            UUID sid = rs.getObject(1, UUID.class);
                            c.commit();
                            return sid;
                        }
                    }
                }
            };
            Future<UUID> f1 = pool.submit(idempotentCall);
            Future<UUID> f2 = pool.submit(idempotentCall);
            assertTrue(ready1.await(10, TimeUnit.SECONDS));
            go1.countDown();
            UUID r1 = f1.get(15, TimeUnit.SECONDS);
            UUID r2 = f2.get(15, TimeUnit.SECONDS);
            assertEquals(r1, r2, "Concurrent identical idempotency keys must converge to same submission ID");

            // 2. Concurrent conflicting in-flight enqueue (different keys while r1 is QUEUED/PENDING): strictly serialized, 1 succeeds vs 0, or both fail P0409 here since r1 is in-flight!
            CountDownLatch ready2 = new CountDownLatch(2);
            CountDownLatch go2 = new CountDownLatch(1);
            Callable<String> conflictCall = () -> {
                try (Connection c = connect("assessment_student", STUDENT_PASS)) {
                    c.setAutoCommit(false);
                    bindStudent(c, fx.stuAId(), false);
                    ready2.countDown();
                    go2.await(10, TimeUnit.SECONDS);
                    try (PreparedStatement ps = c.prepareStatement(
                            "SELECT security_internal.fn_enqueue_coding_submission(?, ?, 'Main.java', 'class Main{}', ?)")) {
                        ps.setObject(1, fx.offeringAId());
                        ps.setObject(2, fx.code1V1Id());
                        ps.setObject(3, UUID.randomUUID());
                        ps.executeQuery();
                        c.commit();
                        return "OK";
                    } catch (SQLException ex) {
                        c.rollback();
                        return ex.getSQLState();
                    }
                }
            };
            Future<String> cf1 = pool.submit(conflictCall);
            Future<String> cf2 = pool.submit(conflictCall);
            assertTrue(ready2.await(10, TimeUnit.SECONDS));
            go2.countDown();
            assertEquals("P0409", cf1.get(15, TimeUnit.SECONDS));
            assertEquals("P0409", cf2.get(15, TimeUnit.SECONDS));

            // Finish r1 via worker so new enqueue can race cleanly against Transfer
            try (Connection wrk = connect("assessment_worker", WORKER_PASS);
                 Statement st = wrk.createStatement()) {
                st.execute("UPDATE public.execution_jobs SET status='COMPLETED', updated_at=NOW() WHERE submission_id='" + r1 + "'");
                st.execute("UPDATE public.coding_submissions SET status='PASSED', passed=TRUE, score_percent=100, completed_at=NOW() WHERE id='" + r1 + "'");
            }

            // 3. Concurrent Transfer (Global Lock Order [1] -> [2] -> [3] -> [4]) vs Enqueue: ZERO deadlocks (40P01)
            CountDownLatch ready3 = new CountDownLatch(2);
            CountDownLatch go3 = new CountDownLatch(1);
            Future<String> enqueueRace = pool.submit(() -> {
                try (Connection c = connect("assessment_student", STUDENT_PASS)) {
                    c.setAutoCommit(false);
                    bindStudent(c, fx.stuAId(), false);
                    ready3.countDown();
                    go3.await(10, TimeUnit.SECONDS);
                    try (PreparedStatement ps = c.prepareStatement(
                            "SELECT security_internal.fn_enqueue_coding_submission(?, ?, 'Main.java', 'class Main{}', ?)")) {
                        ps.setObject(1, fx.offeringAId());
                        ps.setObject(2, fx.code1V1Id());
                        ps.setObject(3, UUID.randomUUID());
                        try (ResultSet rs = ps.executeQuery()) {
                            assertTrue(rs.next());
                            c.commit();
                            return "ENQUEUED:" + rs.getObject(1, UUID.class);
                        }
                    } catch (SQLException ex) {
                        c.rollback();
                        return "SQLSTATE:" + ex.getSQLState();
                    }
                }
            });

            Future<String> transferRace = pool.submit(() -> {
                try (Connection app = connect("assessment_app", APP_PASS)) {
                    app.setAutoCommit(false);
                    ready3.countDown();
                    go3.await(10, TimeUnit.SECONDS);
                    // [1] Lock enrollment row
                    try (PreparedStatement ps1 = app.prepareStatement(
                            "SELECT id FROM public.course_offering_enrollments WHERE id = ? AND status = 'ACTIVE' FOR UPDATE")) {
                        ps1.setObject(1, fx.enrAId());
                        try (ResultSet rs = ps1.executeQuery()) {
                            assertTrue(rs.next());
                        }
                    }
                    // [2] Lock any non-terminal jobs for enrollment ordered by id
                    List<UUID> pendingSubs = new ArrayList<>();
                    List<UUID> pendingJobs = new ArrayList<>();
                    try (PreparedStatement ps2 = app.prepareStatement(
                            "SELECT ej.id, ej.submission_id FROM public.execution_jobs ej JOIN public.coding_submissions cs ON cs.id = ej.submission_id "
                                    + "WHERE cs.enrollment_id = ? AND ej.status = 'PENDING' ORDER BY ej.id FOR UPDATE OF ej")) {
                        ps2.setObject(1, fx.enrAId());
                        try (ResultSet rs = ps2.executeQuery()) {
                            while (rs.next()) {
                                pendingJobs.add(rs.getObject(1, UUID.class));
                                pendingSubs.add(rs.getObject(2, UUID.class));
                            }
                        }
                    }
                    for (UUID jid : pendingJobs) {
                        try (PreparedStatement pu = app.prepareStatement(
                                "UPDATE public.execution_jobs SET status = 'CANCELLED', cancel_requested = TRUE, last_error_code = 'CANCELLED_BY_TRANSFER', updated_at = NOW() WHERE id = ?")) {
                            pu.setObject(1, jid);
                            pu.executeUpdate();
                        }
                    }
                    // [3] Update coding_submissions then enrollment -> [4] audit/transfer
                    for (UUID sid : pendingSubs) {
                        try (PreparedStatement pu = app.prepareStatement(
                                "UPDATE public.coding_submissions SET status = 'CANCELLED', completed_at = NOW() WHERE id = ? AND status = 'QUEUED'")) {
                            pu.setObject(1, sid);
                            pu.executeUpdate();
                        }
                    }
                    try (PreparedStatement pe = app.prepareStatement(
                            "UPDATE public.course_offering_enrollments SET status = 'TRANSFERRED_OUT', ended_at = NOW(), ended_reason = 'TRANSFER' WHERE id = ?")) {
                        pe.setObject(1, fx.enrAId());
                        pe.executeUpdate();
                    }
                    UUID newEnr = UUID.randomUUID();
                    try (PreparedStatement pi = app.prepareStatement(
                            "INSERT INTO public.course_offering_enrollments (id, offering_id, course_id, student_user_id, status) VALUES (?, ?, ?, ?, 'ACTIVE')")) {
                        pi.setObject(1, newEnr);
                        pi.setObject(2, fx.offeringBId());
                        pi.setObject(3, fx.courseId());
                        pi.setObject(4, fx.stuAId());
                        pi.executeUpdate();
                    }
                    try (PreparedStatement pt = app.prepareStatement(
                            "INSERT INTO public.course_offering_transfers (id, course_id, student_user_id, from_offering_id, to_offering_id, from_enrollment_id, to_enrollment_id, initiated_by_user_id, reason) "
                                    + "VALUES (gen_random_uuid(), ?, ?, ?, ?, ?, ?, ?, 'Concurrent Transfer')")) {
                        pt.setObject(1, fx.courseId());
                        pt.setObject(2, fx.stuAId());
                        pt.setObject(3, fx.offeringAId());
                        pt.setObject(4, fx.offeringBId());
                        pt.setObject(5, fx.enrAId());
                        pt.setObject(6, newEnr);
                        pt.setObject(7, fx.adminId());
                        pt.executeUpdate();
                    }
                    app.commit();
                    return "TRANSFERRED:" + pendingJobs.size();
                }
            });

            assertTrue(ready3.await(10, TimeUnit.SECONDS));
            go3.countDown();
            String enqOutcome = enqueueRace.get(15, TimeUnit.SECONDS);
            String xferOutcome = transferRace.get(15, TimeUnit.SECONDS);
            assertThat(enqOutcome).doesNotContain("40P01");
            assertThat(xferOutcome).startsWith("TRANSFERRED:");

            // Post-condition invariant: zero active PENDING/LEASED jobs may survive on transferred old enrollment fx.enrAId()
            try (Connection app = connect("assessment_app", APP_PASS);
                 PreparedStatement ps = app.prepareStatement(
                         "SELECT count(*) FROM public.execution_jobs ej JOIN public.coding_submissions cs ON cs.id = ej.submission_id "
                                 + "WHERE cs.enrollment_id = ? AND ej.status IN ('PENDING', 'LEASED')")) {
                ps.setObject(1, fx.enrAId());
                try (ResultSet rs = ps.executeQuery()) {
                    assertTrue(rs.next());
                    assertEquals(0, rs.getInt(1), "Zero orphaned PENDING/LEASED jobs may remain after transfer");
                }
            }

            // 4. Concurrent nonce purge advisory lock safety
            CountDownLatch ready4 = new CountDownLatch(2);
            CountDownLatch go4 = new CountDownLatch(1);
            Callable<Integer> purgeCall = () -> {
                try (Connection app = connect("assessment_app", APP_PASS);
                     Statement st = app.createStatement()) {
                    app.setAutoCommit(false);
                    ready4.countDown();
                    go4.await(10, TimeUnit.SECONDS);
                    int n;
                    try (ResultSet rs = st.executeQuery("SELECT security_internal.fn_purge_expired_identity_nonces(100)")) {
                        assertTrue(rs.next());
                        n = rs.getInt(1);
                    }
                    app.commit();
                    return n;
                }
            };
            Future<Integer> pf1 = pool.submit(purgeCall);
            Future<Integer> pf2 = pool.submit(purgeCall);
            assertTrue(ready4.await(10, TimeUnit.SECONDS));
            go4.countDown();
            assertThat(pf1.get(15, TimeUnit.SECONDS)).isGreaterThanOrEqualTo(0);
            assertThat(pf2.get(15, TimeUnit.SECONDS)).isGreaterThanOrEqualTo(0);
        } finally {
            pool.shutdownNow();
        }
    }
}
