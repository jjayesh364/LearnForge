package com.assessment.platform;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.assessment.platform.repository.StudentLearningJdbcRepository;
import com.assessment.platform.security.DbAssertionProperties;
import com.assessment.platform.security.DbAssertionSigner;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.SecureRandom;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.Statement;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@Testcontainers(disabledWithoutDocker = true)
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class V12OnlineCompilerGradingPersistenceIT {

    private static final String MIGRATOR_PW = "migv12_" + UUID.randomUUID().toString().replace("-", "");
    private static final String APP_PW = "appv12_" + UUID.randomUUID().toString().replace("-", "");
    private static final String STUDENT_PW = "stuv12_" + UUID.randomUUID().toString().replace("-", "");
    private static final String FACULTY_PW = "facv12_" + UUID.randomUUID().toString().replace("-", "");
    private static final String WORKER_PW = "wrkv12_" + UUID.randomUUID().toString().replace("-", "");
    private static final String HMAC_KEY_B64;

    static {
        byte[] raw = new byte[32];
        new SecureRandom().nextBytes(raw);
        HMAC_KEY_B64 = Base64.getEncoder().encodeToString(raw);
    }

    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine")
            .withDatabaseName("assessment_platform_v12_it")
            .withUsername("postgres")
            .withPassword("postgres_v12_it");

    private static final UUID ADMIN_ID = UUID.randomUUID();
    private static final UUID STUDENT_A_ID = UUID.randomUUID();
    private static final UUID STUDENT_B_ID = UUID.randomUUID();
    private static final UUID COURSE_ID = UUID.randomUUID();
    private static final UUID VERSION_ID = UUID.randomUUID();
    private static final UUID CHAPTER_ID = UUID.randomUUID();
    private static final UUID PROBLEM_ID = UUID.randomUUID();
    private static final UUID OTHER_PROBLEM_ID = UUID.randomUUID();
    private static final UUID PUB_CASE_ID = UUID.randomUUID();
    private static final UUID HID_CASE_ID = UUID.randomUUID();
    private static final UUID FOREIGN_CASE_ID = UUID.randomUUID();
    private static final UUID ASSESSMENT_ID = UUID.randomUUID();
    private static final UUID OFFERING_ID = UUID.randomUUID();
    private static final UUID OFFERING_VERSION_ID = UUID.randomUUID();
    private static final UUID ENROLLMENT_A_ID = UUID.randomUUID();
    private static final UUID ENROLLMENT_B_ID = UUID.randomUUID();

    private static DbAssertionSigner signer;
    private static StudentLearningJdbcRepository repo;

    @BeforeAll
    static void setupDatabase() throws Exception {
        try (Connection c = DriverManager.getConnection(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
             Statement s = c.createStatement()) {
            createRole(s, "assessment_migrator", MIGRATOR_PW);
            createRole(s, "assessment_app", APP_PW);
            createRole(s, "assessment_student", STUDENT_PW);
            createRole(s, "assessment_faculty", FACULTY_PW);
            createRole(s, "assessment_worker", WORKER_PW);
            s.execute("CREATE ROLE assessment_proc_owner NOLOGIN NOINHERIT NOSUPERUSER NOBYPASSRLS");
            s.execute("REVOKE CREATE ON SCHEMA public FROM PUBLIC");
            s.execute("GRANT USAGE, CREATE ON SCHEMA public TO assessment_migrator");
            s.execute("GRANT USAGE ON SCHEMA public TO assessment_app, assessment_student, assessment_faculty, assessment_worker, assessment_proc_owner");
            s.execute("CREATE SCHEMA security_internal AUTHORIZATION assessment_migrator");
            s.execute("REVOKE ALL ON SCHEMA security_internal FROM PUBLIC");
            s.execute("GRANT USAGE ON SCHEMA security_internal TO assessment_app, assessment_student, assessment_faculty, assessment_proc_owner");
            s.execute("CREATE EXTENSION pgcrypto WITH SCHEMA security_internal");
            s.execute("REVOKE ALL ON ALL FUNCTIONS IN SCHEMA security_internal FROM PUBLIC");
            s.execute("GRANT EXECUTE ON FUNCTION security_internal.hmac(bytea, bytea, text) TO assessment_proc_owner");
        }

        Flyway.configure()
                .dataSource(POSTGRES.getJdbcUrl(), "assessment_migrator", MIGRATOR_PW)
                .locations("classpath:db/migration/common", "classpath:db/migration/postgresql")
                .load()
                .migrate();

        // Transfer routine ownership to assessment_proc_owner using DBA scripts
        try (Connection c = DriverManager.getConnection(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
             Statement s = c.createStatement()) {
            for (String script : List.of(
                    "post_v3_transfer_proc_ownership.sql",
                    "post_v4_transfer_proc_ownership.sql",
                    "post_v5_transfer_proc_ownership.sql",
                    "post_v8_transfer_proc_ownership.sql",
                    "post_v12_transfer_proc_ownership.sql")) {
                String sql = Files.readString(Path.of("src/main/resources/db/dba", script));
                s.execute(sql);
            }
            // Seed HMAC signing key
            s.execute("ALTER TABLE security_internal.signing_keys DISABLE ROW LEVEL SECURITY");
            s.execute("INSERT INTO security_internal.signing_keys (key_version, key_secret, status) "
                    + "VALUES (1, decode('" + HMAC_KEY_B64 + "', 'base64'), 'ACTIVE')");
            s.execute("ALTER TABLE security_internal.signing_keys ENABLE ROW LEVEL SECURITY");
        }

        // Seed test curriculum, offering, enrollments, and coding test cases in disposable test DB
        try (Connection c = DriverManager.getConnection(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
             Statement s = c.createStatement()) {
            s.execute("INSERT INTO public.users (id, name, email, password_hash, role, status, must_change_password, created_at, updated_at) VALUES "
                    + "('" + ADMIN_ID + "', 'Admin', 'admin@v12.test', 'h', 'ADMIN', 'ACTIVE', FALSE, NOW(), NOW()), "
                    + "('" + STUDENT_A_ID + "', 'Student A', 'stua@v12.test', 'h', 'STUDENT', 'ACTIVE', FALSE, NOW(), NOW()), "
                    + "('" + STUDENT_B_ID + "', 'Student B', 'stub@v12.test', 'h', 'STUDENT', 'ACTIVE', FALSE, NOW(), NOW())");

            s.execute("INSERT INTO public.courses (id, code, title, description, owner_admin_user_id) VALUES "
                    + "('" + COURSE_ID + "', 'CS120', 'V12 Test Course', 'Desc', '" + ADMIN_ID + "')");

            s.execute("INSERT INTO public.course_versions (id, course_id, version_number, title, status, created_by_user_id) VALUES "
                    + "('" + VERSION_ID + "', '" + COURSE_ID + "', 1, 'V1', 'DRAFT', '" + ADMIN_ID + "')");

            s.execute("INSERT INTO public.chapters (id, course_version_id, lineage_id, chapter_order, title, summary) VALUES "
                    + "('" + CHAPTER_ID + "', '" + VERSION_ID + "', '" + CHAPTER_ID + "', 1, 'Ch 1', 'Sum')");

            s.execute("INSERT INTO public.coding_problems (id, chapter_id, title, prompt_markdown, starter_code, passing_score_percent, time_limit_ms, memory_limit_mb, created_by_user_id, created_at, updated_at) VALUES "
                    + "('" + PROBLEM_ID + "', '" + CHAPTER_ID + "', 'Add', 'Prompt', 'class Main {}', 70, 2000, 256, '" + ADMIN_ID + "', NOW(), NOW()), "
                    + "('" + OTHER_PROBLEM_ID + "', '" + CHAPTER_ID + "', 'Other', 'Prompt', 'class Main {}', 70, 2000, 256, '" + ADMIN_ID + "', NOW(), NOW())");

            s.execute("INSERT INTO public.coding_test_cases (id, problem_id, case_order, is_public, input_data, expected_output, weight, created_at) VALUES "
                    + "('" + PUB_CASE_ID + "', '" + PROBLEM_ID + "', 1, TRUE, '2 3', '5', 40, NOW()), "
                    + "('" + HID_CASE_ID + "', '" + PROBLEM_ID + "', 2, FALSE, 'SECRET_7_8', 'SECRET_15', 60, NOW()), "
                    + "('" + FOREIGN_CASE_ID + "', '" + OTHER_PROBLEM_ID + "', 1, TRUE, '1', '1', 100, NOW())");

            UUID quizAssessmentId = UUID.randomUUID();
            UUID questionId = UUID.randomUUID();
            UUID optionId = UUID.randomUUID();
            s.execute("INSERT INTO public.assessments (id, course_version_id, chapter_id, assessment_type, title, instructions_markdown, passing_score_percent, is_required, is_active, coding_problem_id) VALUES "
                    + "('" + ASSESSMENT_ID + "', '" + VERSION_ID + "', '" + CHAPTER_ID + "', 'CODING', 'Lab 1', 'Solve', 70, TRUE, TRUE, '" + PROBLEM_ID + "'), "
                    + "('" + quizAssessmentId + "', '" + VERSION_ID + "', '" + CHAPTER_ID + "', 'QUIZ', 'Quiz 1', 'Quiz', 70, TRUE, TRUE, NULL)");
            s.execute("INSERT INTO public.assessment_questions (id, assessment_id, question_order, question_type, prompt_markdown, points, is_active) VALUES "
                    + "('" + questionId + "', '" + quizAssessmentId + "', 1, 'SINGLE_CHOICE', 'Q1', 1.00, TRUE)");
            s.execute("INSERT INTO public.question_options (id, question_id, option_order, option_text, is_correct, is_active) VALUES "
                    + "('" + optionId + "', '" + questionId + "', 1, 'Opt 1', TRUE, TRUE)");

            s.execute("UPDATE public.course_versions SET status = 'PUBLISHED', published_by_admin_user_id = '" + ADMIN_ID + "', published_at = NOW() WHERE id = '" + VERSION_ID + "'");

            c.setAutoCommit(false);
            s.execute("SET CONSTRAINTS ALL DEFERRED");
            s.execute("INSERT INTO public.course_offerings (id, course_id, current_offering_version_id, title, academic_term, created_by_user_id, created_by_role, status) VALUES "
                    + "('" + OFFERING_ID + "', '" + COURSE_ID + "', '" + OFFERING_VERSION_ID + "', 'Sec A', 'Fall 2026', '" + ADMIN_ID + "', 'ADMIN', 'ACTIVE')");

            s.execute("INSERT INTO public.course_offering_versions (id, offering_id, course_id, course_version_id, assignment_sequence, status, assigned_by_user_id) VALUES "
                    + "('" + OFFERING_VERSION_ID + "', '" + OFFERING_ID + "', '" + COURSE_ID + "', '" + VERSION_ID + "', 1, 'ACTIVE', '" + ADMIN_ID + "')");
            c.commit();
            c.setAutoCommit(true);

            s.execute("INSERT INTO public.course_offering_enrollments (id, offering_id, course_id, student_user_id, status) VALUES "
                    + "('" + ENROLLMENT_A_ID + "', '" + OFFERING_ID + "', '" + COURSE_ID + "', '" + STUDENT_A_ID + "', 'ACTIVE'), "
                    + "('" + ENROLLMENT_B_ID + "', '" + OFFERING_ID + "', '" + COURSE_ID + "', '" + STUDENT_B_ID + "', 'ACTIVE')");
        }

        DbAssertionProperties props = new DbAssertionProperties();
        props.setEnabled(true);
        props.setActiveKeyVersion(1);
        props.setDatabaseName("assessment_platform_v12_it");
        props.setHmacKeys(Map.of("1", HMAC_KEY_B64));
        signer = new DbAssertionSigner(props);
        repo = new StudentLearningJdbcRepository(new ObjectMapper());
    }

    private static void createRole(Statement s, String role, String password) throws Exception {
        s.execute("CREATE ROLE " + role + " LOGIN PASSWORD '" + password + "' NOSUPERUSER NOCREATEDB NOCREATEROLE NOINHERIT");
    }

    private static <T> T inStudentWriteTx(UUID studentId, java.util.function.Function<JdbcTemplate, T> fn) {
        try (Connection c = DriverManager.getConnection(POSTGRES.getJdbcUrl(), "assessment_student", STUDENT_PW)) {
            c.setAutoCommit(false);
            JdbcTemplate jdbc = new JdbcTemplate(new SingleConnectionDataSource(c, true));
            try {
                String assertion = signer.signForStudent(
                        studentId, "assessment_platform_v12_it", UUID.randomUUID().toString());
                jdbc.queryForObject("SELECT security_internal.fn_bind_student_context(?)", Object.class, assertion);
                T res = fn.apply(jdbc);
                c.commit();
                return res;
            } catch (RuntimeException | Error ex) {
                c.rollback();
                throw ex;
            }
        } catch (RuntimeException ex) {
            throw ex;
        } catch (Exception ex) {
            throw new RuntimeException(ex);
        }
    }

    @Test
    @Order(1)
    void validPartialZeroDuplicateAndHiddenTestConfidentialityWorkEndToEnd() throws Exception {
        // 1) Valid 100% grading (even if caller passes FAILED, DB independently computes 100 >= 70 -> PASSED)
        UUID sub1 = inStudentWriteTx(STUDENT_A_ID, jdbc -> {
            UUID id = repo.enqueueCodingSubmission(jdbc, OFFERING_ID, ASSESSMENT_ID, "Main.java", "class Main {}", UUID.randomUUID());
            Instant now = Instant.now();
            repo.persistOnlineCompilerSubmissionResult(
                    jdbc, id, "FAILED", "javac ok", 0, 0, 0, 0, 0, false, now, now,
                    List.of(
                            new StudentLearningJdbcRepository.CodingTestCaseResultInsert(PUB_CASE_ID, 1, true, 40, "PASSED", true, 12, 0, "5", null),
                            new StudentLearningJdbcRepository.CodingTestCaseResultInsert(HID_CASE_ID, 2, false, 60, "PASSED", true, 15, 0, "SECRET_LEAK", "SECRET_ERR")),
                    "COMPLETED", null);
            return id;
        });

        // Verify submission, execution_job, audit_log, and hidden test confidentiality
        try (Connection c = DriverManager.getConnection(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword())) {
            JdbcTemplate mig = new JdbcTemplate(new SingleConnectionDataSource(c, true));
            var subRow = mig.queryForMap("SELECT status, score_percent, passed, earned_weight, total_weight FROM public.coding_submissions WHERE id = ?", sub1);
            assertThat(subRow.get("status")).isEqualTo("PASSED");
            assertThat(subRow.get("score_percent")).isEqualTo(100);
            assertThat(subRow.get("passed")).isEqualTo(true);
            assertThat(subRow.get("earned_weight")).isEqualTo(100);
            assertThat(subRow.get("total_weight")).isEqualTo(100);

            var jobRow = mig.queryForMap("SELECT status FROM public.execution_jobs WHERE submission_id = ?", sub1);
            assertThat(jobRow.get("status")).isEqualTo("COMPLETED");

            Integer auditCnt = mig.queryForObject(
                    "SELECT COUNT(*) FROM public.audit_logs WHERE action = 'CODING_SUBMISSION_GRADED' AND entity_id = ?",
                    Integer.class, sub1.toString());
            assertThat(auditCnt).isEqualTo(1);

            var hidRow = mig.queryForMap(
                    "SELECT is_public, actual_output_excerpt, error_excerpt FROM public.coding_test_case_results WHERE submission_id = ? AND test_case_id = ?",
                    sub1, HID_CASE_ID);
            assertThat(hidRow.get("is_public")).isEqualTo(false);
            assertThat(hidRow.get("actual_output_excerpt")).isNull();
            assertThat(hidRow.get("error_excerpt")).isNull();
        }

        // Duplicate request on already-finalized submission returns cleanly without modifying score or inserting duplicate rows
        inStudentWriteTx(STUDENT_A_ID, jdbc -> {
            Instant now = Instant.now();
            repo.persistOnlineCompilerSubmissionResult(
                    jdbc, sub1, "FAILED", "overwrite attempt", 0, 2, 0, 100, 0, false, now, now,
                    List.of(
                            new StudentLearningJdbcRepository.CodingTestCaseResultInsert(PUB_CASE_ID, 1, true, 40, "WRONG_ANSWER", false, 12, 0, "0", null),
                            new StudentLearningJdbcRepository.CodingTestCaseResultInsert(HID_CASE_ID, 2, false, 60, "WRONG_ANSWER", false, 15, 0, null, null)),
                    "DEAD_LETTER", "SPOOF");
            return null;
        });

        try (Connection c = DriverManager.getConnection(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword())) {
            JdbcTemplate mig = new JdbcTemplate(new SingleConnectionDataSource(c, true));
            assertThat(mig.queryForObject("SELECT status FROM public.coding_submissions WHERE id = ?", String.class, sub1))
                    .isEqualTo("PASSED");
            assertThat(mig.queryForObject("SELECT COUNT(*) FROM public.coding_test_case_results WHERE submission_id = ?", Integer.class, sub1))
                    .isEqualTo(2);
        }

        // 2) Partial scoring (40/100 < 70 -> FAILED)
        UUID sub2 = inStudentWriteTx(STUDENT_A_ID, jdbc -> {
            UUID id = repo.enqueueCodingSubmission(jdbc, OFFERING_ID, ASSESSMENT_ID, "Main.java", "class Main {}", UUID.randomUUID());
            Instant now = Instant.now();
            repo.persistOnlineCompilerSubmissionResult(
                    jdbc, id, "FAILED", null, 1, 2, 40, 100, 40, false, now, now,
                    List.of(
                            new StudentLearningJdbcRepository.CodingTestCaseResultInsert(PUB_CASE_ID, 1, true, 40, "PASSED", true, 10, 0, "5", null),
                            new StudentLearningJdbcRepository.CodingTestCaseResultInsert(HID_CASE_ID, 2, false, 60, "WRONG_ANSWER", false, 11, 0, "999", null)),
                    "COMPLETED", null);
            return id;
        });
        try (Connection c = DriverManager.getConnection(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword())) {
            JdbcTemplate mig = new JdbcTemplate(new SingleConnectionDataSource(c, true));
            var row = mig.queryForMap("SELECT status, score_percent, passed FROM public.coding_submissions WHERE id = ?", sub2);
            assertThat(row.get("status")).isEqualTo("FAILED");
            assertThat(row.get("score_percent")).isEqualTo(40);
            assertThat(row.get("passed")).isEqualTo(false);
        }

        // 3) Zero scoring (0/100 -> FAILED)
        UUID sub3 = inStudentWriteTx(STUDENT_A_ID, jdbc -> {
            UUID id = repo.enqueueCodingSubmission(jdbc, OFFERING_ID, ASSESSMENT_ID, "Main.java", "class Main {}", UUID.randomUUID());
            Instant now = Instant.now();
            repo.persistOnlineCompilerSubmissionResult(
                    jdbc, id, "FAILED", null, 0, 2, 0, 100, 0, false, now, now,
                    List.of(
                            new StudentLearningJdbcRepository.CodingTestCaseResultInsert(PUB_CASE_ID, 1, true, 40, "WRONG_ANSWER", false, 10, 0, "0", null),
                            new StudentLearningJdbcRepository.CodingTestCaseResultInsert(HID_CASE_ID, 2, false, 60, "WRONG_ANSWER", false, 11, 0, "0", null)),
                    "COMPLETED", null);
            return id;
        });
        try (Connection c = DriverManager.getConnection(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword())) {
            JdbcTemplate mig = new JdbcTemplate(new SingleConnectionDataSource(c, true));
            assertThat(mig.queryForObject("SELECT score_percent FROM public.coding_submissions WHERE id = ?", Integer.class, sub3))
                    .isEqualTo(0);
        }
    }

    @Test
    @Order(2)
    void cancelledConcurrentOwnershipForeignTestAndRollbackAreEnforced() throws Exception {
        // 1) Cancelled submission must never be overwritten
        UUID cancelledSub = inStudentWriteTx(STUDENT_A_ID, jdbc -> {
            UUID id = repo.enqueueCodingSubmission(jdbc, OFFERING_ID, ASSESSMENT_ID, "Main.java", "class Main {}", UUID.randomUUID());
            assertThat(repo.cancelCodingSubmission(jdbc, id)).isTrue();
            Instant now = Instant.now();
            repo.persistOnlineCompilerSubmissionResult(
                    jdbc, id, "PASSED", null, 2, 2, 100, 100, 100, true, now, now,
                    List.of(
                            new StudentLearningJdbcRepository.CodingTestCaseResultInsert(PUB_CASE_ID, 1, true, 40, "PASSED", true, 10, 0, "5", null),
                            new StudentLearningJdbcRepository.CodingTestCaseResultInsert(HID_CASE_ID, 2, false, 60, "PASSED", true, 11, 0, null, null)),
                    "COMPLETED", null);
            return id;
        });
        try (Connection c = DriverManager.getConnection(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword())) {
            JdbcTemplate mig = new JdbcTemplate(new SingleConnectionDataSource(c, true));
            assertThat(mig.queryForObject("SELECT status FROM public.coding_submissions WHERE id = ?", String.class, cancelledSub))
                    .isEqualTo("CANCELLED");
        }

        // 2) Student B cannot grade Student A's submission
        UUID subA = inStudentWriteTx(STUDENT_A_ID, jdbc ->
                repo.enqueueCodingSubmission(jdbc, OFFERING_ID, ASSESSMENT_ID, "Main.java", "class Main {}", UUID.randomUUID()));

        assertThatThrownBy(() -> inStudentWriteTx(STUDENT_B_ID, jdbc -> {
            Instant now = Instant.now();
            repo.persistOnlineCompilerSubmissionResult(
                    jdbc, subA, "PASSED", null, 2, 2, 100, 100, 100, true, now, now,
                    List.of(
                            new StudentLearningJdbcRepository.CodingTestCaseResultInsert(PUB_CASE_ID, 1, true, 40, "PASSED", true, 10, 0, "5", null),
                            new StudentLearningJdbcRepository.CodingTestCaseResultInsert(HID_CASE_ID, 2, false, 60, "PASSED", true, 11, 0, null, null)),
                    "COMPLETED", null);
            return null;
        })).isInstanceOf(DataAccessException.class);

        // 3) Foreign test-case ID & duplicate test-case ID reject and roll back atomically (subA remains QUEUED)
        assertThatThrownBy(() -> inStudentWriteTx(STUDENT_A_ID, jdbc -> {
            Instant now = Instant.now();
            repo.persistOnlineCompilerSubmissionResult(
                    jdbc, subA, "PASSED", null, 2, 2, 100, 100, 100, true, now, now,
                    List.of(
                            new StudentLearningJdbcRepository.CodingTestCaseResultInsert(PUB_CASE_ID, 1, true, 40, "PASSED", true, 10, 0, "5", null),
                            new StudentLearningJdbcRepository.CodingTestCaseResultInsert(FOREIGN_CASE_ID, 2, true, 100, "PASSED", true, 11, 0, "1", null)),
                    "COMPLETED", null);
            return null;
        })).isInstanceOf(DataAccessException.class);

        assertThatThrownBy(() -> inStudentWriteTx(STUDENT_A_ID, jdbc -> {
            Instant now = Instant.now();
            repo.persistOnlineCompilerSubmissionResult(
                    jdbc, subA, "PASSED", null, 2, 2, 100, 100, 100, true, now, now,
                    List.of(
                            new StudentLearningJdbcRepository.CodingTestCaseResultInsert(PUB_CASE_ID, 1, true, 40, "PASSED", true, 10, 0, "5", null),
                            new StudentLearningJdbcRepository.CodingTestCaseResultInsert(PUB_CASE_ID, 1, true, 40, "PASSED", true, 10, 0, "5", null)),
                    "COMPLETED", null);
            return null;
        })).isInstanceOf(DataAccessException.class);

        try (Connection c = DriverManager.getConnection(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword())) {
            JdbcTemplate mig = new JdbcTemplate(new SingleConnectionDataSource(c, true));
            assertThat(mig.queryForObject("SELECT status FROM public.coding_submissions WHERE id = ?", String.class, subA))
                    .isEqualTo("QUEUED");
            assertThat(mig.queryForObject("SELECT COUNT(*) FROM public.coding_test_case_results WHERE submission_id = ?", Integer.class, subA))
                    .isEqualTo(0);
        }

        // 4) Concurrent grading race: two threads call fn_record_onlinecompiler_submission_result simultaneously
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<Void> f1 = pool.submit(() -> {
                ready.countDown();
                start.await();
                inStudentWriteTx(STUDENT_A_ID, jdbc -> {
                    Instant now = Instant.now();
                    repo.persistOnlineCompilerSubmissionResult(
                            jdbc, subA, "PASSED", null, 2, 2, 100, 100, 100, true, now, now,
                            List.of(
                                    new StudentLearningJdbcRepository.CodingTestCaseResultInsert(PUB_CASE_ID, 1, true, 40, "PASSED", true, 10, 0, "5", null),
                                    new StudentLearningJdbcRepository.CodingTestCaseResultInsert(HID_CASE_ID, 2, false, 60, "PASSED", true, 11, 0, null, null)),
                            "COMPLETED", null);
                    return null;
                });
                return null;
            });
            Future<Void> f2 = pool.submit(() -> {
                ready.countDown();
                start.await();
                inStudentWriteTx(STUDENT_A_ID, jdbc -> {
                    Instant now = Instant.now();
                    repo.persistOnlineCompilerSubmissionResult(
                            jdbc, subA, "FAILED", null, 0, 2, 0, 100, 0, false, now, now,
                            List.of(
                                    new StudentLearningJdbcRepository.CodingTestCaseResultInsert(PUB_CASE_ID, 1, true, 40, "WRONG_ANSWER", false, 10, 0, "0", null),
                                    new StudentLearningJdbcRepository.CodingTestCaseResultInsert(HID_CASE_ID, 2, false, 60, "WRONG_ANSWER", false, 11, 0, null, null)),
                            "COMPLETED", null);
                    return null;
                });
                return null;
            });
            ready.await();
            start.countDown();
            f1.get();
            f2.get();
        } finally {
            pool.shutdownNow();
        }

        try (Connection c = DriverManager.getConnection(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword())) {
            JdbcTemplate mig = new JdbcTemplate(new SingleConnectionDataSource(c, true));
            assertThat(mig.queryForObject("SELECT COUNT(*) FROM public.coding_test_case_results WHERE submission_id = ?", Integer.class, subA))
                    .isEqualTo(2);
            assertThat(mig.queryForObject("SELECT status FROM public.execution_jobs WHERE submission_id = ?", String.class, subA))
                    .isEqualTo("COMPLETED");
        }
    }

    @Test
    @Order(3)
    void directRoleWritesAreBlockedAndRollbackScriptRestoresV3State() throws Exception {
        // Direct UPDATE/INSERT by assessment_student and direct INSERT on results by assessment_app must fail
        try (Connection c = DriverManager.getConnection(POSTGRES.getJdbcUrl(), "assessment_student", STUDENT_PW)) {
            JdbcTemplate stu = new JdbcTemplate(new SingleConnectionDataSource(c, true));
            assertThatThrownBy(() -> stu.update("UPDATE public.coding_submissions SET status = 'PASSED'"))
                    .isInstanceOf(DataAccessException.class);
            assertThatThrownBy(() -> stu.update(
                    "INSERT INTO public.coding_test_case_results (id, submission_id, test_case_id, case_order, is_public, weight, outcome, passed) "
                            + "VALUES (?, ?, ?, 1, TRUE, 10, 'PASSED', TRUE)",
                    UUID.randomUUID(), UUID.randomUUID(), PUB_CASE_ID))
                    .isInstanceOf(DataAccessException.class);
        }
        try (Connection c = DriverManager.getConnection(POSTGRES.getJdbcUrl(), "assessment_app", APP_PW)) {
            JdbcTemplate app = new JdbcTemplate(new SingleConnectionDataSource(c, true));
            assertThatThrownBy(() -> app.update(
                    "INSERT INTO public.coding_test_case_results (id, submission_id, test_case_id, case_order, is_public, weight, outcome, passed) "
                            + "VALUES (?, ?, ?, 1, TRUE, 10, 'PASSED', TRUE)",
                    UUID.randomUUID(), UUID.randomUUID(), PUB_CASE_ID))
                    .isInstanceOf(DataAccessException.class);
        }

        // Execute rollback script and verify clean restoration
        try (Connection c = DriverManager.getConnection(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
             Statement s = c.createStatement()) {
            String rollbackSql = Files.readString(Path.of("src/main/resources/db/dba/rollback_v12_onlinecompiler_grading_persistence.sql"));
            s.execute(rollbackSql);

            var rs = s.executeQuery("SELECT COUNT(*) FROM pg_proc p JOIN pg_namespace n ON n.oid = p.pronamespace "
                    + "WHERE n.nspname = 'security_internal' AND p.proname = 'fn_record_onlinecompiler_submission_result'");
            rs.next();
            assertThat(rs.getInt(1)).isEqualTo(0);
        }
    }
}
