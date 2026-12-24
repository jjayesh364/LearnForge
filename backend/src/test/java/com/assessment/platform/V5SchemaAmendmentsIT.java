package com.assessment.platform;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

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
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@Testcontainers(disabledWithoutDocker = true)
class V5SchemaAmendmentsIT {

    private static final String MIGRATOR_PASS = "mig_" + UUID.randomUUID().toString().replace("-", "");
    private static final String WORKER_PASS = "wrk_" + UUID.randomUUID().toString().replace("-", "");
    private static final String APP_PASS = "app_" + UUID.randomUUID().toString().replace("-", "");
    private static final String STUDENT_PASS = "stu_" + UUID.randomUUID().toString().replace("-", "");
    private static final String FACULTY_PASS = "fac_" + UUID.randomUUID().toString().replace("-", "");
    private static final byte[] SIGNING_KEY = "test_stage_v5_signing_key_32bytes!".getBytes(StandardCharsets.UTF_8);

    @Container
    static final PostgreSQLContainer<?> PG = new PostgreSQLContainer<>("postgres:16-alpine")
            .withDatabaseName("assessment_platform")
            .withUsername("postgres")
            .withPassword("dba_pg_pass");

    @BeforeAll
    static void initCluster() throws Exception {
        bootstrapRolesAndSchema(PG);

        Flyway.configure()
                .dataSource(PG.getJdbcUrl(), "assessment_migrator", MIGRATOR_PASS)
                .locations("classpath:db/migration/common", "classpath:db/migration/postgresql")
                .baselineOnMigrate(false)
                .load()
                .migrate();

        String postV3DbaSql = readResource("/db/dba/post_v3_transfer_proc_ownership.sql");
        String postV4DbaSql = readResource("/db/dba/post_v4_transfer_proc_ownership.sql");
        String postV5DbaSql = readResource("/db/dba/post_v5_transfer_proc_ownership.sql");

        try (Connection dba = DriverManager.getConnection(PG.getJdbcUrl(), PG.getUsername(), PG.getPassword());
             Statement st = dba.createStatement()) {
            st.execute(postV3DbaSql);
            st.execute(postV4DbaSql);
            st.execute(postV5DbaSql);
            try (PreparedStatement ps = dba.prepareStatement(
                    "INSERT INTO security_internal.signing_keys (key_version, key_secret, status) VALUES (1, ?, 'ACTIVE')")) {
                ps.setBytes(1, SIGNING_KEY);
                ps.executeUpdate();
            }
        }

        grantPhase1RuntimePrivileges(PG);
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

    private static void grantPhase1RuntimePrivileges(PostgreSQLContainer<?> pg) throws Exception {
        try (Connection mig = DriverManager.getConnection(pg.getJdbcUrl(), "assessment_migrator", MIGRATOR_PASS);
             Statement st = mig.createStatement()) {
            st.execute("GRANT SELECT, INSERT, UPDATE ON public.users, public.auth_tokens, public.account_locks TO assessment_app");
            st.execute("GRANT SELECT, INSERT ON public.audit_logs TO assessment_app");
            st.execute("GRANT SELECT, INSERT, UPDATE, DELETE ON public.spring_session, public.spring_session_attributes TO assessment_app");
            st.execute("GRANT SELECT ON public.flyway_schema_history TO assessment_app");
        }
    }

    @Test
    void metadataAclsPoliciesAndViewEnforcedAfterV5() throws Exception {
        try (Connection dba = connect("postgres", PG.getPassword());
             Statement st = dba.createStatement()) {
            try (ResultSet rs = st.executeQuery("""
                    SELECT version, success FROM public.flyway_schema_history ORDER BY installed_rank
                    """)) {
                List<String> versions = new ArrayList<>();
                while (rs.next()) {
                    assertTrue(rs.getBoolean("success"));
                    versions.add(rs.getString("version"));
                }
                assertThat(versions).containsSubsequence("1", "2", "3", "4", "5", "6", "7", "8", "9", "10");
            }

            try (ResultSet rs = st.executeQuery("""
                    SELECT pg_get_userbyid(p.proowner)::text, p.prosecdef, p.provolatile::text, p.proconfig::text
                    FROM pg_proc p
                    JOIN pg_namespace n ON n.oid = p.pronamespace
                    WHERE n.nspname = 'security_internal'
                      AND p.proname = '_fn_evaluate_chapter_unlock_internal'
                    """)) {
                assertTrue(rs.next());
                assertEquals("assessment_proc_owner", rs.getString(1));
                assertTrue(rs.getBoolean(2));
                assertEquals("v", rs.getString(3));
                assertThat(rs.getString(4)).contains("search_path=pg_catalog, security_internal");
            }

            try (ResultSet rs = st.executeQuery("""
                    SELECT has_function_privilege('public', 'security_internal._fn_evaluate_chapter_unlock_internal(uuid,uuid,uuid)'::regprocedure, 'EXECUTE'),
                           has_function_privilege('assessment_student', 'security_internal._fn_evaluate_chapter_unlock_internal(uuid,uuid,uuid)'::regprocedure, 'EXECUTE'),
                           has_function_privilege('assessment_faculty', 'security_internal._fn_evaluate_chapter_unlock_internal(uuid,uuid,uuid)'::regprocedure, 'EXECUTE'),
                           has_function_privilege('assessment_app', 'security_internal._fn_evaluate_chapter_unlock_internal(uuid,uuid,uuid)'::regprocedure, 'EXECUTE'),
                           has_function_privilege('assessment_worker', 'security_internal._fn_evaluate_chapter_unlock_internal(uuid,uuid,uuid)'::regprocedure, 'EXECUTE'),
                           has_function_privilege('assessment_migrator', 'security_internal._fn_evaluate_chapter_unlock_internal(uuid,uuid,uuid)'::regprocedure, 'EXECUTE')
                    """)) {
                assertTrue(rs.next());
                for (int i = 1; i <= 6; i++) {
                    assertFalse(rs.getBoolean(i), "Unexpected EXECUTE privilege at column " + i);
                }
            }

            try (ResultSet rs = st.executeQuery("""
                    SELECT has_column_privilege('assessment_proc_owner', 'public.assessment_attempt_adjustments', 'attempt_id', 'SELECT'),
                           has_column_privilege('assessment_proc_owner', 'public.assessment_attempt_adjustments', 'new_passed', 'SELECT'),
                           has_column_privilege('assessment_proc_owner', 'public.assessment_attempt_adjustments', 'adjusted_at', 'SELECT'),
                           has_column_privilege('assessment_proc_owner', 'public.assessment_attempt_adjustments', 'id', 'SELECT'),
                           has_column_privilege('assessment_proc_owner', 'public.assessment_attempt_adjustments', 'previous_score_percent', 'SELECT'),
                           has_column_privilege('assessment_proc_owner', 'public.assessment_attempt_adjustments', 'new_score_percent', 'SELECT'),
                           has_column_privilege('assessment_proc_owner', 'public.assessment_attempt_adjustments', 'previous_passed', 'SELECT'),
                           has_column_privilege('assessment_proc_owner', 'public.assessment_attempt_adjustments', 'adjustment_reason', 'SELECT'),
                           has_column_privilege('assessment_proc_owner', 'public.assessment_attempt_adjustments', 'adjusted_by_admin_user_id', 'SELECT')
                    """)) {
                assertTrue(rs.next());
                assertTrue(rs.getBoolean(1));
                assertTrue(rs.getBoolean(2));
                assertTrue(rs.getBoolean(3));
                for (int i = 4; i <= 9; i++) {
                    assertFalse(rs.getBoolean(i), "Unexpected SELECT column grant on assessment_attempt_adjustments at " + i);
                }
            }

            try (ResultSet rs = st.executeQuery("""
                    SELECT has_column_privilege('assessment_student', 'public.coding_submissions', 'source_code', 'SELECT'),
                           has_column_privilege('assessment_student', 'public.coding_submissions', 'passed_count', 'SELECT'),
                           has_column_privilege('assessment_student', 'public.coding_submissions', 'total_count', 'SELECT'),
                           has_column_privilege('assessment_student', 'public.coding_submissions', 'earned_weight', 'SELECT'),
                           has_column_privilege('assessment_student', 'public.coding_submissions', 'total_weight', 'SELECT'),
                           has_column_privilege('assessment_student', 'public.coding_submissions', 'idempotency_key', 'SELECT')
                    """)) {
                assertTrue(rs.next());
                assertTrue(rs.getBoolean(1));
                for (int i = 2; i <= 6; i++) {
                    assertFalse(rs.getBoolean(i), "Unexpected SELECT on hidden coding_submissions col " + i);
                }
            }

            try (ResultSet rs = st.executeQuery("""
                    SELECT a.attname
                    FROM pg_attribute a
                    WHERE a.attrelid = 'public.v_student_coding_submission_summaries'::regclass
                      AND a.attnum > 0
                      AND NOT a.attisdropped
                    ORDER BY a.attnum
                    """)) {
                List<String> cols = new ArrayList<>();
                while (rs.next()) {
                    cols.add(rs.getString(1));
                }
                assertThat(cols).containsExactly(
                        "id", "assessment_id", "problem_id", "offering_id", "offering_version_id",
                        "enrollment_id", "file_name", "status", "score_percent", "passed",
                        "compiler_output", "submitted_at", "started_at", "completed_at", "source_code");
            }
        }
    }

    @Test
    void gap1ChapterUnlockUsesLatestAdminAdjustmentAndPreservesFallback() throws Exception {
        Fixture f = createTwoChapterFixture("V5G1");

        UUID stuFailThenPassId = insertUser("Stu A", "v5g1a_" + UUID.randomUUID() + "@u.edu", "STUDENT");
        UUID stuOtherId = insertUser("Stu B", "v5g1b_" + UUID.randomUUID() + "@u.edu", "STUDENT");
        UUID stuRevokeAndRestoreId = insertUser("Stu C", "v5g1c_" + UUID.randomUUID() + "@u.edu", "STUDENT");
        UUID stuOrigPassId = insertUser("Stu D", "v5g1d_" + UUID.randomUUID() + "@u.edu", "STUDENT");

        enrollStudent(f.facId, f.offeringId, f.courseId, stuFailThenPassId);
        enrollStudent(f.facId, f.offeringId, f.courseId, stuOtherId);
        enrollStudent(f.facId, f.offeringId, f.courseId, stuRevokeAndRestoreId);
        enrollStudent(f.facId, f.offeringId, f.courseId, stuOrigPassId);

        // Pass coding Gate 2 for all 4 students
        markCodingPassedInDb(f, stuFailThenPassId, "class Main{}");
        markCodingPassedInDb(f, stuOtherId, "class Main{}");
        markCodingPassedInDb(f, stuRevokeAndRestoreId, "class Main{}");
        markCodingPassedInDb(f, stuOrigPassId, "class Main{}");

        // 1. Failing quiz attempt for stuFailThenPass & stuOther (no adjustments yet)
        UUID attemptA = submitQuiz(stuFailThenPassId, f.offeringId, f.quiz1Id, f.optWrongId);
        UUID attemptB = submitQuiz(stuOtherId, f.offeringId, f.quiz1Id, f.optWrongId);
        assertEquals("DUAL_GATE_INCOMPLETE", evalUnlockReason(stuFailThenPassId, f.offeringId, f.ch2Id));

        // 2. Cross-student adjustment on stuOther MUST NOT affect stuFailThenPass
        insertAdjustment(f.adminId, attemptB, 0, 100, false, true, "Cross student override", "NOW()");
        assertEquals("DUAL_GATE_INCOMPLETE", evalUnlockReason(stuFailThenPassId, f.offeringId, f.ch2Id));

        // 3. Fail -> Pass adjustment unlocks Chapter 2 even while assessment_attempts.passed stays FALSE
        insertAdjustment(f.adminId, attemptA, 0, 80, false, true, "Manual regrade pass", "NOW()");
        assertEquals("UNLOCKED", evalUnlockReason(stuFailThenPassId, f.offeringId, f.ch2Id));
        assertEquals("ALREADY_UNLOCKED", evalUnlockReason(stuFailThenPassId, f.offeringId, f.ch2Id));

        try (Connection app = connect("assessment_app", APP_PASS);
             PreparedStatement ps = app.prepareStatement("SELECT passed FROM public.assessment_attempts WHERE id = ?")) {
            ps.setObject(1, attemptA);
            try (ResultSet rs = ps.executeQuery()) {
                assertTrue(rs.next());
                assertFalse(rs.getBoolean(1), "Original attempt.passed remains immutable");
            }
        }

        // 4. Original pass (TRUE) revoked to FALSE -> blocks unlock
        UUID attemptC = submitQuiz(stuRevokeAndRestoreId, f.offeringId, f.quiz1Id, f.optCorrectId);
        // Submit automatically passed & unlocked ONLY if coding passed, Wait: check!
        // Because coding was already passed, submitQuiz auto-calls _fn_evaluate_chapter_unlock_internal!
        // Use a fresh offering for pass->fail->pass latest-adjustment test BEFORE coding is passed!
        Fixture f2 = createTwoChapterFixture("V5G1R");
        UUID stuC2 = insertUser("Stu C2", "v5g1c2_" + UUID.randomUUID() + "@u.edu", "STUDENT");
        enrollStudent(f2.facId, f2.offeringId, f2.courseId, stuC2);
        UUID attemptC2 = submitQuiz(stuC2, f2.offeringId, f2.quiz1Id, f2.optCorrectId);
        markCodingPassedInDb(f2, stuC2, "class Main{}");

        // Admin revokes pass at T1 = NOW() - 10 min (even with coding passed, Chapter 2 not yet evaluated/unlocked)
        insertAdjustment(f2.adminId, attemptC2, 100, 40, true, false, "Plagiarism penalty", "NOW() - INTERVAL '10 minutes'");
        assertEquals("DUAL_GATE_INCOMPLETE", evalUnlockReason(stuC2, f2.offeringId, f2.ch2Id));

        // Older timestamp fail inserted AFTER, newer timestamp pass -> latest adjusted_at MUST win!
        insertAdjustment(f2.adminId, attemptC2, 40, 85, false, true, "Appeal upheld", "NOW() - INTERVAL '1 minute'");
        insertAdjustment(f2.adminId, attemptC2, 85, 30, true, false, "Late-recorded stale adjustment", "NOW() - INTERVAL '20 minutes'");
        assertEquals("UNLOCKED", evalUnlockReason(stuC2, f2.offeringId, f2.ch2Id));

        // Verify reverse latest adjustment (latest adjusted_at is FALSE after earlier TRUE)
        Fixture f3 = createTwoChapterFixture("V5G1F");
        UUID stuC3 = insertUser("Stu C3", "v5g1c3_" + UUID.randomUUID() + "@u.edu", "STUDENT");
        enrollStudent(f3.facId, f3.offeringId, f3.courseId, stuC3);
        UUID attemptC3 = submitQuiz(stuC3, f3.offeringId, f3.quiz1Id, f3.optWrongId);
        markCodingPassedInDb(f3, stuC3, "class Main{}");
        insertAdjustment(f3.adminId, attemptC3, 0, 80, false, true, "Temp pass", "NOW() - INTERVAL '5 minutes'");
        insertAdjustment(f3.adminId, attemptC3, 80, 20, true, false, "Final fail", "NOW() - INTERVAL '1 minute'");
        assertEquals("DUAL_GATE_INCOMPLETE", evalUnlockReason(stuC3, f3.offeringId, f3.ch2Id));

        // 5. Fallback when NO adjustment rows exist + concurrency idempotency
        Fixture f4 = createTwoChapterFixture("V5G1N");
        UUID stuOrig2 = insertUser("Stu Orig", "v5g1o2_" + UUID.randomUUID() + "@u.edu", "STUDENT");
        enrollStudent(f4.facId, f4.offeringId, f4.courseId, stuOrig2);
        submitQuiz(stuOrig2, f4.offeringId, f4.quiz1Id, f4.optCorrectId);
        markCodingPassedInDb(f4, stuOrig2, "class Main{}");

        ExecutorService pool = Executors.newFixedThreadPool(4);
        CountDownLatch ready = new CountDownLatch(4);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<String>> futures = new ArrayList<>();
        for (int i = 0; i < 4; i++) {
            futures.add(pool.submit((Callable<String>) () -> {
                ready.countDown();
                start.await();
                return evalUnlockReason(stuOrig2, f4.offeringId, f4.ch2Id);
            }));
        }
        ready.await();
        start.countDown();
        int unlockedCount = 0;
        for (Future<String> fut : futures) {
            String reason = fut.get();
            assertThat(reason).isIn("UNLOCKED", "ALREADY_UNLOCKED");
            if ("UNLOCKED".equals(reason)) {
                unlockedCount++;
            }
        }
        pool.shutdownNow();
        assertEquals(1, unlockedCount);
        assertEquals("ALREADY_UNLOCKED", evalUnlockReason(stuOrig2, f4.offeringId, f4.ch2Id));
        // Suppress unused warning on attemptC
        assertThat(attemptC).isNotNull();
    }

    @Test
    void gap2HistoricalCodingOnlyMetadataVisibilityAndRlsAcyclicity() throws Exception {
        Fixture f = createTwoChapterFixture("V5G2");
        UUID stuDroppedId = insertUser("Stu Coding Dropped", "v5g2a_" + UUID.randomUUID() + "@u.edu", "STUDENT");
        UUID stuTransferredId = insertUser("Stu Coding Xfer", "v5g2x_" + UUID.randomUUID() + "@u.edu", "STUDENT");
        UUID stuStrangerId = insertUser("Stu Stranger", "v5g2s_" + UUID.randomUUID() + "@u.edu", "STUDENT");

        UUID enrDropped = enrollStudent(f.facId, f.offeringId, f.courseId, stuDroppedId);
        UUID enrTransferred = enrollStudent(f.facId, f.offeringId, f.courseId, stuTransferredId);
        // Enqueue coding-only submissions (ZERO quiz attempts ever!)
        UUID subDropped = enqueueCodingSubmission(stuDroppedId, f.offeringId, f.code1Id, "Main.java", "class Main { int a = 1; }");
        UUID subTransferred = enqueueCodingSubmission(stuTransferredId, f.offeringId, f.code1Id, "Main.java", "class Main { int a = 2; }");

        // 1. DROPPED enrollment scenario
        try (Connection app = connect("assessment_app", APP_PASS); Statement st = app.createStatement()) {
            app.setAutoCommit(false);
            st.executeUpdate("UPDATE public.course_offering_enrollments SET status = 'DROPPED', ended_at = NOW() WHERE id = '" + enrDropped + "'");
            app.commit();
        }
        assertStudentMetadataVisibility(stuDroppedId, f.courseId, f.cvId, f.ch1Id, f.code1Id, f.quiz2Id, subDropped, 2);
        assertStudentSeesZeroMetadata(stuStrangerId, f.courseId, f.cvId, f.ch1Id, f.code1Id);

        // 2. TRANSFERRED_OUT enrollment scenario (plus unattempted Chapter 2 assessment stays invisible)
        try (Connection app = connect("assessment_app", APP_PASS); Statement st = app.createStatement()) {
            app.setAutoCommit(false);
            st.executeUpdate("UPDATE public.course_offering_enrollments SET status = 'TRANSFERRED_OUT', ended_at = NOW() WHERE id = '" + enrTransferred + "'");
            app.commit();
        }
        assertStudentMetadataVisibility(stuTransferredId, f.courseId, f.cvId, f.ch1Id, f.code1Id, f.quiz2Id, subTransferred, 2);
        assertStudentSeesZeroMetadata(stuStrangerId, f.courseId, f.cvId, f.ch1Id, f.code1Id);

        // 3. ARCHIVED offering, master course, AND course version scenario
        try (Connection app = connect("assessment_app", APP_PASS); Statement st = app.createStatement()) {
            app.setAutoCommit(false);
            st.executeUpdate("UPDATE public.course_offerings SET status = 'ARCHIVED', updated_at = NOW() WHERE id = '" + f.offeringId + "'");
            st.executeUpdate("UPDATE public.courses SET status = 'ARCHIVED', updated_at = NOW() WHERE id = '" + f.courseId + "'");
            st.executeUpdate("UPDATE public.course_versions SET status = 'ARCHIVED', archived_by_admin_user_id = '" + f.adminId + "', archived_at = NOW(), updated_at = NOW() WHERE id = '" + f.cvId + "'");
            app.commit();
        }
        assertStudentMetadataVisibility(stuDroppedId, f.courseId, f.cvId, f.ch1Id, f.code1Id, f.quiz2Id, subDropped, 2);
        assertStudentMetadataVisibility(stuTransferredId, f.courseId, f.cvId, f.ch1Id, f.code1Id, f.quiz2Id, subTransferred, 2);
        assertStudentSeesZeroMetadata(stuStrangerId, f.courseId, f.cvId, f.ch1Id, f.code1Id);

        // 4. Preserve quiz-only historical fallback when dropped
        Fixture fQuiz = createTwoChapterFixture("V5G2Q");
        UUID stuQuizOnly = insertUser("Stu Quiz Only", "v5g2q_" + UUID.randomUUID() + "@u.edu", "STUDENT");
        UUID enrQuiz = enrollStudent(fQuiz.facId, fQuiz.offeringId, fQuiz.courseId, stuQuizOnly);
        submitQuiz(stuQuizOnly, fQuiz.offeringId, fQuiz.quiz1Id, fQuiz.optWrongId);
        try (Connection app = connect("assessment_app", APP_PASS); Statement st = app.createStatement()) {
            app.setAutoCommit(false);
            st.executeUpdate("UPDATE public.course_offering_enrollments SET status = 'DROPPED', ended_at = NOW() WHERE id = '" + enrQuiz + "'");
            app.commit();
        }
        try (Connection stu = connect("assessment_student", STUDENT_PASS)) {
            stu.setAutoCommit(false);
            bindStudent(stu, stuQuizOnly, true);
            assertCount(stu, "SELECT COUNT(*) FROM public.courses WHERE id = '" + fQuiz.courseId + "'", 1);
            assertCount(stu, "SELECT COUNT(*) FROM public.course_versions WHERE id = '" + fQuiz.cvId + "'", 1);
            assertCount(stu, "SELECT COUNT(*) FROM public.chapters WHERE id = '" + fQuiz.ch1Id + "'", 1);
            assertCount(stu, "SELECT COUNT(*) FROM public.assessments WHERE id = '" + fQuiz.quiz1Id + "'", 1);
            stu.rollback();
        }
    }

    @Test
    void gap3StudentOwnSubmittedSourceVisibilityAndHiddenTestProtection() throws Exception {
        Fixture f = createTwoChapterFixture("V5G3");
        UUID stuOwner = insertUser("Stu Owner", "v5g3a_" + UUID.randomUUID() + "@u.edu", "STUDENT");
        UUID stuOther = insertUser("Stu Other", "v5g3b_" + UUID.randomUUID() + "@u.edu", "STUDENT");
        enrollStudent(f.facId, f.offeringId, f.courseId, stuOwner);
        enrollStudent(f.facId, f.offeringId, f.courseId, stuOther);

        String expectedSource = "public class Main {\n  public static void main(String[] args) { System.out.println(42); }\n}";
        UUID subId = enqueueCodingSubmission(stuOwner, f.offeringId, f.code1Id, "Main.java", expectedSource);

        // Simulate worker result with hidden counts/weights populated
        try (Connection dba = connect("postgres", PG.getPassword());
             PreparedStatement ps = dba.prepareStatement("""
                     UPDATE public.coding_submissions
                     SET status = 'FAILED', passed_count = 3, total_count = 5,
                         earned_weight = 30, total_weight = 50, score_percent = 60, passed = FALSE,
                         compiler_output = 'Compiled OK', completed_at = NOW()
                     WHERE id = ?
                     """)) {
            ps.setObject(1, subId);
            ps.executeUpdate();
        }

        // Owner reads own source_code from summary view and column-restricted table
        try (Connection stu = connect("assessment_student", STUDENT_PASS)) {
            stu.setAutoCommit(false);
            bindStudent(stu, stuOwner, true);
            try (PreparedStatement ps = stu.prepareStatement(
                    "SELECT file_name, score_percent, passed, compiler_output, source_code FROM public.v_student_coding_submission_summaries WHERE id = ?")) {
                ps.setObject(1, subId);
                try (ResultSet rs = ps.executeQuery()) {
                    assertTrue(rs.next());
                    assertEquals("Main.java", rs.getString("file_name"));
                    assertEquals(60, rs.getInt("score_percent"));
                    assertFalse(rs.getBoolean("passed"));
                    assertEquals("Compiled OK", rs.getString("compiler_output"));
                    assertEquals(expectedSource, rs.getString("source_code"));
                }
            }
            try (PreparedStatement ps = stu.prepareStatement(
                    "SELECT source_code FROM public.coding_submissions WHERE id = ?")) {
                ps.setObject(1, subId);
                try (ResultSet rs = ps.executeQuery()) {
                    assertTrue(rs.next());
                    assertEquals(expectedSource, rs.getString("source_code"));
                }
            }

            // Hidden count/weight columns remain strictly unreadable
            assertSqlStateInTx(stu, "42501", () -> {
                try (Statement st = stu.createStatement()) {
                    st.executeQuery("SELECT passed_count FROM public.coding_submissions WHERE id = '" + subId + "'");
                }
            });
            assertSqlStateInTx(stu, "42703", () -> {
                try (Statement st = stu.createStatement()) {
                    st.executeQuery("SELECT total_weight FROM public.v_student_coding_submission_summaries WHERE id = '" + subId + "'");
                }
            });
            stu.rollback();
        }

        // Another student cannot view owner's source_code
        try (Connection other = connect("assessment_student", STUDENT_PASS)) {
            other.setAutoCommit(false);
            bindStudent(other, stuOther, true);
            assertCount(other, "SELECT COUNT(*) FROM public.v_student_coding_submission_summaries WHERE id = '" + subId + "'", 0);
            assertCount(other, "SELECT COUNT(*) FROM public.coding_submissions WHERE id = '" + subId + "'", 0);
            other.rollback();
        }
    }

    @Test
    void incrementalV4ToV5UpgradePathSucceedsOnIsolatedPostgres16Container() throws Exception {
        try (PostgreSQLContainer<?> incPg = new PostgreSQLContainer<>("postgres:16-alpine")
                .withDatabaseName("assessment_platform")
                .withUsername("postgres")
                .withPassword("dba_inc_pass")) {
            incPg.start();
            bootstrapRolesAndSchema(incPg);

            // 1. Migrate strictly to V4 (pre-V5 state)
            Flyway.configure()
                    .dataSource(incPg.getJdbcUrl(), "assessment_migrator", MIGRATOR_PASS)
                    .locations("classpath:db/migration/common", "classpath:db/migration/postgresql")
                    .target("4")
                    .baselineOnMigrate(false)
                    .load()
                    .migrate();

            String postV3DbaSql = readResource("/db/dba/post_v3_transfer_proc_ownership.sql");
            String postV4DbaSql = readResource("/db/dba/post_v4_transfer_proc_ownership.sql");
            String postV5DbaSql = readResource("/db/dba/post_v5_transfer_proc_ownership.sql");

            try (Connection dba = DriverManager.getConnection(incPg.getJdbcUrl(), incPg.getUsername(), incPg.getPassword());
                 Statement st = dba.createStatement()) {
                st.execute(postV3DbaSql);
                st.execute(postV4DbaSql);
                // 2. DBA pre-V5 handoff of the single modified SECURITY DEFINER function
                st.execute("ALTER FUNCTION security_internal._fn_evaluate_chapter_unlock_internal(UUID, UUID, UUID) OWNER TO assessment_migrator");
            }

            // 3. Apply V5 strictly as assessment_migrator
            Flyway fw = Flyway.configure()
                    .dataSource(incPg.getJdbcUrl(), "assessment_migrator", MIGRATOR_PASS)
                    .locations("classpath:db/migration/common", "classpath:db/migration/postgresql")
                    .target("5")
                    .baselineOnMigrate(false)
                    .load();
            var res = fw.migrate();
            assertEquals(1, res.migrationsExecuted);
            assertEquals("5", res.targetSchemaVersion);
            fw.validate();

            // 4. Execute post-V5 DBA ownership transfer & full verification
            try (Connection dba = DriverManager.getConnection(incPg.getJdbcUrl(), incPg.getUsername(), incPg.getPassword());
                 Statement st = dba.createStatement()) {
                st.execute(postV5DbaSql);
                try (ResultSet rs = st.executeQuery(
                        "SELECT pg_get_userbyid(p.proowner)::text FROM pg_proc p JOIN pg_namespace n ON n.oid=p.pronamespace WHERE n.nspname='security_internal' AND p.proname='_fn_evaluate_chapter_unlock_internal'")) {
                    assertTrue(rs.next());
                    assertEquals("assessment_proc_owner", rs.getString(1));
                }
            }
        }
    }

    private record Fixture(
            UUID adminId, UUID facId, UUID courseId, UUID cvId, UUID ch1Id, UUID ch2Id,
            UUID quiz1Id, UUID optCorrectId, UUID optWrongId, UUID prob1Id, UUID code1Id,
            UUID quiz2Id, UUID offeringId, UUID covId
    ) {}

    private Fixture createTwoChapterFixture(String prefix) throws Exception {
        UUID adminId = insertUser("Admin " + prefix, prefix.toLowerCase() + "_adm_" + UUID.randomUUID() + "@u.edu", "ADMIN");
        UUID facId = insertUser("Fac " + prefix, prefix.toLowerCase() + "_fac_" + UUID.randomUUID() + "@u.edu", "FACULTY");
        UUID courseId = UUID.randomUUID();
        UUID cvId = UUID.randomUUID();
        UUID ch1Id = UUID.randomUUID(), lin1 = UUID.randomUUID();
        UUID ch2Id = UUID.randomUUID(), lin2 = UUID.randomUUID();
        UUID quiz1Id = UUID.randomUUID(), q1Id = UUID.randomUUID(), optCorrectId = UUID.randomUUID(), optWrongId = UUID.randomUUID();
        UUID prob1Id = UUID.randomUUID(), code1Id = UUID.randomUUID();
        UUID quiz2Id = UUID.randomUUID(), q2Id = UUID.randomUUID(), prob2Id = UUID.randomUUID(), code2Id = UUID.randomUUID();

        try (Connection app = connect("assessment_app", APP_PASS); Statement st = app.createStatement()) {
            app.setAutoCommit(false);
            String code = (prefix + "_" + UUID.randomUUID().toString().substring(0, 6)).toUpperCase();
            st.execute("INSERT INTO public.courses (id, code, title, owner_admin_user_id) VALUES ('" + courseId + "', '" + code + "', 'Course " + prefix + "', '" + adminId + "')");
            st.execute("INSERT INTO public.course_versions (id, course_id, version_number, title, creation_source, review_status, status, created_by_user_id) VALUES "
                    + "('" + cvId + "', '" + courseId + "', 1, 'v1', 'MANUAL', 'NOT_REQUIRED', 'DRAFT', '" + adminId + "')");
            st.execute("INSERT INTO public.chapters (id, course_version_id, lineage_id, chapter_order, title) VALUES "
                    + "('" + ch1Id + "', '" + cvId + "', '" + lin1 + "', 1, 'Ch 1'),"
                    + "('" + ch2Id + "', '" + cvId + "', '" + lin2 + "', 2, 'Ch 2')");
            st.execute("INSERT INTO public.coding_problems (id, chapter_id, title, prompt_markdown, passing_score_percent, created_by_user_id, created_at, updated_at) VALUES "
                    + "('" + prob1Id + "', '" + ch1Id + "', 'P1', 'Prompt 1', 70, '" + adminId + "', NOW(), NOW()),"
                    + "('" + prob2Id + "', '" + ch2Id + "', 'P2', 'Prompt 2', 70, '" + adminId + "', NOW(), NOW())");
            st.execute("INSERT INTO public.coding_test_cases (id, problem_id, case_order, is_public, input_data, expected_output, weight, created_at) VALUES "
                    + "(gen_random_uuid(), '" + prob1Id + "', 1, TRUE, 'in1', 'out1', 10, NOW()),"
                    + "(gen_random_uuid(), '" + prob2Id + "', 1, TRUE, 'in2', 'out2', 10, NOW())");
            st.execute("INSERT INTO public.assessments (id, course_version_id, chapter_id, assessment_type, title, passing_score_percent, is_required, is_active, coding_problem_id) VALUES "
                    + "('" + quiz1Id + "', '" + cvId + "', '" + ch1Id + "', 'QUIZ', 'Quiz 1', 70, TRUE, TRUE, NULL),"
                    + "('" + code1Id + "', '" + cvId + "', '" + ch1Id + "', 'CODING', 'Code 1', 70, TRUE, TRUE, '" + prob1Id + "'),"
                    + "('" + quiz2Id + "', '" + cvId + "', '" + ch2Id + "', 'QUIZ', 'Quiz 2', 70, TRUE, TRUE, NULL),"
                    + "('" + code2Id + "', '" + cvId + "', '" + ch2Id + "', 'CODING', 'Code 2', 70, TRUE, TRUE, '" + prob2Id + "')");
            st.execute("INSERT INTO public.assessment_questions (id, assessment_id, question_order, question_type, prompt_markdown, points) VALUES "
                    + "('" + q1Id + "', '" + quiz1Id + "', 1, 'SINGLE_CHOICE', 'Question?', 10.00),"
                    + "('" + q2Id + "', '" + quiz2Id + "', 1, 'SINGLE_CHOICE', 'Question 2?', 10.00)");
            st.execute("INSERT INTO public.question_options (id, question_id, option_order, option_text, is_correct) VALUES "
                    + "('" + optCorrectId + "', '" + q1Id + "', 1, 'Right', TRUE),"
                    + "('" + optWrongId + "', '" + q1Id + "', 2, 'Wrong', FALSE),"
                    + "(gen_random_uuid(), '" + q2Id + "', 1, 'Right 2', TRUE)");
            st.execute("UPDATE public.course_versions SET status = 'PUBLISHED', published_by_admin_user_id = '" + adminId + "', published_at = NOW() WHERE id = '" + cvId + "'");
            app.commit();
        }

        UUID offeringId;
        UUID covId;
        try (Connection fac = connect("assessment_faculty", FACULTY_PASS)) {
            fac.setAutoCommit(false);
            bindFaculty(fac, facId, false);
            try (PreparedStatement ps = fac.prepareStatement("SELECT security_internal.fn_create_faculty_offering(?, ?, 'Fall 2026')")) {
                ps.setObject(1, cvId);
                ps.setString(2, "Offering " + prefix);
                try (ResultSet rs = ps.executeQuery()) {
                    assertTrue(rs.next());
                    offeringId = rs.getObject(1, UUID.class);
                }
            }
            try (PreparedStatement ps = fac.prepareStatement("SELECT current_offering_version_id FROM public.course_offerings WHERE id = ?")) {
                ps.setObject(1, offeringId);
                try (ResultSet rs = ps.executeQuery()) {
                    assertTrue(rs.next());
                    covId = rs.getObject(1, UUID.class);
                }
            }
            fac.commit();
        }

        return new Fixture(adminId, facId, courseId, cvId, ch1Id, ch2Id, quiz1Id, optCorrectId, optWrongId, prob1Id, code1Id, quiz2Id, offeringId, covId);
    }

    private UUID insertUser(String name, String email, String role) throws Exception {
        UUID id = UUID.randomUUID();
        try (Connection app = connect("assessment_app", APP_PASS);
             PreparedStatement ps = app.prepareStatement("""
                     INSERT INTO public.users (id, name, email, password_hash, role, status, must_change_password, created_at, updated_at)
                     VALUES (?, ?, ?, 'hash', ?, 'ACTIVE', FALSE, NOW(), NOW())""")) {
            ps.setObject(1, id);
            ps.setString(2, name);
            ps.setString(3, email.toLowerCase(java.util.Locale.ROOT));
            ps.setString(4, role);
            ps.executeUpdate();
        }
        return id;
    }

    private UUID enrollStudent(UUID facId, UUID offeringId, UUID courseId, UUID studentId) throws Exception {
        UUID enrId = UUID.randomUUID();
        try (Connection fac = connect("assessment_faculty", FACULTY_PASS)) {
            fac.setAutoCommit(false);
            bindFaculty(fac, facId, false);
            try (PreparedStatement ps = fac.prepareStatement(
                    "INSERT INTO public.course_offering_enrollments (id, offering_id, course_id, student_user_id, status) VALUES (?, ?, ?, ?, 'ACTIVE')")) {
                ps.setObject(1, enrId);
                ps.setObject(2, offeringId);
                ps.setObject(3, courseId);
                ps.setObject(4, studentId);
                ps.executeUpdate();
            }
            fac.commit();
        }
        return enrId;
    }

    private UUID submitQuiz(UUID stuId, UUID offeringId, UUID quizId, UUID selectedOptionId) throws Exception {
        try (Connection stu = connect("assessment_student", STUDENT_PASS)) {
            stu.setAutoCommit(false);
            bindStudent(stu, stuId, false);
            // Lookup single question id
            UUID qId;
            try (PreparedStatement ps = stu.prepareStatement("SELECT id FROM public.assessment_questions WHERE assessment_id = ?")) {
                ps.setObject(1, quizId);
                try (ResultSet rs = ps.executeQuery()) {
                    assertTrue(rs.next());
                    qId = rs.getObject(1, UUID.class);
                }
            }
            String answersJson = "{\"" + qId + "\": [\"" + selectedOptionId + "\"]}";
            UUID attemptId;
            try (PreparedStatement ps = stu.prepareStatement(
                    "SELECT security_internal.fn_submit_quiz_attempt(?, ?, ?, ?::jsonb)")) {
                ps.setObject(1, offeringId);
                ps.setObject(2, quizId);
                ps.setObject(3, UUID.randomUUID());
                ps.setString(4, answersJson);
                try (ResultSet rs = ps.executeQuery()) {
                    assertTrue(rs.next());
                    attemptId = rs.getObject(1, UUID.class);
                }
            }
            stu.commit();
            return attemptId;
        }
    }

    private UUID enqueueCodingSubmission(UUID stuId, UUID offeringId, UUID assessmentId, String fileName, String source) throws Exception {
        try (Connection stu = connect("assessment_student", STUDENT_PASS)) {
            stu.setAutoCommit(false);
            bindStudent(stu, stuId, false);
            UUID subId;
            try (PreparedStatement ps = stu.prepareStatement(
                    "SELECT security_internal.fn_enqueue_coding_submission(?, ?, ?, ?, ?)")) {
                ps.setObject(1, offeringId);
                ps.setObject(2, assessmentId);
                ps.setString(3, fileName);
                ps.setString(4, source);
                ps.setObject(5, UUID.randomUUID());
                try (ResultSet rs = ps.executeQuery()) {
                    assertTrue(rs.next());
                    subId = rs.getObject(1, UUID.class);
                }
            }
            stu.commit();
            return subId;
        }
    }

    private void markCodingPassedInDb(Fixture f, UUID stuId, String source) throws Exception {
        UUID subId = enqueueCodingSubmission(stuId, f.offeringId, f.code1Id, "Main.java", source);
        try (Connection dba = connect("postgres", PG.getPassword());
             PreparedStatement ps = dba.prepareStatement("""
                     UPDATE public.coding_submissions
                     SET status = 'PASSED', passed_count = 1, total_count = 1,
                         earned_weight = 10, total_weight = 10, score_percent = 100, passed = TRUE,
                         completed_at = NOW()
                     WHERE id = ?
                     """)) {
            ps.setObject(1, subId);
            ps.executeUpdate();
        }
    }

    private void insertAdjustment(
            UUID adminId, UUID attemptId, int prevScore, int newScore,
            boolean prevPassed, boolean newPassed, String reason, String adjustedAtExpr) throws Exception {
        try (Connection app = connect("assessment_app", APP_PASS);
             Statement st = app.createStatement()) {
            app.setAutoCommit(false);
            st.executeUpdate("INSERT INTO public.assessment_attempt_adjustments "
                    + "(id, attempt_id, previous_score_percent, new_score_percent, previous_passed, new_passed, adjustment_reason, adjusted_by_admin_user_id, adjusted_at) VALUES "
                    + "(gen_random_uuid(), '" + attemptId + "', " + prevScore + ", " + newScore + ", "
                    + prevPassed + ", " + newPassed + ", '" + reason + "', '" + adminId + "', " + adjustedAtExpr + ")");
            app.commit();
        }
    }

    private String evalUnlockReason(UUID stuId, UUID offeringId, UUID targetChapterId) throws Exception {
        try (Connection stu = connect("assessment_student", STUDENT_PASS)) {
            stu.setAutoCommit(false);
            bindStudent(stu, stuId, false);
            String json;
            try (PreparedStatement ps = stu.prepareStatement(
                    "SELECT security_internal.fn_evaluate_chapter_unlock(?, ?)::text")) {
                ps.setObject(1, offeringId);
                ps.setObject(2, targetChapterId);
                try (ResultSet rs = ps.executeQuery()) {
                    assertTrue(rs.next());
                    json = rs.getString(1);
                }
            }
            stu.commit();
            int idx = json.indexOf("\"reason_code\"");
            int q1 = json.indexOf('"', json.indexOf(':', idx)) + 1;
            int q2 = json.indexOf('"', q1);
            return json.substring(q1, q2);
        }
    }

    private void assertStudentMetadataVisibility(
            UUID stuId, UUID courseId, UUID cvId, UUID ch1Id, UUID code1Id, UUID unattemptedAssessmentId,
            UUID subId, int expectedChaptersCount) throws Exception {
        try (Connection stu = connect("assessment_student", STUDENT_PASS)) {
            stu.setAutoCommit(false);
            bindStudent(stu, stuId, true);
            assertCount(stu, "SELECT COUNT(*) FROM public.courses WHERE id = '" + courseId + "'", 1);
            assertCount(stu, "SELECT COUNT(*) FROM public.course_versions WHERE id = '" + cvId + "'", 1);
            assertCount(stu, "SELECT COUNT(*) FROM public.chapters WHERE course_version_id = '" + cvId + "'", expectedChaptersCount);
            assertCount(stu, "SELECT COUNT(*) FROM public.chapters WHERE id = '" + ch1Id + "'", 1);
            assertCount(stu, "SELECT COUNT(*) FROM public.assessments WHERE id = '" + code1Id + "'", 1);
            assertCount(stu, "SELECT COUNT(*) FROM public.assessments WHERE id = '" + unattemptedAssessmentId + "'", 0);
            assertCount(stu, "SELECT COUNT(*) FROM public.v_student_coding_submission_summaries WHERE id = '" + subId + "'", 1);
            stu.rollback();
        }
    }

    private void assertStudentSeesZeroMetadata(
            UUID strangerId, UUID courseId, UUID cvId, UUID ch1Id, UUID code1Id) throws Exception {
        try (Connection stu = connect("assessment_student", STUDENT_PASS)) {
            stu.setAutoCommit(false);
            bindStudent(stu, strangerId, true);
            assertCount(stu, "SELECT COUNT(*) FROM public.courses WHERE id = '" + courseId + "'", 0);
            assertCount(stu, "SELECT COUNT(*) FROM public.course_versions WHERE id = '" + cvId + "'", 0);
            assertCount(stu, "SELECT COUNT(*) FROM public.chapters WHERE id = '" + ch1Id + "'", 0);
            assertCount(stu, "SELECT COUNT(*) FROM public.assessments WHERE id = '" + code1Id + "'", 0);
            assertCount(stu, "SELECT COUNT(*) FROM public.v_student_coding_submission_summaries WHERE assessment_id = '" + code1Id + "'", 0);
            stu.rollback();
        }
    }

    private static Connection connect(String role, String pass) throws SQLException {
        return DriverManager.getConnection(PG.getJdbcUrl(), role, pass);
    }

    private static void bindStudent(Connection conn, UUID studentId, boolean readOnly) throws Exception {
        String token = signAssertion(studentId, "assessment_student");
        String sql = readOnly
                ? "SELECT security_internal.fn_bind_student_read_context(?)"
                : "SELECT security_internal.fn_bind_student_context(?)";
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, token);
            ps.executeQuery();
        }
    }

    private static void bindFaculty(Connection conn, UUID facultyId, boolean readOnly) throws Exception {
        String token = signAssertion(facultyId, "assessment_faculty");
        String sql = readOnly
                ? "SELECT security_internal.fn_bind_faculty_read_context(?)"
                : "SELECT security_internal.fn_bind_faculty_context(?)";
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, token);
            ps.executeQuery();
        }
    }

    private static String signAssertion(UUID actorId, String dbRole) throws Exception {
        long iat = System.currentTimeMillis();
        long exp = iat + 10_000L;
        String sid = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                .digest(("sess-" + actorId).getBytes(StandardCharsets.UTF_8)));
        String payload = "v1|kid=1|sub=" + actorId + "|role=" + dbRole + "|db=" + PG.getDatabaseName()
                + "|sid=" + sid + "|iat=" + iat + "|exp=" + exp + "|nonce=" + UUID.randomUUID();
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(SIGNING_KEY, "HmacSHA256"));
        return payload + "." + HexFormat.of().formatHex(mac.doFinal(payload.getBytes(StandardCharsets.UTF_8)));
    }

    private static void assertCount(Connection c, String sql, int expected) throws SQLException {
        try (Statement st = c.createStatement(); ResultSet rs = st.executeQuery(sql)) {
            assertTrue(rs.next());
            assertEquals(expected, rs.getInt(1), "Unexpected count for: " + sql);
        }
    }

    private static void assertSqlStateInTx(Connection conn, String expectedState, SqlOp op) throws SQLException {
        var sp = conn.setSavepoint();
        try {
            SQLException ex = assertThrows(SQLException.class, op::run);
            assertEquals(expectedState, ex.getSQLState(), ex.getMessage());
        } finally {
            conn.rollback(sp);
        }
    }

    private static String readResource(String path) throws Exception {
        try (var in = V5SchemaAmendmentsIT.class.getResourceAsStream(path)) {
            if (in == null) {
                throw new IllegalStateException("Missing resource: " + path);
            }
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    @FunctionalInterface
    interface SqlOp {
        void run() throws Exception;
    }
}
