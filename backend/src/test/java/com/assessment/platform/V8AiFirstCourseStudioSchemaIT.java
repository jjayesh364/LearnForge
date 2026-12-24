package com.assessment.platform;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.assessment.platform.dto.AiCourseStudioDtos;
import com.assessment.platform.repository.AiCourseStudioJdbcRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * PostgreSQL 16 integration verification for V8 AI-First Course Studio schema:
 * - Clean V1->V8 install & V7->V8 upgrade preserving existing data and procedure ownership
 * - FORCE RLS & zero grants on coding_problem_solutions for student/faculty/worker/proc_owner
 * - Hidden test case redaction for Faculty via p_tc_faculty_sel (is_public = TRUE only)
 * - ADMIN_VALIDATION submission RLS isolation from students and faculty
 * - V8 publication trigger gating unapproved/unvalidated/incomplete course versions and protecting published solutions
 */
@Testcontainers(disabledWithoutDocker = true)
class V8AiFirstCourseStudioSchemaIT {

    private static final String MIGRATOR_PASS = "mig_" + UUID.randomUUID().toString().replace("-", "");
    private static final String WORKER_PASS = "wrk_" + UUID.randomUUID().toString().replace("-", "");
    private static final String APP_PASS = "app_" + UUID.randomUUID().toString().replace("-", "");
    private static final String STUDENT_PASS = "stu_" + UUID.randomUUID().toString().replace("-", "");
    private static final String FACULTY_PASS = "fac_" + UUID.randomUUID().toString().replace("-", "");
    private static final byte[] SIGNING_KEY = "test_stage_v8_signing_key_32bytes!".getBytes(StandardCharsets.UTF_8);

    @Container
    static final PostgreSQLContainer<?> PG_CLEAN = new PostgreSQLContainer<>("postgres:16-alpine")
            .withDatabaseName("assessment_v8_clean")
            .withUsername("postgres")
            .withPassword("dba_pg_clean_v8");

    @Container
    static final PostgreSQLContainer<?> PG_UPGRADE = new PostgreSQLContainer<>("postgres:16-alpine")
            .withDatabaseName("assessment_v8_upgrade")
            .withUsername("postgres")
            .withPassword("dba_pg_upgrade_v8");

    @Test
    void cleanInstallAppliesV1ThroughV8WithStrictConfidentialityAndPublicationGates() throws Exception {
        bootstrapRolesAndSchema(PG_CLEAN);
        Flyway.configure()
                .dataSource(PG_CLEAN.getJdbcUrl(), "assessment_migrator", MIGRATOR_PASS)
                .locations("classpath:db/migration/common", "classpath:db/migration/postgresql")
                .target("8")
                .baselineOnMigrate(false)
                .load()
                .migrate();
        applyPostMigrationDbaScripts(PG_CLEAN, true);

        try (Connection dba = DriverManager.getConnection(
                     PG_CLEAN.getJdbcUrl(), PG_CLEAN.getUsername(), PG_CLEAN.getPassword());
             Statement st = dba.createStatement()) {
            List<String> history = new ArrayList<>();
            try (ResultSet rs = st.executeQuery(
                    "SELECT version || ':' || checksum || ':' || installed_by || ':' || success FROM public.flyway_schema_history ORDER BY installed_rank")) {
                while (rs.next()) {
                    history.add(rs.getString(1));
                }
            }
            assertThat(history).hasSize(8);
            assertThat(history.get(6)).startsWith("7:505064539:assessment_migrator:true");
            assertThat(history.get(7)).startsWith("8:").endsWith(":assessment_migrator:true");

            // New V8 tables have ENABLE + FORCE RLS & assessment_migrator ownership
            try (ResultSet rs = st.executeQuery("""
                    SELECT c.relname, c.relrowsecurity, c.relforcerowsecurity, pg_get_userbyid(c.relowner)
                    FROM pg_class c
                    JOIN pg_namespace n ON n.oid = c.relnamespace
                    WHERE n.nspname = 'public'
                      AND c.relname IN ('ai_generation_job_sources', 'coding_problem_solutions')
                    ORDER BY c.relname""")) {
                assertTrue(rs.next());
                assertEquals("ai_generation_job_sources", rs.getString(1));
                assertTrue(rs.getBoolean(2) && rs.getBoolean(3));
                assertEquals("assessment_migrator", rs.getString(4));

                assertTrue(rs.next());
                assertEquals("coding_problem_solutions", rs.getString(1));
                assertTrue(rs.getBoolean(2) && rs.getBoolean(3));
                assertEquals("assessment_migrator", rs.getString(4));
            }

            // Confidential coding_problem_solutions has ZERO grants for student, faculty, worker, proc_owner
            try (ResultSet rs = st.executeQuery("""
                    SELECT COUNT(*)
                    FROM information_schema.table_privileges
                    WHERE table_schema = 'public'
                      AND table_name = 'coding_problem_solutions'
                      AND grantee IN ('PUBLIC', 'assessment_student', 'assessment_faculty', 'assessment_worker', 'assessment_proc_owner')""")) {
                assertTrue(rs.next());
                assertEquals(0, rs.getInt(1));
            }
        }
    }

    @Test
    void upgradesV7DatabaseAndEnforcesHiddenTestsWorkerValidationAndPublishTriggers() throws Exception {
        bootstrapRolesAndSchema(PG_UPGRADE);
        Flyway.configure()
                .dataSource(PG_UPGRADE.getJdbcUrl(), "assessment_migrator", MIGRATOR_PASS)
                .locations("classpath:db/migration/common", "classpath:db/migration/postgresql")
                .target("7")
                .baselineOnMigrate(false)
                .load()
                .migrate();
        applyPostMigrationDbaScripts(PG_UPGRADE, false);

        UUID adminId = UUID.randomUUID();
        UUID facId = UUID.randomUUID();
        UUID stuId = UUID.randomUUID();
        UUID courseId = UUID.randomUUID();
        UUID versionId = UUID.randomUUID();
        UUID ch1Id = UUID.randomUUID();
        UUID lesson1Id = UUID.randomUUID();
        UUID quizAssId = UUID.randomUUID();
        UUID q1Id = UUID.randomUUID();
        UUID probId = UUID.randomUUID();
        UUID codingAssId = UUID.randomUUID();
        UUID pubTcId = UUID.randomUUID();
        UUID hidTcId = UUID.randomUUID();

        // Seed existing V7 records
        try (Connection dba = DriverManager.getConnection(
                     PG_UPGRADE.getJdbcUrl(), PG_UPGRADE.getUsername(), PG_UPGRADE.getPassword());
             Statement st = dba.createStatement()) {
            st.execute("INSERT INTO public.users (id, name, email, password_hash, role, status, must_change_password, created_at, updated_at) VALUES "
                    + "('" + adminId + "', 'Admin', 'v8adm@uni.edu', 'h', 'ADMIN', 'ACTIVE', FALSE, NOW(), NOW()),"
                    + "('" + facId + "', 'Faculty', 'v8fac@uni.edu', 'h', 'FACULTY', 'ACTIVE', FALSE, NOW(), NOW()),"
                    + "('" + stuId + "', 'Student', 'v8stu@uni.edu', 'h', 'STUDENT', 'ACTIVE', FALSE, NOW(), NOW())");
            st.execute("INSERT INTO public.courses (id, code, title, owner_admin_user_id, creation_source, status) VALUES "
                    + "('" + courseId + "', 'CS-V8', 'AI Course Studio', '" + adminId + "', 'AI_GENERATED', 'ACTIVE')");
            st.execute("INSERT INTO public.course_versions (id, course_id, version_number, title, creation_source, review_status, status, created_by_user_id) VALUES "
                    + "('" + versionId + "', '" + courseId + "', 1, 'AI v1', 'AI_GENERATED', 'PENDING_REVIEW', 'DRAFT', '" + adminId + "')");
            st.execute("INSERT INTO public.course_edit_permissions (id, course_id, course_version_id, faculty_user_id, granted_by_admin_user_id, status) VALUES "
                    + "(gen_random_uuid(), '" + courseId + "', '" + versionId + "', '" + facId + "', '" + adminId + "', 'ACTIVE')");
            st.execute("INSERT INTO public.chapters (id, course_version_id, lineage_id, chapter_order, title) VALUES "
                    + "('" + ch1Id + "', '" + versionId + "', gen_random_uuid(), 1, 'Ch 1 Algorithms')");
            st.execute("INSERT INTO public.lessons (id, chapter_id, lesson_order, title, content_markdown) VALUES "
                    + "('" + lesson1Id + "', '" + ch1Id + "', 1, 'L1 Intro', 'Body text')");
            st.execute("INSERT INTO public.coding_problems (id, chapter_id, title, prompt_markdown, starter_code, passing_score_percent, created_by_user_id, created_at, updated_at) VALUES "
                    + "('" + probId + "', '" + ch1Id + "', 'Two Sum', 'Solve', 'public class Main { public static void main(String[] args) {} }', 70, '" + adminId + "', NOW(), NOW())");
            st.execute("INSERT INTO public.coding_test_cases (id, problem_id, case_order, is_public, input_data, expected_output, weight, created_at) VALUES "
                    + "('" + pubTcId + "', '" + probId + "', 1, TRUE, 'pub_in', 'pub_out', 40, NOW()),"
                    + "('" + hidTcId + "', '" + probId + "', 2, FALSE, 'CONFIDENTIAL_HIDDEN_IN', 'CONFIDENTIAL_HIDDEN_OUT', 60, NOW())");
            st.execute("INSERT INTO public.assessments (id, course_version_id, chapter_id, assessment_type, title, passing_score_percent, is_required, is_active, coding_problem_id) VALUES "
                    + "('" + quizAssId + "', '" + versionId + "', '" + ch1Id + "', 'QUIZ', 'Ch1 Quiz', 70, TRUE, TRUE, NULL),"
                    + "('" + codingAssId + "', '" + versionId + "', '" + ch1Id + "', 'CODING', 'Ch1 Code', 70, TRUE, TRUE, '" + probId + "')");
            st.execute("INSERT INTO public.assessment_questions (id, assessment_id, question_order, question_type, prompt_markdown, points, is_active) VALUES "
                    + "('" + q1Id + "', '" + quizAssId + "', 1, 'SINGLE_CHOICE', 'Select best answer', 10, TRUE)");
            st.execute("INSERT INTO public.question_options (id, question_id, option_order, option_text, is_correct, is_active) VALUES "
                    + "(gen_random_uuid(), '" + q1Id + "', 1, 'Opt A', TRUE, TRUE),"
                    + "(gen_random_uuid(), '" + q1Id + "', 2, 'Opt B', FALSE, TRUE),"
                    + "(gen_random_uuid(), '" + q1Id + "', 3, 'Opt C', FALSE, TRUE),"
                    + "(gen_random_uuid(), '" + q1Id + "', 4, 'Opt D', FALSE, TRUE)");
        }

        // Upgrade V7 -> V8
        var upgradeRes = Flyway.configure()
                .dataSource(PG_UPGRADE.getJdbcUrl(), "assessment_migrator", MIGRATOR_PASS)
                .locations("classpath:db/migration/common", "classpath:db/migration/postgresql")
                .target("8")
                .baselineOnMigrate(false)
                .load()
                .migrate();
        assertEquals(1, upgradeRes.migrationsExecuted);
        assertEquals("8", upgradeRes.targetSchemaVersion);

        // Run post-V8 DBA verification script cleanly
        applyPostV8DbaScript(PG_UPGRADE);

        // Prepare AI-generated review state & ADMIN_VALIDATION submission via assessment_app
        UUID adminValSubId = UUID.randomUUID();
        try (Connection app = DriverManager.getConnection(PG_UPGRADE.getJdbcUrl(), "assessment_app", APP_PASS);
             Statement st = app.createStatement()) {
            st.execute("INSERT INTO public.coding_problem_solutions (problem_id, reference_solution_code, updated_by_user_id) VALUES "
                    + "('" + probId + "', 'public class Main { public static void main(String[] args) { System.out.println(\"42\"); } }', '" + adminId + "')");
            st.execute("UPDATE public.chapters SET review_status = 'PENDING_REVIEW' WHERE id = '" + ch1Id + "'");
            st.execute("UPDATE public.lessons SET review_status = 'PENDING_REVIEW' WHERE id = '" + lesson1Id + "'");
            st.execute("UPDATE public.assessments SET review_status = 'PENDING_REVIEW' WHERE course_version_id = '" + versionId + "'");
            st.execute("UPDATE public.coding_problems SET validation_status = 'UNVALIDATED' WHERE id = '" + probId + "'");

            // Insert multi-source job + source record
            UUID jobId = UUID.randomUUID();
            st.execute("INSERT INTO public.ai_generation_jobs (id, target_course_version_id, requested_by_user_id, job_scope, source_type, source_text, status, current_stage, chapters_planned, chapters_completed) VALUES "
                    + "('" + jobId + "', '" + versionId + "', '" + adminId + "', 'FULL_COURSE_DRAFT', 'MULTI_SOURCE_COURSE', 'Syllabus unit 1', 'COMPLETED', 'PREPARING_REVIEW_STUDIO', 1, 1)");
            st.execute("INSERT INTO public.ai_generation_job_sources (id, job_id, source_order, source_role, source_type, sanitized_filename, file_sha256, unit_count, extracted_char_count, extracted_text) VALUES "
                    + "(gen_random_uuid(), '" + jobId + "', 1, 'SYLLABUS', 'DOCX_UPLOAD', 'syllabus.docx', '" + "a".repeat(64) + "', 2, 100, 'Unit 1')");

            // App can insert ADMIN_VALIDATION submission & execution job with NULL offering_id
            st.execute("INSERT INTO public.coding_submissions (id, problem_id, student_user_id, submission_kind, file_name, source_code, status, submitted_at) VALUES "
                    + "('" + adminValSubId + "', '" + probId + "', '" + adminId + "', 'ADMIN_VALIDATION', 'Main.java', 'public class Main { public static void main(String[] args) {} }', 'QUEUED', NOW())");
            st.execute("INSERT INTO public.execution_jobs (id, submission_id, status, attempt_count, max_attempts, fencing_token, cancel_requested, created_at, updated_at) VALUES "
                    + "(gen_random_uuid(), '" + adminValSubId + "', 'PENDING', 0, 2, 0, FALSE, NOW(), NOW())");
        }

        // 1. Faculty confidentiality: cannot read coding_problem_solutions, cannot see hidden test cases (only public), cannot see ADMIN_VALIDATION submissions
        try (Connection fac = DriverManager.getConnection(PG_UPGRADE.getJdbcUrl(), "assessment_faculty", FACULTY_PASS)) {
            fac.setAutoCommit(false);
            bindActor(fac, facId, "assessment_faculty");
            try (Statement st = fac.createStatement()) {
                assertSqlStateInTx(fac, "42501", () -> st.executeQuery("SELECT reference_solution_code FROM public.coding_problem_solutions"));
                try (ResultSet rs = st.executeQuery("SELECT is_public, input_data FROM public.coding_test_cases WHERE problem_id = '" + probId + "'")) {
                    assertTrue(rs.next());
                    assertTrue(rs.getBoolean(1));
                    assertEquals("pub_in", rs.getString(2));
                    assertThat(rs.next()).isFalse(); // hidden case excluded!
                }
                assertSingleCount(st, "SELECT count(*) FROM public.coding_submissions WHERE id = '" + adminValSubId + "'", 0);
            }
            fac.rollback();
        }

        // 2. Student confidentiality: cannot read coding_problem_solutions or ADMIN_VALIDATION submissions
        try (Connection stu = DriverManager.getConnection(PG_UPGRADE.getJdbcUrl(), "assessment_student", STUDENT_PASS)) {
            stu.setAutoCommit(false);
            bindActor(stu, stuId, "assessment_student");
            try (Statement st = stu.createStatement()) {
                assertSqlStateInTx(stu, "42501", () -> st.executeQuery("SELECT reference_solution_code FROM public.coding_problem_solutions"));
                assertSingleCount(st, "SELECT count(*) FROM public.coding_submissions WHERE id = '" + adminValSubId + "'", 0);
            }
            stu.rollback();
        }

        // 3. Publication trigger blocks publishing while chapter/lessons/assessments are PENDING_REVIEW or coding problem is UNVALIDATED
        try (Connection app = DriverManager.getConnection(PG_UPGRADE.getJdbcUrl(), "assessment_app", APP_PASS);
             Statement st = app.createStatement()) {
            SQLException unapprovedCh = assertThrows(SQLException.class, () -> st.executeUpdate(
                    "UPDATE public.course_versions SET status = 'PUBLISHED', review_status = 'APPROVED', published_by_admin_user_id = '" + adminId + "', published_at = NOW() WHERE id = '" + versionId + "'"));
            assertThat(unapprovedCh.getSQLState()).isEqualTo("P0001");

            // Approve chapter/lessons/assessments, still UNVALIDATED coding -> trigger blocks publish!
            st.executeUpdate("UPDATE public.chapters SET review_status = 'APPROVED' WHERE id = '" + ch1Id + "'");
            st.executeUpdate("UPDATE public.lessons SET review_status = 'APPROVED' WHERE id = '" + lesson1Id + "'");
            st.executeUpdate("UPDATE public.assessments SET review_status = 'APPROVED' WHERE course_version_id = '" + versionId + "'");

            SQLException unvalidatedCode = assertThrows(SQLException.class, () -> st.executeUpdate(
                    "UPDATE public.course_versions SET status = 'PUBLISHED', review_status = 'APPROVED', published_by_admin_user_id = '" + adminId + "', published_at = NOW() WHERE id = '" + versionId + "'"));
            assertThat(unvalidatedCode.getSQLState()).isEqualTo("P0001");
            assertThat(unvalidatedCode.getMessage()).contains("worker validation");

            // Worker records test case result (execution_time_ms) for the ADMIN_VALIDATION submission,
            // then AiCourseStudioJdbcRepository (assessment_app) loads Review Studio chapters & validation case results cleanly.
            try (Connection wrk = DriverManager.getConnection(PG_UPGRADE.getJdbcUrl(), "assessment_worker", WORKER_PASS);
                 Statement wst = wrk.createStatement()) {
                wst.executeUpdate("INSERT INTO public.coding_test_case_results (id, submission_id, test_case_id, case_order, is_public, weight, outcome, passed, execution_time_ms, actual_output_excerpt) VALUES "
                        + "(gen_random_uuid(), '" + adminValSubId + "', '" + pubTcId + "', 1, TRUE, 40, 'PASSED', TRUE, 24, 'pub_out')");
            }
            st.executeUpdate("UPDATE public.coding_problems SET validation_status = 'QUEUED', validation_stage = 'STARTER_COMPILE', starter_validation_submission_id = '" + adminValSubId + "' WHERE id = '" + probId + "'");

            DriverManagerDataSource appDs = new DriverManagerDataSource(PG_UPGRADE.getJdbcUrl(), "assessment_app", APP_PASS);
            AiCourseStudioJdbcRepository aiRepo = new AiCourseStudioJdbcRepository(new JdbcTemplate(appDs), new ObjectMapper());
            List<AiCourseStudioDtos.ReviewStudioChapterDto> reviewChapters = aiRepo.loadReviewChapters(versionId);
            assertThat(reviewChapters).hasSize(1);
            AiCourseStudioDtos.ReviewStudioCodingProblemDto loadedCoding = reviewChapters.get(0).assessments().stream()
                    .filter(a -> "CODING".equals(a.assessmentType()))
                    .findFirst()
                    .orElseThrow()
                    .codingProblem();
            assertThat(loadedCoding).isNotNull();
            assertThat(loadedCoding.validationStatus()).isEqualTo("QUEUED");
            assertThat(loadedCoding.latestValidationResults()).hasSize(1);
            assertThat(loadedCoding.latestValidationResults().get(0).outcome()).isEqualTo("PASSED");
            assertThat(loadedCoding.latestValidationResults().get(0).durationMs()).isEqualTo(24);
            assertThat(loadedCoding.publicTestCases()).hasSize(1);
            assertThat(loadedCoding.hiddenTestCases()).hasSize(1);

            // Verify real PostgreSQL execution_jobs lookup and stale retry supersession queries for assessment_app
            var jobSnap = aiRepo.findValidationExecutionJob(adminValSubId).orElseThrow();
            assertThat(jobSnap.status()).isEqualTo("PENDING");
            assertThat(jobSnap.dbNow()).isNotNull();
            assertThat(aiRepo.supersedeStaleInflightValidation(probId)).isEqualTo(1);
            assertThat(aiRepo.findInflightAdminValidationSubmission(probId)).isEmpty();
            assertThat(aiRepo.findValidationExecutionJob(adminValSubId).orElseThrow().status()).isEqualTo("CANCELLED");

            // Mark coding problem VALID -> publish succeeds!
            st.executeUpdate("UPDATE public.coding_problems SET validation_status = 'VALID' WHERE id = '" + probId + "'");
            assertEquals(1, st.executeUpdate(
                    "UPDATE public.course_versions SET status = 'PUBLISHED', review_status = 'APPROVED', published_by_admin_user_id = '" + adminId + "', published_at = NOW() WHERE id = '" + versionId + "'"));

            // Reference solution is now immutable after publication!
            SQLException publishedSolMutation = assertThrows(SQLException.class, () -> st.executeUpdate(
                    "UPDATE public.coding_problem_solutions SET reference_solution_code = 'public class Main { public static void main(String[] a) {} }' WHERE problem_id = '" + probId + "'"));
            assertThat(publishedSolMutation.getSQLState()).isEqualTo("42501");
        }
    }

    @FunctionalInterface
    private interface SqlWork {
        void run() throws Exception;
    }

    private static void assertSqlStateInTx(Connection conn, String expectedSqlState, SqlWork work) throws Exception {
        try (Statement sp = conn.createStatement()) {
            sp.execute("SAVEPOINT v8_sp");
        }
        SQLException thrown = assertThrows(SQLException.class, work::run);
        assertThat(thrown.getSQLState()).isEqualTo(expectedSqlState);
        try (Statement sp = conn.createStatement()) {
            sp.execute("ROLLBACK TO SAVEPOINT v8_sp");
        }
    }

    private static void assertSingleCount(Statement st, String sql, long expected) throws Exception {
        try (ResultSet rs = st.executeQuery(sql)) {
            assertTrue(rs.next());
            assertEquals(expected, rs.getLong(1), "Unexpected count for: " + sql);
        }
    }

    private static void bindActor(Connection conn, UUID actorId, String dbRole) throws Exception {
        long iat = System.currentTimeMillis();
        long exp = iat + 10_000L;
        String sid = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                .digest(("sess-" + actorId).getBytes(StandardCharsets.UTF_8)));
        String payload = "v1|kid=1|sub=" + actorId + "|role=" + dbRole + "|db=" + PG_UPGRADE.getDatabaseName()
                + "|sid=" + sid + "|iat=" + iat + "|exp=" + exp + "|nonce=" + UUID.randomUUID();
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(SIGNING_KEY, "HmacSHA256"));
        String token = payload + "." + HexFormat.of().formatHex(mac.doFinal(payload.getBytes(StandardCharsets.UTF_8)));

        String fn = "assessment_student".equals(dbRole)
                ? "security_internal.fn_bind_student_read_context"
                : "security_internal.fn_bind_faculty_read_context";
        try (PreparedStatement ps = conn.prepareStatement("SELECT " + fn + "(?)")) {
            ps.setString(1, token);
            ps.execute();
        }
    }

    private static void bootstrapRolesAndSchema(PostgreSQLContainer<?> pg) throws Exception {
        try (Connection dba = DriverManager.getConnection(pg.getJdbcUrl(), pg.getUsername(), pg.getPassword());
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
    }

    private static void applyPostMigrationDbaScripts(PostgreSQLContainer<?> pg, boolean includePostV8) throws Exception {
        try (Connection dba = DriverManager.getConnection(pg.getJdbcUrl(), pg.getUsername(), pg.getPassword());
             Statement st = dba.createStatement()) {
            st.execute(readResource("/db/dba/post_v3_transfer_proc_ownership.sql"));
            st.execute(readResource("/db/dba/post_v4_transfer_proc_ownership.sql"));
            st.execute(readResource("/db/dba/post_v5_transfer_proc_ownership.sql"));
            if (includePostV8) {
                st.execute(readResource("/db/dba/post_v8_transfer_proc_ownership.sql"));
            }
            try (PreparedStatement ps = dba.prepareStatement(
                    "INSERT INTO security_internal.signing_keys (key_version, key_secret, status) VALUES (1, ?, 'ACTIVE')")) {
                ps.setBytes(1, SIGNING_KEY);
                ps.executeUpdate();
            }
        }
    }

    private static void applyPostV8DbaScript(PostgreSQLContainer<?> pg) throws Exception {
        try (Connection dba = DriverManager.getConnection(pg.getJdbcUrl(), pg.getUsername(), pg.getPassword());
             Statement st = dba.createStatement()) {
            st.execute(readResource("/db/dba/post_v8_transfer_proc_ownership.sql"));
        }
    }

    private static String readResource(String path) throws Exception {
        try (var in = V8AiFirstCourseStudioSchemaIT.class.getResourceAsStream(path)) {
            if (in == null) {
                throw new IllegalStateException("Missing resource " + path);
            }
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }
}
