package com.assessment.worker.db;

import com.assessment.worker.execution.CleanupStatus;
import com.assessment.worker.execution.MemoryClassificationReason;
import com.assessment.worker.execution.OutputDiagnosticsStatus;
import com.assessment.worker.grading.GradedSubmissionResult;
import com.assessment.worker.grading.GradedTestCaseOutcome;
import com.assessment.worker.grading.GradedTestCaseResult;
import com.assessment.worker.grading.SubmissionGradingOutcome;
import com.zaxxer.hikari.HikariDataSource;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;

import com.assessment.worker.config.WorkerRuntimeConfig;
import com.assessment.worker.execution.ExecutionJobProcessor;
import com.assessment.worker.execution.ExecutionJobProcessor.ProcessOutcome;
import com.assessment.worker.execution.JobCancellationSignal;
import com.assessment.worker.grading.GradedJobRequest;
import com.assessment.worker.grading.SandboxGradingService;
import org.mockito.Mockito;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Verifies real {@link JdbcExecutionJobRepository} compatibility against full V1 + V2 + V3
 * canonical schema, FORCE RLS policies, offering-scoped coding submissions, fencing tokens,
 * and worker active cancellation acknowledgement.
 */
@Testcontainers
class WorkerV3RlsCompatibilityIT {

    @Container
    static final PostgreSQLContainer<?> PG = PostgresTestSupport.newPostgresContainer();

    private static String readDbaPostV3Sql() throws Exception {
        for (Path p : List.of(
                Path.of("..", "backend", "src", "main", "resources", "db", "dba", "post_v3_transfer_proc_ownership.sql"),
                Path.of("backend", "src", "main", "resources", "db", "dba", "post_v3_transfer_proc_ownership.sql"))) {
            Path norm = p.normalize();
            if (Files.exists(norm)) {
                return Files.readString(norm, StandardCharsets.UTF_8);
            }
        }
        throw new IllegalStateException("post_v3_transfer_proc_ownership.sql not found");
    }

    private static String sign(byte[] key, UUID uid, String role) throws Exception {
        long iat = System.currentTimeMillis();
        long exp = iat + 10_000L;
        String sid = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest("w-v3-sess".getBytes(StandardCharsets.UTF_8)));
        String payload = "v1|kid=1|sub=" + uid + "|role=" + role + "|db=assessment_platform|sid=" + sid
                + "|iat=" + iat + "|exp=" + exp + "|nonce=" + UUID.randomUUID();
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(key, "HmacSHA256"));
        return payload + "." + HexFormat.of().formatHex(mac.doFinal(payload.getBytes(StandardCharsets.UTF_8)));
    }

    @Test
    void workerClaimFencedPublishAndCancelAckWorkCleanlyAgainstV3ForceRls() throws Exception {
        String migPass = "mig_" + UUID.randomUUID().toString().replace("-", "");
        String wrkPass = "wrk_" + UUID.randomUUID().toString().replace("-", "");
        String appPass = "app_" + UUID.randomUUID().toString().replace("-", "");
        String stuPass = "stu_" + UUID.randomUUID().toString().replace("-", "");
        String facPass = "fac_" + UUID.randomUUID().toString().replace("-", "");
        byte[] signingKey = new byte[32];
        new SecureRandom().nextBytes(signingKey);

        try (Connection dba = DriverManager.getConnection(PG.getJdbcUrl(), PG.getUsername(), PG.getPassword());
             Statement st = dba.createStatement()) {
            st.execute("CREATE ROLE assessment_migrator LOGIN NOINHERIT NOSUPERUSER NOCREATEDB NOCREATEROLE NOBYPASSRLS PASSWORD '" + migPass + "'");
            st.execute("CREATE ROLE assessment_worker LOGIN NOINHERIT NOSUPERUSER NOCREATEDB NOCREATEROLE NOBYPASSRLS PASSWORD '" + wrkPass + "'");
            st.execute("CREATE ROLE assessment_proc_owner NOLOGIN NOINHERIT NOSUPERUSER NOCREATEDB NOCREATEROLE NOREPLICATION NOBYPASSRLS");
            st.execute("CREATE ROLE assessment_app LOGIN NOINHERIT NOSUPERUSER NOCREATEDB NOCREATEROLE NOBYPASSRLS PASSWORD '" + appPass + "'");
            st.execute("CREATE ROLE assessment_student LOGIN NOINHERIT NOSUPERUSER NOCREATEDB NOCREATEROLE NOBYPASSRLS PASSWORD '" + stuPass + "'");
            st.execute("CREATE ROLE assessment_faculty LOGIN NOINHERIT NOSUPERUSER NOCREATEDB NOCREATEROLE NOBYPASSRLS PASSWORD '" + facPass + "'");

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

        try (Connection mig = DriverManager.getConnection(PG.getJdbcUrl(), "assessment_migrator", migPass);
             Statement st = mig.createStatement()) {
            st.execute(PostgresTestSupport.readMigrationFile("V1__phase1_foundation.sql"));
            st.execute("GRANT SELECT, INSERT, UPDATE ON public.users, public.auth_tokens, public.account_locks TO assessment_app");
            st.execute("GRANT SELECT, INSERT ON public.audit_logs TO assessment_app");
            st.execute("GRANT SELECT, INSERT, UPDATE, DELETE ON public.spring_session, public.spring_session_attributes TO assessment_app");
            st.execute("GRANT INSERT ON public.audit_logs TO assessment_worker");
            st.execute(PostgresTestSupport.readMigrationFile("V2__phase2_m2_execution_schema.sql"));
            st.execute(PostgresTestSupport.readMigrationFile("V3__phase3_canonical_schema.sql"));
        }

        try (Connection dba = DriverManager.getConnection(PG.getJdbcUrl(), PG.getUsername(), PG.getPassword());
             Statement st = dba.createStatement()) {
            st.execute(readDbaPostV3Sql());
            try (PreparedStatement ps = dba.prepareStatement(
                    "INSERT INTO security_internal.signing_keys (key_version, key_secret, status) VALUES (1, ?, 'ACTIVE')")) {
                ps.setBytes(1, signingKey);
                ps.executeUpdate();
            }
        }

        UUID adminId = UUID.randomUUID(), facId = UUID.randomUUID(), stuId = UUID.randomUUID();
        UUID courseId = UUID.randomUUID(), cvId = UUID.randomUUID();
        UUID ch1Id = UUID.randomUUID(), ch2Id = UUID.randomUUID();
        UUID quiz1Id = UUID.randomUUID(), q1Id = UUID.randomUUID(), o1Id = UUID.randomUUID();
        UUID prob1Id = UUID.randomUUID(), code1Id = UUID.randomUUID(), tc1Id = UUID.randomUUID();
        UUID quiz2Id = UUID.randomUUID(), q2Id = UUID.randomUUID(), o2Id = UUID.randomUUID();
        UUID prob2Id = UUID.randomUUID(), code2Id = UUID.randomUUID(), tc2Id = UUID.randomUUID();
        try (Connection app = DriverManager.getConnection(PG.getJdbcUrl(), "assessment_app", appPass);
             Statement st = app.createStatement()) {
            st.execute("INSERT INTO public.users VALUES "
                    + "('" + adminId + "', 'Adm', 'adm_w3@uni.edu', 'h', 'ADMIN', 'ACTIVE', FALSE, NOW(), NOW()),"
                    + "('" + facId + "', 'Fac', 'fac_w3@uni.edu', 'h', 'FACULTY', 'ACTIVE', FALSE, NOW(), NOW()),"
                    + "('" + stuId + "', 'Stu', 'stu_w3@uni.edu', 'h', 'STUDENT', 'ACTIVE', FALSE, NOW(), NOW())");
            st.execute("INSERT INTO public.courses (id, code, title, owner_admin_user_id) VALUES ('" + courseId + "', 'CSW3', 'Worker V3', '" + adminId + "')");
            st.execute("INSERT INTO public.course_versions (id, course_id, version_number, title, creation_source, review_status, status, created_by_user_id) VALUES ('" + cvId + "', '" + courseId + "', 1, 'v1', 'MANUAL', 'APPROVED', 'DRAFT', '" + adminId + "')");
            st.execute("INSERT INTO public.chapters (id, course_version_id, lineage_id, chapter_order, title) VALUES "
                    + "('" + ch1Id + "', '" + cvId + "', gen_random_uuid(), 1, 'C1'),('" + ch2Id + "', '" + cvId + "', gen_random_uuid(), 2, 'C2')");
            st.execute("INSERT INTO public.coding_problems (id, chapter_id, title, prompt_markdown, passing_score_percent, created_by_user_id, created_at, updated_at) VALUES "
                    + "('" + prob1Id + "', '" + ch1Id + "', 'P1', 'Solve', 70, '" + adminId + "', NOW(), NOW()),"
                    + "('" + prob2Id + "', '" + ch2Id + "', 'P2', 'Solve2', 70, '" + adminId + "', NOW(), NOW())");
            st.execute("INSERT INTO public.coding_test_cases (id, problem_id, case_order, is_public, input_data, expected_output, weight, created_at) VALUES "
                    + "('" + tc1Id + "', '" + prob1Id + "', 1, TRUE, '1', '1', 100, NOW()),"
                    + "('" + tc2Id + "', '" + prob2Id + "', 1, TRUE, '2', '2', 100, NOW())");
            st.execute("INSERT INTO public.assessments (id, course_version_id, chapter_id, assessment_type, title, passing_score_percent, is_required, is_active, coding_problem_id) VALUES "
                    + "('" + quiz1Id + "', '" + cvId + "', '" + ch1Id + "', 'QUIZ', 'Q1', 50, TRUE, TRUE, NULL),"
                    + "('" + code1Id + "', '" + cvId + "', '" + ch1Id + "', 'CODING', 'C1', 70, TRUE, TRUE, '" + prob1Id + "'),"
                    + "('" + quiz2Id + "', '" + cvId + "', '" + ch2Id + "', 'QUIZ', 'Q2', 50, TRUE, TRUE, NULL),"
                    + "('" + code2Id + "', '" + cvId + "', '" + ch2Id + "', 'CODING', 'C2', 70, TRUE, TRUE, '" + prob2Id + "')");
            st.execute("INSERT INTO public.assessment_questions (id, assessment_id, question_order, question_type, prompt_markdown, points) VALUES "
                    + "('" + q1Id + "', '" + quiz1Id + "', 1, 'SINGLE_CHOICE', '?', 10),('" + q2Id + "', '" + quiz2Id + "', 1, 'SINGLE_CHOICE', '?', 10)");
            st.execute("INSERT INTO public.question_options (id, question_id, option_order, option_text, is_correct) VALUES "
                    + "('" + o1Id + "', '" + q1Id + "', 1, 'Y', TRUE),('" + o2Id + "', '" + q2Id + "', 1, 'Y', TRUE)");
            st.execute("UPDATE public.course_versions SET status='PUBLISHED', published_by_admin_user_id='" + adminId + "', published_at=NOW() WHERE id='" + cvId + "'");
        }

        UUID offeringId;
        try (Connection fac = DriverManager.getConnection(PG.getJdbcUrl(), "assessment_faculty", facPass)) {
            fac.setAutoCommit(false);
            try (PreparedStatement ps = fac.prepareStatement("SELECT security_internal.fn_bind_faculty_context(?)")) {
                ps.setString(1, sign(signingKey, facId, "assessment_faculty"));
                ps.executeQuery();
            }
            try (PreparedStatement ps = fac.prepareStatement("SELECT security_internal.fn_create_faculty_offering(?, 'V3', 'Fall')")) {
                ps.setObject(1, cvId);
                try (ResultSet rs = ps.executeQuery()) {
                    assertTrue(rs.next());
                    offeringId = rs.getObject(1, UUID.class);
                }
            }
            try (PreparedStatement ps = fac.prepareStatement(
                    "INSERT INTO public.course_offering_enrollments (id, offering_id, course_id, student_user_id, status) VALUES (gen_random_uuid(), ?, ?, ?, 'ACTIVE')")) {
                ps.setObject(1, offeringId);
                ps.setObject(2, courseId);
                ps.setObject(3, stuId);
                ps.executeUpdate();
            }
            fac.commit();
        }

        UUID sub1Id;
        try (Connection stu = DriverManager.getConnection(PG.getJdbcUrl(), "assessment_student", stuPass)) {
            stu.setAutoCommit(false);
            try (PreparedStatement ps = stu.prepareStatement("SELECT security_internal.fn_bind_student_context(?)")) {
                ps.setString(1, sign(signingKey, stuId, "assessment_student"));
                ps.executeQuery();
            }
            try (PreparedStatement ps = stu.prepareStatement(
                    "SELECT security_internal.fn_submit_quiz_attempt(?, ?, ?, jsonb_build_object(?, jsonb_build_array(?)))")) {
                ps.setObject(1, offeringId);
                ps.setObject(2, quiz1Id);
                ps.setObject(3, UUID.randomUUID());
                ps.setString(4, q1Id.toString());
                ps.setString(5, o1Id.toString());
                ps.executeQuery();
            }
            try (PreparedStatement ps = stu.prepareStatement(
                    "SELECT security_internal.fn_enqueue_coding_submission(?, ?, 'Main.java', 'public class Main{}', ?)")) {
                ps.setObject(1, offeringId);
                ps.setObject(2, code1Id);
                ps.setObject(3, UUID.randomUUID());
                try (ResultSet rs = ps.executeQuery()) {
                    assertTrue(rs.next());
                    sub1Id = rs.getObject(1, UUID.class);
                }
            }
            stu.commit();
        }

        try (HikariDataSource ds = PostgresTestSupport.workerDataSource(PG, wrkPass, 2)) {
            JdbcExecutionJobRepository repo = new JdbcExecutionJobRepository(ds, PostgresTestSupport.workerDbConfig(PG, wrkPass, 2));

            ClaimResult claim1 = repo.claimNextPendingJob("worker-v3-1");
            assertEquals(ClaimResult.Outcome.CLAIMED, claim1.outcome());
            ClaimedJob job1 = claim1.job();
            assertEquals(sub1Id, job1.submissionId());
            assertTrue(repo.markSubmissionRunning(job1.jobId(), job1.submissionId(), job1.fencingToken(), "worker-v3-1"));

            HeartbeatResult hb1 = repo.renewLease(job1.jobId(), job1.fencingToken(), Instant.now().plusSeconds(120));
            assertEquals(HeartbeatResult.RENEWED, hb1);

            String tcKey = job1.testCases().get(0).testCaseId().toString();
            GradedSubmissionResult passedResult = new GradedSubmissionResult(
                    job1.jobId(), job1.fencingToken(),
                    SubmissionGradingOutcome.PASSED, "All passed",
                    100, true, 1, 1, 100L, 100L, "",
                    List.of(new GradedTestCaseResult(
                            tcKey, 1, true, 100, GradedTestCaseOutcome.PASSED, true, 5L, 0,
                            MemoryClassificationReason.NONE, OutputDiagnosticsStatus.clean(false),
                            "1", "1", "1", "")),
                    CleanupStatus.CLEANUP_SUCCEEDED, ""
            );

            // Stale fencing token (fencingToken - 1) must reject as STALE_OR_CANCELLED
            ClaimedJob staleJob = new ClaimedJob(
                    job1.jobId(), job1.submissionId(), job1.problemId(),
                    job1.fencingToken() - 1, job1.attemptCount(), job1.jobStartedAt(),
                    job1.fileName(), job1.sourceCode(), job1.passingScorePercent(), job1.timeLimitMs(), job1.testCases());
            assertEquals(PublishOutcome.STALE_OR_CANCELLED,
                    repo.publishResultFenced(staleJob, "worker-v3-1", passedResult, Map.of(tcKey, tc1Id)));

            // Valid fencing token publishes cleanly under FORCE RLS
            assertEquals(PublishOutcome.COMMITTED,
                    repo.publishResultFenced(job1, "worker-v3-1", passedResult, Map.of(tcKey, tc1Id)));

            // Enqueue sub2 -> claim -> student cancels while LEASED -> heartbeat sees LEASE_LOST_OR_CANCELLED -> worker finalizeActiveCancellation!
            UUID sub2Id;
            try (Connection stu = DriverManager.getConnection(PG.getJdbcUrl(), "assessment_student", stuPass)) {
                stu.setAutoCommit(false);
                try (PreparedStatement ps = stu.prepareStatement("SELECT security_internal.fn_bind_student_context(?)")) {
                    ps.setString(1, sign(signingKey, stuId, "assessment_student"));
                    ps.executeQuery();
                }
                try (PreparedStatement ps = stu.prepareStatement(
                        "SELECT security_internal.fn_enqueue_coding_submission(?, ?, 'Main.java', 'public class Main{}', ?)")) {
                    ps.setObject(1, offeringId);
                    ps.setObject(2, code1Id);
                    ps.setObject(3, UUID.randomUUID());
                    try (ResultSet rs = ps.executeQuery()) {
                        assertTrue(rs.next());
                        sub2Id = rs.getObject(1, UUID.class);
                    }
                }
                stu.commit();
            }

            ClaimResult claim2 = repo.claimNextPendingJob("worker-v3-1");
            assertEquals(ClaimResult.Outcome.CLAIMED, claim2.outcome());
            ClaimedJob job2 = claim2.job();

            try (Connection stu = DriverManager.getConnection(PG.getJdbcUrl(), "assessment_student", stuPass)) {
                stu.setAutoCommit(false);
                try (PreparedStatement ps = stu.prepareStatement("SELECT security_internal.fn_bind_student_context(?)")) {
                    ps.setString(1, sign(signingKey, stuId, "assessment_student"));
                    ps.executeQuery();
                }
                try (PreparedStatement ps = stu.prepareStatement("SELECT security_internal.fn_cancel_student_submission(?)")) {
                    ps.setObject(1, sub2Id);
                    try (ResultSet rs = ps.executeQuery()) {
                        assertTrue(rs.next());
                        assertTrue(rs.getBoolean(1));
                    }
                }
                stu.commit();
            }

            HeartbeatResult hb2 = repo.renewLease(job2.jobId(), job2.fencingToken(), Instant.now().plusSeconds(120));
            assertEquals(HeartbeatResult.LEASE_LOST_OR_CANCELLED, hb2);

            CancelOutcome cancelAck = repo.finalizeActiveCancellation(
                    job2.jobId(), job2.submissionId(), job2.fencingToken(), "worker-v3-1");
            assertEquals(CancelOutcome.CANCELLED, cancelAck);

            // Enqueue sub3 AFTER active cancellation -> MUST NOT block!
            UUID sub3Id;
            try (Connection stu = DriverManager.getConnection(PG.getJdbcUrl(), "assessment_student", stuPass)) {
                stu.setAutoCommit(false);
                try (PreparedStatement ps = stu.prepareStatement("SELECT security_internal.fn_bind_student_context(?)")) {
                    ps.setString(1, sign(signingKey, stuId, "assessment_student"));
                    ps.executeQuery();
                }
                try (PreparedStatement ps = stu.prepareStatement(
                        "SELECT security_internal.fn_enqueue_coding_submission(?, ?, 'Main.java', 'public class Main{}', ?)")) {
                    ps.setObject(1, offeringId);
                    ps.setObject(2, code1Id);
                    ps.setObject(3, UUID.randomUUID());
                    try (ResultSet rs = ps.executeQuery()) {
                        assertTrue(rs.next());
                        sub3Id = rs.getObject(1, UUID.class);
                    }
                }
                stu.commit();
            }

            // Short-running grading where student cancels sub3 (twice, idempotently) before 15s heartbeat -> processor finalizes via publish rejection -> sub4 immediately allowed!
            SandboxGradingService shortGrading = Mockito.mock(SandboxGradingService.class);
            Mockito.when(shortGrading.grade(
                    Mockito.any(GradedJobRequest.class),
                    Mockito.any(JobCancellationSignal.class)))
                    .thenAnswer(inv -> {
                        GradedJobRequest req = inv.getArgument(0);
                        for (int c = 0; c < 2; c++) {
                            try (Connection stu = DriverManager.getConnection(PG.getJdbcUrl(), "assessment_student", stuPass)) {
                                stu.setAutoCommit(false);
                                try (PreparedStatement ps = stu.prepareStatement("SELECT security_internal.fn_bind_student_context(?)")) {
                                    ps.setString(1, sign(signingKey, stuId, "assessment_student"));
                                    ps.executeQuery();
                                }
                                try (PreparedStatement ps = stu.prepareStatement("SELECT security_internal.fn_cancel_student_submission(?)")) {
                                    ps.setObject(1, sub3Id);
                                    try (ResultSet rs = ps.executeQuery()) {
                                        assertTrue(rs.next());
                                        assertTrue(rs.getBoolean(1));
                                    }
                                }
                                stu.commit();
                            }
                        }
                        return new GradedSubmissionResult(
                                req.jobId(), req.fencingToken(), SubmissionGradingOutcome.PASSED,
                                "Passed", 100, true, 1, 1, 5L, 5L, "",
                                List.of(new GradedTestCaseResult(
                                        tcKey, 1, true, 100, GradedTestCaseOutcome.PASSED, true, 5L, 0,
                                        MemoryClassificationReason.NONE, OutputDiagnosticsStatus.clean(false),
                                        "1", "1", "1", "")),
                                CleanupStatus.CLEANUP_SUCCEEDED, "");
                    });

            WorkerRuntimeConfig v3Cfg = new WorkerRuntimeConfig(
                    "worker-v3-proc", 1, Duration.ofMillis(25), Duration.ofMillis(100), Duration.ofMillis(50),
                    Duration.ofSeconds(60), Duration.ofSeconds(15), Duration.ofSeconds(15), 50, 10);
            ScheduledExecutorService v3Sched = Executors.newScheduledThreadPool(1);
            try {
                ExecutionJobProcessor proc = new ExecutionJobProcessor(repo, shortGrading, v3Cfg, v3Sched);
                assertEquals(ProcessOutcome.CANCELLED_ACTIVE, proc.processOneJob());
            } finally {
                v3Sched.shutdownNow();
            }

            // Immediately enqueue sub4 after sub3 was cancelled -> MUST NOT hit active-submission block!
            UUID sub4Id;
            try (Connection stu = DriverManager.getConnection(PG.getJdbcUrl(), "assessment_student", stuPass)) {
                stu.setAutoCommit(false);
                try (PreparedStatement ps = stu.prepareStatement("SELECT security_internal.fn_bind_student_context(?)")) {
                    ps.setString(1, sign(signingKey, stuId, "assessment_student"));
                    ps.executeQuery();
                }
                try (PreparedStatement ps = stu.prepareStatement(
                        "SELECT security_internal.fn_enqueue_coding_submission(?, ?, 'Main.java', 'public class Main{}', ?)")) {
                    ps.setObject(1, offeringId);
                    ps.setObject(2, code1Id);
                    ps.setObject(3, UUID.randomUUID());
                    try (ResultSet rs = ps.executeQuery()) {
                        assertTrue(rs.next());
                        sub4Id = rs.getObject(1, UUID.class);
                    }
                }
                stu.commit();
            }
            ClaimResult claim4 = repo.claimNextPendingJob("worker-v3-1");
            assertEquals(ClaimResult.Outcome.CLAIMED, claim4.outcome());
            assertEquals(sub4Id, claim4.job().submissionId());
            assertTrue(repo.markSubmissionRunning(claim4.job().jobId(), sub4Id, claim4.job().fencingToken(), "worker-v3-1"));
            assertEquals(PublishOutcome.COMMITTED,
                    repo.publishResultFenced(claim4.job(), "worker-v3-1",
                            new GradedSubmissionResult(
                                    claim4.job().jobId(), claim4.job().fencingToken(),
                                    SubmissionGradingOutcome.PASSED, "All passed",
                                    100, true, 1, 1, 5L, 5L, "",
                                    List.of(new GradedTestCaseResult(
                                            tcKey, 1, true, 100, GradedTestCaseOutcome.PASSED, true, 5L, 0,
                                            MemoryClassificationReason.NONE, OutputDiagnosticsStatus.clean(false),
                                            "1", "1", "1", "")),
                                    CleanupStatus.CLEANUP_SUCCEEDED, ""),
                            Map.of(tcKey, tc1Id)));
        }

        try (Connection stu = DriverManager.getConnection(PG.getJdbcUrl(), "assessment_student", stuPass)) {
            stu.setAutoCommit(false);
            try (PreparedStatement ps = stu.prepareStatement("SELECT security_internal.fn_bind_student_context(?)")) {
                ps.setString(1, sign(signingKey, stuId, "assessment_student"));
                ps.executeQuery();
            }
            try (PreparedStatement ps = stu.prepareStatement("SELECT security_internal.fn_evaluate_chapter_unlock(?, ?)::text")) {
                ps.setObject(1, offeringId);
                ps.setObject(2, ch2Id);
                try (ResultSet rs = ps.executeQuery()) {
                    assertTrue(rs.next());
                    assertTrue(rs.getString(1).contains("\"unlocked\": true"));
                }
            }
            stu.commit();
        }

        try (Connection wrk = DriverManager.getConnection(PG.getJdbcUrl(), "assessment_worker", wrkPass);
             Statement st = wrk.createStatement()) {
            SQLException ex = assertThrows(SQLException.class, () -> st.executeQuery("SELECT * FROM public.course_offerings"));
            assertEquals("42501", ex.getSQLState());
            SQLException ex2 = assertThrows(SQLException.class, () -> st.executeQuery("SELECT * FROM security_internal.signing_keys"));
            assertEquals("42501", ex2.getSQLState());
        }
    }
}
