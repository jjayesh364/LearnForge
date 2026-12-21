package com.assessment.worker.db;

import com.assessment.worker.config.AppArmorMode;
import com.assessment.worker.config.DockerConnectionConfig;
import com.assessment.worker.config.SandboxLimitsConfig;
import com.assessment.worker.config.SeccompProfileLoader;
import com.assessment.worker.config.SeccompProfileLoader.VerifiedSeccompProfile;
import com.assessment.worker.config.WorkerDatabaseConfig;
import com.assessment.worker.config.WorkerRuntimeConfig;
import com.assessment.worker.docker.DockerClientFactory;
import com.assessment.worker.docker.DockerClientFactory.WorkerTransportBundle;
import com.assessment.worker.docker.DockerGateway;
import com.assessment.worker.docker.DockerJavaGateway;
import com.assessment.worker.docker.HardenedSandboxConfigFactory;
import com.assessment.worker.docker.OrphanContainerReaper;
import com.assessment.worker.docker.SandboxContainerLifecycle;
import com.assessment.worker.execution.CleanupStatus;
import com.assessment.worker.execution.DockerExecExecutor;
import com.assessment.worker.execution.ExecutionJobProcessor;
import com.assessment.worker.execution.ExecutionJobProcessor.ProcessOutcome;
import com.assessment.worker.execution.JobDeadline;
import com.assessment.worker.execution.MemoryClassificationReason;
import com.assessment.worker.execution.OutputDiagnosticsStatus;
import com.assessment.worker.execution.SandboxCompilationService;
import com.assessment.worker.execution.SandboxExecutionService;
import com.assessment.worker.execution.SandboxJobOrchestrator;
import com.assessment.worker.execution.SandboxWorkspaceService;
import com.assessment.worker.grading.GradedJobRequest;
import com.assessment.worker.grading.GradedSubmissionResult;
import com.assessment.worker.grading.GradedTestCaseOutcome;
import com.assessment.worker.grading.GradedTestCaseResult;
import com.assessment.worker.grading.GradedTestCaseSpec;
import com.assessment.worker.grading.SandboxGradingService;
import com.assessment.worker.grading.SubmissionGradingOutcome;
import com.assessment.worker.grading.WeightedScoreCalculator;
import com.zaxxer.hikari.HikariDataSource;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import javax.sql.DataSource;
import java.io.PrintWriter;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

/**
 * Stage 5.5 PostgreSQL 16 + live Docker integration tests verifying:
 * <ul>
 *   <li>Concurrent {@code FOR UPDATE SKIP LOCKED} claiming and bounded {@code <= 50} sweeping</li>
 *   <li>Pending cancellation atomic consistency (including preserved terminal submission states)</li>
 *   <li>Invalid-job single-tx {@code DEAD_LETTER} quarantine with zero container launches</li>
 *   <li>Expired-lease heartbeat fencing + D4 stale-lease reset &amp; partial result purge</li>
 *   <li>Immediate mid-execution live Docker container kill on {@code cancel_requested = TRUE}</li>
 *   <li>All six ambiguous-{@code COMMIT} reconciliation paths (A–F), fail-closed unknown handling,
 *       and multi-worker {@link JdbcLeaseLookupPort} + {@link OrphanContainerReaper} behavior</li>
 * </ul>
 *
 * <p>Live Docker assertions run on Windows Docker Desktop ({@code npipe://}) with explicit
 * {@link AppArmorMode#WSL2_DEV_DISABLED}; Ubuntu 24.04 production validation remains separate.</p>
 */
@Testcontainers
class WorkerLeaseFencingIT {

    private static final String HELLO_MAIN = """
            public class Main {
                public static void main(String[] args) {
                    System.out.println("ok");
                }
            }
            """;

    @Container
    static final PostgreSQLContainer<?> PG = PostgresTestSupport.newPostgresContainer();

    private static PostgresTestSupport.ProvisionedCredentials creds;
    private static HikariDataSource workerDataSource;
    private static WorkerDatabaseConfig workerDbConfig;
    private static UUID userId;
    private static UUID problemId;
    private static UUID testCaseId;

    @BeforeAll
    static void initDb() throws Exception {
        creds = PostgresTestSupport.provisionFreshV1ThenV2(PG);
        workerDbConfig = PostgresTestSupport.workerDbConfig(PG, creds.workerPassword(), 10);
        workerDataSource = WorkerDataSourceFactory.create(workerDbConfig);
        try (Connection admin = adminConn()) {
            userId = PostgresTestSupport.seedUser(admin, "lease-it@example.edu");
            problemId = PostgresTestSupport.seedProblem(admin, userId, 100, 2000);
            testCaseId = PostgresTestSupport.seedTestCase(admin, problemId, 1, true, "", "ok\n", 10);
        }
    }

    @AfterAll
    static void closeDb() {
        if (workerDataSource != null) {
            workerDataSource.close();
        }
    }

    @BeforeEach
    void cleanTables() throws SQLException {
        try (Connection admin = adminConn(); Statement st = admin.createStatement()) {
            st.execute("DELETE FROM coding_test_case_results");
            st.execute("DELETE FROM execution_jobs");
            st.execute("DELETE FROM coding_submissions");
            st.execute("DELETE FROM audit_logs");
        }
    }

    private static Connection adminConn() throws SQLException {
        return DriverManager.getConnection(PG.getJdbcUrl(), PG.getUsername(), PG.getPassword());
    }

    private static JdbcExecutionJobRepository newRepo() {
        return new JdbcExecutionJobRepository(workerDataSource, workerDbConfig);
    }

    private static WorkerRuntimeConfig quickRuntimeConfig(String workerId) {
        return new WorkerRuntimeConfig(
                workerId,
                2,
                Duration.ofMillis(25),
                Duration.ofMillis(100),
                Duration.ofMillis(150),
                Duration.ofSeconds(60),
                Duration.ofSeconds(15),
                Duration.ofSeconds(15),
                50,
                10
        );
    }

    @Test
    void concurrentSkipLockedClaimsAndBoundedSweeperNeverDuplicate() throws Exception {
        try (Connection admin = adminConn()) {
            UUID u1 = PostgresTestSupport.seedUser(admin, "skip1-" + UUID.randomUUID() + "@example.edu");
            UUID u2 = PostgresTestSupport.seedUser(admin, "skip2-" + UUID.randomUUID() + "@example.edu");
            PostgresTestSupport.seedSubmissionAndPendingJob(
                    admin, problemId, u1, "Main.java", HELLO_MAIN, false, 2, Instant.now().minusSeconds(2));
            PostgresTestSupport.seedSubmissionAndPendingJob(
                    admin, problemId, u2, "Main.java", HELLO_MAIN, false, 2, Instant.now().minusSeconds(1));
        }

        JdbcExecutionJobRepository repo = newRepo();
        CyclicBarrier barrier = new CyclicBarrier(2);
        try (ExecutorService pool = Executors.newFixedThreadPool(2)) {
            Future<ClaimResult> f1 = pool.submit(() -> {
                barrier.await(5, TimeUnit.SECONDS);
                return repo.claimNextPendingJob("worker-c1");
            });
            Future<ClaimResult> f2 = pool.submit(() -> {
                barrier.await(5, TimeUnit.SECONDS);
                return repo.claimNextPendingJob("worker-c2");
            });
            ClaimResult r1 = f1.get(10, TimeUnit.SECONDS);
            ClaimResult r2 = f2.get(10, TimeUnit.SECONDS);
            assertEquals(ClaimResult.Outcome.CLAIMED, r1.outcome());
            assertEquals(ClaimResult.Outcome.CLAIMED, r2.outcome());
            Set<UUID> claimedIds = Set.of(r1.job().jobId(), r2.job().jobId());
            assertEquals(2, claimedIds.size(), "SKIP LOCKED must never claim same job twice");
        }

        // Seed 60 stale-leased jobs and verify single-batch limit <= 50 + concurrent 2-sweeper zero duplicates
        cleanTables();
        try (Connection admin = adminConn()) {
            for (int i = 0; i < 60; i++) {
                UUID u = PostgresTestSupport.seedUser(admin, "sweep-" + i + "@example.edu");
                var seeded = PostgresTestSupport.seedSubmissionAndPendingJob(
                        admin, problemId, u, "Main.java", HELLO_MAIN, false, 1, Instant.now());
                try (PreparedStatement ps = admin.prepareStatement("""
                        UPDATE execution_jobs
                        SET status = 'LEASED', worker_id = 'dead-w', attempt_count = 1, fencing_token = 1,
                            job_started_at = NOW() - INTERVAL '90 seconds',
                            locked_until = NOW() - INTERVAL '10 seconds'
                        WHERE id = ?""")) {
                    ps.setObject(1, seeded.jobId());
                    ps.executeUpdate();
                }
            }
        }

        SweepSummary firstBounded = repo.sweepStaleLeases(50, 1);
        assertEquals(1, firstBounded.batchesProcessed());
        assertEquals(50, firstBounded.requeuedCount() + firstBounded.cancelledCount() + firstBounded.deadLetteredCount(),
                "Single batch of size 50 must cap at <= 50 rows");
        assertEquals(50, firstBounded.deadLetteredCount());

        // Remaining 10 across 2 concurrent sweepers must sum cleanly to 10
        CyclicBarrier sweepBarrier = new CyclicBarrier(2);
        try (ExecutorService pool = Executors.newFixedThreadPool(2)) {
            Callable<SweepSummary> work = () -> {
                sweepBarrier.await(5, TimeUnit.SECONDS);
                return repo.sweepStaleLeases(50, 2);
            };
            Future<SweepSummary> s1 = pool.submit(work);
            Future<SweepSummary> s2 = pool.submit(work);
            int remainingProcessed = s1.get(10, TimeUnit.SECONDS).deadLetteredCount()
                    + s2.get(10, TimeUnit.SECONDS).deadLetteredCount();
            assertEquals(10, remainingProcessed);
        }
        try (Connection admin = adminConn(); Statement st = admin.createStatement();
             ResultSet rs = st.executeQuery("SELECT COUNT(*) FROM audit_logs WHERE action = 'CODING_EXECUTION_SYSTEM_ERROR'")) {
            assertTrue(rs.next());
            assertEquals(60, rs.getInt(1), "Exactly 60 unique audits must exist without duplicates");
        }
    }

    @Test
    void pendingCancelTransitionsJobAndSubmissionConsistentlyAndPreservesTerminalSubmission() throws Exception {
        UUID jobQueuedId;
        UUID subQueuedId;
        UUID jobTerminalId;
        UUID subTerminalId;
        try (Connection admin = adminConn()) {
            UUID u1 = PostgresTestSupport.seedUser(admin, "pc1-" + UUID.randomUUID() + "@example.edu");
            UUID u2 = PostgresTestSupport.seedUser(admin, "pc2-" + UUID.randomUUID() + "@example.edu");
            var s1 = PostgresTestSupport.seedSubmissionAndPendingJob(
                    admin, problemId, u1, "Main.java", HELLO_MAIN, true, 2, Instant.now().minusSeconds(10));
            jobQueuedId = s1.jobId();
            subQueuedId = s1.submissionId();

            var s2 = PostgresTestSupport.seedSubmissionAndPendingJob(
                    admin, problemId, u2, "Main.java", HELLO_MAIN, true, 2, Instant.now());
            jobTerminalId = s2.jobId();
            subTerminalId = s2.submissionId();
            try (PreparedStatement ps = admin.prepareStatement(
                    "UPDATE coding_submissions SET status = 'PASSED', completed_at = NOW() WHERE id = ?")) {
                ps.setObject(1, subTerminalId);
                ps.executeUpdate();
            }
        }

        JdbcExecutionJobRepository repo = newRepo();
        SandboxGradingService mockGrading = mock(SandboxGradingService.class);
        ScheduledExecutorService sched = Executors.newScheduledThreadPool(1);
        try {
            ExecutionJobProcessor processor = new ExecutionJobProcessor(
                    repo, mockGrading, quickRuntimeConfig("worker-pending-cancel"), sched);
            assertEquals(ProcessOutcome.CANCELLED_PENDING, processor.processOneJob());
            assertEquals(ProcessOutcome.CANCELLED_PENDING, processor.processOneJob());
            verifyNoInteractions(mockGrading);
        } finally {
            sched.shutdownNow();
        }

        try (Connection admin = adminConn()) {
            assertJobAndSubmission(admin, jobQueuedId, "CANCELLED", subQueuedId, "CANCELLED", true);
            assertJobAndSubmission(admin, jobTerminalId, "CANCELLED", subTerminalId, "PASSED", true);
            assertAuditCount(admin, "CODING_SUBMISSION_CANCELLED", subQueuedId.toString(), 1);
            assertAuditCount(admin, "CODING_SUBMISSION_CANCELLED", subTerminalId.toString(), 0);
        }
    }

    @Test
    void invalidPayloadQuarantinesToDeadLetterWithZeroContainersAndNoReclaim() throws Exception {
        UUID badFileJob;
        UUID badFileSub;
        UUID tooManyCasesProblem = PostgresTestSupport.seedProblem(adminConn(), userId, 100, 1000);
        try (Connection admin = adminConn()) {
            UUID u1 = PostgresTestSupport.seedUser(admin, "inv1-" + UUID.randomUUID() + "@example.edu");
            var bad1 = PostgresTestSupport.seedSubmissionAndPendingJob(
                    admin, problemId, u1, "Main.java", "   ", false, 2, Instant.now().minusSeconds(5));
            badFileJob = bad1.jobId();
            badFileSub = bad1.submissionId();

            for (int i = 1; i <= 26; i++) {
                PostgresTestSupport.seedTestCase(admin, tooManyCasesProblem, i, true, "", "ok", 1);
            }
        }
        UUID tooManyJob;
        UUID tooManySub;
        try (Connection admin = adminConn()) {
            UUID u2 = PostgresTestSupport.seedUser(admin, "inv2-" + UUID.randomUUID() + "@example.edu");
            var bad2 = PostgresTestSupport.seedSubmissionAndPendingJob(
                    admin, tooManyCasesProblem, u2, "Main.java", HELLO_MAIN, false, 2, Instant.now());
            tooManyJob = bad2.jobId();
            tooManySub = bad2.submissionId();
        }

        JdbcExecutionJobRepository repo = newRepo();
        SandboxGradingService mockGrading = mock(SandboxGradingService.class);
        ScheduledExecutorService sched = Executors.newScheduledThreadPool(1);
        try {
            ExecutionJobProcessor processor = new ExecutionJobProcessor(
                    repo, mockGrading, quickRuntimeConfig("worker-quarantine"), sched);
            assertEquals(ProcessOutcome.QUARANTINED_INVALID, processor.processOneJob());
            assertEquals(ProcessOutcome.QUARANTINED_INVALID, processor.processOneJob());
            assertEquals(ProcessOutcome.IDLE, processor.processOneJob(), "Quarantined DEAD_LETTER jobs must not loop");
            verifyNoInteractions(mockGrading);
        } finally {
            sched.shutdownNow();
        }

        try (Connection admin = adminConn()) {
            assertJobAndSubmission(admin, badFileJob, "DEAD_LETTER", badFileSub, "SYSTEM_ERROR", true);
            assertJobAndSubmission(admin, tooManyJob, "DEAD_LETTER", tooManySub, "SYSTEM_ERROR", true);
            assertAuditCount(admin, "CODING_EXECUTION_SYSTEM_ERROR", badFileSub.toString(), 1);
            assertAuditCount(admin, "CODING_EXECUTION_SYSTEM_ERROR", tooManySub.toString(), 1);
        }
    }

    @Test
    void expiredHeartbeatFailsClosedAndStaleLeaseSweeperAppliesD4ResetAndPurge() throws Exception {
        UUID jobId;
        UUID subId;
        try (Connection admin = adminConn()) {
            var seeded = PostgresTestSupport.seedSubmissionAndPendingJob(
                    admin, problemId, userId, "Main.java", HELLO_MAIN, false, 2, Instant.now());
            jobId = seeded.jobId();
            subId = seeded.submissionId();
        }

        JdbcExecutionJobRepository repo = newRepo();
        ClaimResult claimA = repo.claimNextPendingJob("worker-a");
        assertEquals(ClaimResult.Outcome.CLAIMED, claimA.outcome());
        long token1 = claimA.job().fencingToken();
        assertTrue(repo.markSubmissionRunning(jobId, subId, token1, "worker-a"));

        // Seed a stale partial test result row & expire locked_until in PG
        try (Connection wrk = DriverManager.getConnection(PG.getJdbcUrl(), "assessment_worker", creds.workerPassword());
             PreparedStatement ps = wrk.prepareStatement("""
                     INSERT INTO coding_test_case_results
                     (id, submission_id, test_case_id, case_order, is_public, weight, outcome, passed,
                      memory_classification_reason, diagnostic_excerpt_truncated, raw_output_limit_exceeded, comparison_data_incomplete)
                     VALUES (?, ?, ?, 1, TRUE, 10, 'PASSED', TRUE, 'NONE', FALSE, FALSE, FALSE)""")) {
            ps.setObject(1, UUID.randomUUID());
            ps.setObject(2, subId);
            ps.setObject(3, testCaseId);
            ps.executeUpdate();
        }
        try (Connection admin = adminConn();
             PreparedStatement ps = admin.prepareStatement(
                     "UPDATE execution_jobs SET locked_until = NOW() - INTERVAL '5 seconds' WHERE id = ?")) {
            ps.setObject(1, jobId);
            ps.executeUpdate();
        }

        // Expired lease must NOT renew
        assertEquals(HeartbeatResult.LEASE_LOST_OR_CANCELLED,
                repo.renewLease(jobId, token1, claimA.job().jobStartedAt().plusSeconds(120)));

        // Sweeper performs D4 reset (attempt 1 < max_attempts 2) -> PENDING, QUEUED, started_at = NULL
        SweepSummary swept = repo.sweepStaleLeases(50, 1);
        assertEquals(1, swept.requeuedCount());
        try (Connection admin = adminConn();
             PreparedStatement ps = admin.prepareStatement("""
                     SELECT ej.status, ej.worker_id, cs.status, cs.started_at
                     FROM execution_jobs ej
                     JOIN coding_submissions cs ON cs.id = ej.submission_id
                     WHERE ej.id = ?""")) {
            ps.setObject(1, jobId);
            try (ResultSet rs = ps.executeQuery()) {
                assertTrue(rs.next());
                assertEquals("PENDING", rs.getString(1));
                assertNull(rs.getString(2));
                assertEquals("QUEUED", rs.getString(3));
                assertNull(rs.getTimestamp(4), "D4 reset must clear started_at");
            }
        }

        // Worker B reclaims (token = 2) and publishes cleanly, purging Worker A's stale token-1 result row
        ClaimResult claimB = repo.claimNextPendingJob("worker-b");
        assertEquals(ClaimResult.Outcome.CLAIMED, claimB.outcome());
        assertEquals(token1 + 1, claimB.job().fencingToken());
        assertTrue(repo.markSubmissionRunning(jobId, subId, claimB.job().fencingToken(), "worker-b"));

        GradedSubmissionResult res = samplePassedResult(claimB.job());
        assertEquals(PublishOutcome.COMMITTED,
                repo.publishResultFenced(claimB.job(), "worker-b", res, Map.of(testCaseId.toString(), testCaseId)));

        try (Connection admin = adminConn();
             PreparedStatement ps = admin.prepareStatement(
                     "SELECT COUNT(*) FROM coding_test_case_results WHERE submission_id = ?")) {
            ps.setObject(1, subId);
            try (ResultSet rs = ps.executeQuery()) {
                assertTrue(rs.next());
                assertEquals(1, rs.getInt(1), "Worker B publish must purge token-1 stale partial result");
            }
        }

        // Expired lease with attempt_count >= max_attempts -> DEAD_LETTER + partial results purged + terminal submission untouched if already PASSED
        try (Connection admin = adminConn()) {
            var sMax = PostgresTestSupport.seedSubmissionAndPendingJob(
                    admin, problemId, userId, "Main.java", HELLO_MAIN, false, 1, Instant.now());
            ClaimResult cMax = repo.claimNextPendingJob("worker-c");
            assertEquals(ClaimResult.Outcome.CLAIMED, cMax.outcome());
            try (PreparedStatement ps = admin.prepareStatement("""
                    INSERT INTO coding_test_case_results
                    (id, submission_id, test_case_id, case_order, is_public, weight, outcome, passed,
                     memory_classification_reason, diagnostic_excerpt_truncated, raw_output_limit_exceeded, comparison_data_incomplete)
                    VALUES (?, ?, ?, 1, TRUE, 10, 'WRONG_ANSWER', FALSE, 'NONE', FALSE, FALSE, FALSE)""")) {
                ps.setObject(1, UUID.randomUUID());
                ps.setObject(2, sMax.submissionId());
                ps.setObject(3, testCaseId);
                ps.executeUpdate();
            }
            try (PreparedStatement ps = admin.prepareStatement(
                    "UPDATE execution_jobs SET locked_until = NOW() - INTERVAL '5 seconds' WHERE id = ?")) {
                ps.setObject(1, sMax.jobId());
                ps.executeUpdate();
            }
            SweepSummary deadSweep = repo.sweepStaleLeases(50, 1);
            assertEquals(1, deadSweep.deadLetteredCount());
            assertJobAndSubmission(admin, sMax.jobId(), "DEAD_LETTER", sMax.submissionId(), "SYSTEM_ERROR", true);
            assertResultCount(admin, sMax.submissionId(), 0);
        }
    }

    @Test
    void activeCancellationKillsLiveDockerContainerImmediatelyAndCleansZeroLeftovers() throws Exception {
        String slowMain = """
                public class Main {
                    public static void main(String[] args) throws Exception {
                        Thread.sleep(1900);
                        System.out.println("ok");
                    }
                }
                """;
        UUID slowProblemId;
        UUID jobId;
        UUID subId;
        try (Connection admin = adminConn()) {
            slowProblemId = PostgresTestSupport.seedProblem(admin, userId, 100, 2000);
            PostgresTestSupport.seedTestCase(admin, slowProblemId, 1, true, "", "ok\n", 10);
            var seeded = PostgresTestSupport.seedSubmissionAndPendingJob(
                    admin, slowProblemId, userId, "Main.java", slowMain, false, 2, Instant.now());
            jobId = seeded.jobId();
            subId = seeded.submissionId();
        }

        DockerConnectionConfig dockerConfig = DockerConnectionConfig.fromEnvironment(
                Map.of("WORKER_INSTANCE_ID", "worker-live-cancel"),
                Path.of(System.getProperty("user.home")),
                System.getProperty("os.name", ""),
                Files::exists
        );
        VerifiedSeccompProfile seccomp = SeccompProfileLoader.loadFromEnvironment(Map.of());
        WorkerRuntimeConfig runtimeCfg = quickRuntimeConfig("worker-live-cancel");

        try (WorkerTransportBundle bundle = DockerClientFactory.createTransportBundle(dockerConfig);
             DockerGateway gateway = new DockerJavaGateway(bundle);
             SandboxContainerLifecycle lifecycle = new SandboxContainerLifecycle(
                     gateway, dockerConfig, SandboxLimitsConfig.standardM2Defaults(), AppArmorMode.WSL2_DEV_DISABLED,
                     new HardenedSandboxConfigFactory(dockerConfig, SandboxLimitsConfig.standardM2Defaults(),
                             AppArmorMode.WSL2_DEV_DISABLED, seccomp))) {

            DockerExecExecutor execExecutor = new DockerExecExecutor(gateway);
            SandboxJobOrchestrator orchestrator = new SandboxJobOrchestrator(
                    lifecycle,
                    new SandboxWorkspaceService(execExecutor),
                    new SandboxCompilationService(execExecutor),
                    new SandboxExecutionService(execExecutor, gateway, lifecycle)
            );
            SandboxGradingService gradingService = new SandboxGradingService(orchestrator);
            ScheduledExecutorService scheduler = Executors.newScheduledThreadPool(2);
            try {
                ExecutionJobProcessor processor = new ExecutionJobProcessor(
                        newRepo(), gradingService, runtimeCfg, scheduler);
                long startedMs = System.currentTimeMillis();
                try (ExecutorService pool = Executors.newSingleThreadExecutor()) {
                    Future<ProcessOutcome> outcomeFuture = pool.submit(processor::processOneJob);

                    // Wait for job to become LEASED, then request active cancellation while compiling/running
                    boolean leased = false;
                    long waitLimit = System.currentTimeMillis() + 10_000L;
                    try (Connection admin = adminConn()) {
                        while (System.currentTimeMillis() < waitLimit) {
                            try (PreparedStatement ps = admin.prepareStatement(
                                    "SELECT status FROM execution_jobs WHERE id = ?")) {
                                ps.setObject(1, jobId);
                                try (ResultSet rs = ps.executeQuery()) {
                                    if (rs.next() && "LEASED".equals(rs.getString(1))) {
                                        leased = true;
                                        break;
                                    }
                                }
                            }
                            Thread.sleep(25);
                        }
                        assertTrue(leased, "Job must be claimed and LEASED");
                        Thread.sleep(300);
                        try (PreparedStatement ps = admin.prepareStatement(
                                "UPDATE execution_jobs SET cancel_requested = TRUE WHERE id = ?")) {
                            ps.setObject(1, jobId);
                            ps.executeUpdate();
                        }
                    }

                    ProcessOutcome outcome = outcomeFuture.get(15, TimeUnit.SECONDS);
                    long elapsedMs = System.currentTimeMillis() - startedMs;
                    assertEquals(ProcessOutcome.CANCELLED_ACTIVE, outcome);
                    assertTrue(elapsedMs < 15_000L, "Expected rapid active cancellation kill, took " + elapsedMs + " ms");
                }
            } finally {
                scheduler.shutdownNow();
            }

            assertTrue(gateway.listSandboxContainers().isEmpty(), "Zero leftover sandbox containers allowed after cancel kill");
        }

        try (Connection admin = adminConn()) {
            assertJobAndSubmission(admin, jobId, "CANCELLED", subId, "CANCELLED", true);
            assertResultCount(admin, subId, 0);
            assertAuditCount(admin, "CODING_SUBMISSION_CANCELLED", subId.toString(), 1);
        }
    }

    @Test
    void allSixAmbiguousCommitPathsReconcileCleanlyAndLeaseLookupIsFailClosed() throws Exception {
        long[] fastBackoff = {10L};

        // --- PATH D (Valid Claim): committed-before-SQLException & rolled-back-before-SQLException ---
        UUID dCommitJob;
        UUID dCommitSub;
        UUID dRollbackJob;
        try (Connection admin = adminConn()) {
            var s1 = PostgresTestSupport.seedSubmissionAndPendingJob(
                    admin, problemId, userId, "Main.java", HELLO_MAIN, false, 2, Instant.now().minusSeconds(5));
            dCommitJob = s1.jobId();
            dCommitSub = s1.submissionId();
        }
        JdbcExecutionJobRepository pathDCommitRepo = new JdbcExecutionJobRepository(
                workerDataSource, workerDbConfig.queryTimeoutSeconds(), fastBackoff,
                conn -> { conn.commit(); throw new SQLException("simulated pipe drop post-commit", "08006"); });
        ClaimResult dCommitRes = pathDCommitRepo.claimNextPendingJob("worker-pathD-commit");
        assertEquals(ClaimResult.Outcome.CLAIMED, dCommitRes.outcome(), "Committed Path D must reconcile to CLAIMED");
        assertEquals(dCommitJob, dCommitRes.job().jobId());

        try (Connection admin = adminConn()) {
            UUID u2 = PostgresTestSupport.seedUser(admin, "pathd2-" + UUID.randomUUID() + "@example.edu");
            var s2 = PostgresTestSupport.seedSubmissionAndPendingJob(
                    admin, problemId, u2, "Main.java", HELLO_MAIN, false, 2, Instant.now().minusSeconds(30));
            dRollbackJob = s2.jobId();
        }
        JdbcExecutionJobRepository pathDRollbackRepo = new JdbcExecutionJobRepository(
                workerDataSource, workerDbConfig.queryTimeoutSeconds(), fastBackoff,
                conn -> { conn.rollback(); throw new SQLException("simulated pipe drop pre-commit", "08006"); });
        ClaimResult dRollbackRes = pathDRollbackRepo.claimNextPendingJob("worker-pathD-rb");
        assertEquals(ClaimResult.Outcome.EMPTY, dRollbackRes.outcome(),
                "Rolled-back Path D must reconcile to EMPTY and never start container");
        // Verify clean reclaim works afterward
        ClaimResult dReclaim = newRepo().claimNextPendingJob("worker-pathD-real");
        assertEquals(ClaimResult.Outcome.CLAIMED, dReclaim.outcome());
        assertEquals(dRollbackJob, dReclaim.job().jobId());

        // --- PATH F (Pending Cancellation): committed vs rolled-back ---
        UUID fJob;
        UUID fSub;
        try (Connection admin = adminConn()) {
            UUID uF = PostgresTestSupport.seedUser(admin, "pathf-" + UUID.randomUUID() + "@example.edu");
            var sF = PostgresTestSupport.seedSubmissionAndPendingJob(
                    admin, problemId, uF, "Main.java", HELLO_MAIN, true, 2, Instant.now());
            fJob = sF.jobId();
            fSub = sF.submissionId();
        }
        ClaimResult fRb = pathDRollbackRepo.claimNextPendingJob("worker-pathF-rb");
        assertEquals(ClaimResult.Outcome.EMPTY, fRb.outcome());
        ClaimResult fCm = pathDCommitRepo.claimNextPendingJob("worker-pathF-cm");
        assertEquals(ClaimResult.Outcome.CANCELLED_PENDING, fCm.outcome());
        try (Connection admin = adminConn()) {
            assertJobAndSubmission(admin, fJob, "CANCELLED", fSub, "CANCELLED", true);
            assertAuditCount(admin, "CODING_SUBMISSION_CANCELLED", fSub.toString(), 1);
        }

        // --- PATH B (Invalid-Job Quarantine): committed vs rolled-back ---
        UUID bJob;
        UUID bSub;
        try (Connection admin = adminConn()) {
            UUID uB = PostgresTestSupport.seedUser(admin, "pathb-" + UUID.randomUUID() + "@example.edu");
            var sB = PostgresTestSupport.seedSubmissionAndPendingJob(
                    admin, problemId, uB, "Main.java", "   ", false, 2, Instant.now());
            bJob = sB.jobId();
            bSub = sB.submissionId();
        }
        ClaimResult bRb = pathDRollbackRepo.claimNextPendingJob("worker-pathB-rb");
        assertEquals(ClaimResult.Outcome.EMPTY, bRb.outcome());
        ClaimResult bCm = pathDCommitRepo.claimNextPendingJob("worker-pathB-cm");
        assertEquals(ClaimResult.Outcome.QUARANTINED_INVALID, bCm.outcome());
        try (Connection admin = adminConn()) {
            assertJobAndSubmission(admin, bJob, "DEAD_LETTER", bSub, "SYSTEM_ERROR", true);
            assertAuditCount(admin, "CODING_EXECUTION_SYSTEM_ERROR", bSub.toString(), 1);
        }

        // --- PATH C (Fenced Publish): committed-before-throw -> ALREADY_COMMITTED; rolled-back-once -> retries cleanly to COMMITTED ---
        ClaimedJob jobToPublish = dCommitRes.job();
        GradedSubmissionResult graded = samplePassedResult(jobToPublish);
        Map<String, UUID> tcMap = Map.of(testCaseId.toString(), testCaseId);

        AtomicInteger hookCalls = new AtomicInteger(0);
        JdbcExecutionJobRepository pathCRollbackThenSuccessRepo = new JdbcExecutionJobRepository(
                workerDataSource, workerDbConfig.queryTimeoutSeconds(), fastBackoff,
                conn -> {
                    if (hookCalls.incrementAndGet() == 1) {
                        conn.rollback();
                        throw new SQLException("simulated transient commit loss", "08006");
                    }
                    conn.commit();
                });
        PublishOutcome pubRetry = pathCRollbackThenSuccessRepo.publishResultFenced(
                jobToPublish, "worker-pathD-commit", graded, tcMap);
        assertEquals(PublishOutcome.COMMITTED, pubRetry);
        assertEquals(2, hookCalls.get());

        // Now test Path C when COMMIT actually succeeded on another valid job
        ClaimedJob jobPublish2 = dReclaim.job();
        PublishOutcome pubAlreadyCommitted = pathDCommitRepo.publishResultFenced(
                jobPublish2, "worker-pathD-real", samplePassedResult(jobPublish2), tcMap);
        assertEquals(PublishOutcome.ALREADY_COMMITTED, pubAlreadyCommitted);

        // --- PATH A (Active Cancellation): committed-before-throw -> CANCELLED; rolled-back-then-throw -> STALE_OR_SUPERSEDED (safe retry) ---
        UUID aJobId;
        UUID aSubId;
        try (Connection admin = adminConn()) {
            UUID uA = PostgresTestSupport.seedUser(admin, "patha-" + UUID.randomUUID() + "@example.edu");
            var sA = PostgresTestSupport.seedSubmissionAndPendingJob(
                    admin, problemId, uA, "Main.java", HELLO_MAIN, false, 2, Instant.now());
            aJobId = sA.jobId();
            aSubId = sA.submissionId();
        }
        ClaimResult aClaim = newRepo().claimNextPendingJob("worker-pathA");
        assertEquals(ClaimResult.Outcome.CLAIMED, aClaim.outcome());
        try (Connection admin = adminConn();
             PreparedStatement ps = admin.prepareStatement("UPDATE execution_jobs SET cancel_requested = TRUE WHERE id = ?")) {
            ps.setObject(1, aJobId);
            ps.executeUpdate();
        }
        CancelOutcome aRb = pathDRollbackRepo.finalizeActiveCancellation(aJobId, aSubId, aClaim.job().fencingToken(), "worker-pathA");
        assertEquals(CancelOutcome.STALE_OR_SUPERSEDED, aRb);
        CancelOutcome aCm = pathDCommitRepo.finalizeActiveCancellation(aJobId, aSubId, aClaim.job().fencingToken(), "worker-pathA");
        assertEquals(CancelOutcome.CANCELLED, aCm);

        // --- PATH E (Stale-Lease Sweeper): committed-before-throw reconciles counts cleanly ---
        try (Connection admin = adminConn()) {
            UUID uE = PostgresTestSupport.seedUser(admin, "pathe-" + UUID.randomUUID() + "@example.edu");
            var sE = PostgresTestSupport.seedSubmissionAndPendingJob(
                    admin, problemId, uE, "Main.java", HELLO_MAIN, false, 1, Instant.now());
            newRepo().claimNextPendingJob("worker-pathE");
            try (PreparedStatement ps = admin.prepareStatement(
                    "UPDATE execution_jobs SET locked_until = NOW() - INTERVAL '5 seconds' WHERE id = ?")) {
                ps.setObject(1, sE.jobId());
                ps.executeUpdate();
            }
        }
        SweepSummary pathERes = pathDCommitRepo.sweepStaleLeases(50, 1);
        assertEquals(1, pathERes.deadLetteredCount());
        assertFalse(pathERes.unknownCommitEncountered());

        // --- OUTCOME_UNKNOWN fail-closed when both COMMIT and read-back fail ---
        UUID unkJob;
        UUID unkSub;
        try (Connection admin = adminConn()) {
            UUID uU = PostgresTestSupport.seedUser(admin, "pathu-" + UUID.randomUUID() + "@example.edu");
            var sU = PostgresTestSupport.seedSubmissionAndPendingJob(
                    admin, problemId, uU, "Main.java", HELLO_MAIN, false, 2, Instant.now());
            unkJob = sU.jobId();
            unkSub = sU.submissionId();
        }
        DataSource failReadDataSource = failOnReadOnlyDataSource(workerDataSource);
        JdbcExecutionJobRepository failUnknownRepo = new JdbcExecutionJobRepository(
                failReadDataSource, workerDbConfig.queryTimeoutSeconds(), fastBackoff,
                conn -> { conn.rollback(); throw new SQLException("DB offline during commit", "08006"); });
        assertEquals(ClaimResult.Outcome.OUTCOME_UNKNOWN,
                failUnknownRepo.claimNextPendingJob("worker-unknown").outcome());

        // --- JdbcLeaseLookupPort: ACTIVE, EXPIRED, UNKNOWN ---
        JdbcLeaseLookupPort leasePort = new JdbcLeaseLookupPort(workerDataSource, workerDbConfig.queryTimeoutSeconds());
        ClaimResult activeClaim = newRepo().claimNextPendingJob("worker-lease-check");
        assertEquals(ClaimResult.Outcome.CLAIMED, activeClaim.outcome());
        assertEquals(LeaseStatus.ACTIVE, leasePort.lookupLease(new ContainerLeaseQuery(
                activeClaim.job().jobId(), "worker-lease-check", activeClaim.job().fencingToken())));
        assertEquals(LeaseStatus.EXPIRED, leasePort.lookupLease(new ContainerLeaseQuery(
                activeClaim.job().jobId(), "worker-lease-check", activeClaim.job().fencingToken() - 1)));
        assertEquals(LeaseStatus.UNKNOWN, leasePort.lookupLease(new ContainerLeaseQuery(
                activeClaim.job().jobId(), "worker-lease-check", activeClaim.job().fencingToken() + 1)));

        DataSource offlineDs = mock(DataSource.class);
        org.mockito.Mockito.when(offlineDs.getConnection()).thenThrow(new SQLException("DB unreachable"));
        assertEquals(LeaseStatus.UNKNOWN, new JdbcLeaseLookupPort(offlineDs, 2).lookupLease(
                new ContainerLeaseQuery(activeClaim.job().jobId(), "worker-lease-check", 1L)));

        // Suppress unused variable warnings cleanly
        assertNotNull(dCommitSub);
        assertNotNull(unkJob);
        assertNotNull(unkSub);
    }

    @Test
    void enforcesPassingScoreBounds1To100AcrossPostgresConstraintRepositoryAndGrading() throws Exception {
        try (Connection admin = adminConn()) {
            // 0 and > 100 must be rejected by PostgreSQL CHECK constraint chk_coding_problems_passing_score (23514)
            for (int invalidPassingScore : List.of(0, -1, 101)) {
                SQLException ex = org.junit.jupiter.api.Assertions.assertThrows(SQLException.class,
                        () -> PostgresTestSupport.seedProblem(admin, userId, invalidPassingScore, 1000),
                        "PostgreSQL must reject passing_score_percent=" + invalidPassingScore);
                assertEquals("23514", ex.getSQLState(),
                        "Expected CHECK violation 23514 for passing_score_percent=" + invalidPassingScore);
            }

            // Boundary values 1 and 100 must be accepted by PostgreSQL, claimed cleanly by worker repo, and match grading bounds
            UUID probMinId = PostgresTestSupport.seedProblem(admin, userId, 1, 1000);
            UUID tcMinId = PostgresTestSupport.seedTestCase(admin, probMinId, 1, true, "", "ok\n", 10);
            UUID uMin = PostgresTestSupport.seedUser(admin, "pass-min-" + UUID.randomUUID() + "@example.edu");
            PostgresTestSupport.seedSubmissionAndPendingJob(
                    admin, probMinId, uMin, "Main.java", HELLO_MAIN, false, 2, Instant.now().minusSeconds(2));

            UUID probMaxId = PostgresTestSupport.seedProblem(admin, userId, 100, 1000);
            UUID tcMaxId = PostgresTestSupport.seedTestCase(admin, probMaxId, 1, true, "", "ok\n", 10);
            UUID uMax = PostgresTestSupport.seedUser(admin, "pass-max-" + UUID.randomUUID() + "@example.edu");
            PostgresTestSupport.seedSubmissionAndPendingJob(
                    admin, probMaxId, uMax, "Main.java", HELLO_MAIN, false, 2, Instant.now());

            JdbcExecutionJobRepository repo = newRepo();
            ClaimResult claimMin = repo.claimNextPendingJob("worker-bound-1");
            assertEquals(ClaimResult.Outcome.CLAIMED, claimMin.outcome());
            assertEquals(1, claimMin.job().passingScorePercent());

            ClaimResult claimMax = repo.claimNextPendingJob("worker-bound-100");
            assertEquals(ClaimResult.Outcome.CLAIMED, claimMax.outcome());
            assertEquals(100, claimMax.job().passingScorePercent());

            // Verify application & repository validation agree strictly on [1..100]
            GradedTestCaseResult passedCase = new GradedTestCaseResult(
                    tcMinId.toString(), 1, true, 10, GradedTestCaseOutcome.PASSED, true, 5L, 0,
                    MemoryClassificationReason.NONE, OutputDiagnosticsStatus.clean(false), "", "ok\n", "ok\n", "");
            assertTrue(WeightedScoreCalculator.calculate(1, List.of(passedCase)).passed());
            assertTrue(WeightedScoreCalculator.calculate(100, List.of(passedCase)).passed());
            org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class,
                    () -> WeightedScoreCalculator.calculate(0, List.of(passedCase)));
            org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class,
                    () -> WeightedScoreCalculator.calculate(101, List.of(passedCase)));

            SandboxGradingService gradingService = new SandboxGradingService(mock(SandboxJobOrchestrator.class));
            List<GradedTestCaseSpec> specs = List.of(
                    GradedTestCaseSpec.publicCase(tcMaxId.toString(), 1, 10, "", "ok\n"));
            org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class,
                    () -> gradingService.grade(new GradedJobRequest(UUID.randomUUID(), 1L, HELLO_MAIN, 0, specs)));
            org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class,
                    () -> gradingService.grade(new GradedJobRequest(UUID.randomUUID(), 1L, HELLO_MAIN, 101, specs)));
        }
    }

    @Test
    void reconcilesExpiredRequeuedAndDbOutageCancellationAccurately() throws Exception {
        // 1. Lease expires + sweeper requeues mid-execution -> CancelOutcome.STALE_OR_SUPERSEDED & CANCEL_STALE_OR_SUPERSEDED
        UUID requeuedJobId;
        UUID requeuedSubId;
        try (Connection admin = adminConn()) {
            UUID u1 = PostgresTestSupport.seedUser(admin, "cancel-requeue-" + UUID.randomUUID() + "@example.edu");
            var s1 = PostgresTestSupport.seedSubmissionAndPendingJob(
                    admin, problemId, u1, "Main.java", HELLO_MAIN, false, 2, Instant.now());
            requeuedJobId = s1.jobId();
            requeuedSubId = s1.submissionId();
        }

        JdbcExecutionJobRepository repo = newRepo();
        SandboxGradingService controlledGrading = mock(SandboxGradingService.class);
        ScheduledExecutorService sched = Executors.newScheduledThreadPool(2);
        try {
            org.mockito.Mockito.when(controlledGrading.grade(
                    org.mockito.ArgumentMatchers.any(GradedJobRequest.class),
                    org.mockito.ArgumentMatchers.any(com.assessment.worker.execution.JobCancellationSignal.class)))
                    .thenAnswer(inv -> {
                        com.assessment.worker.execution.JobCancellationSignal sig = inv.getArgument(1);
                        try (Connection admin = adminConn();
                             PreparedStatement ps = admin.prepareStatement(
                                     "UPDATE execution_jobs SET locked_until = NOW() - INTERVAL '5 seconds' WHERE id = ?")) {
                            ps.setObject(1, requeuedJobId);
                            ps.executeUpdate();
                        }
                        assertEquals(1, newRepo().sweepStaleLeases(50, 1).requeuedCount());
                        long waitEnd = System.currentTimeMillis() + 3_000L;
                        while (!sig.isCancelled() && System.currentTimeMillis() < waitEnd) {
                            Thread.sleep(20L);
                        }
                        assertTrue(sig.isCancelled(), "Heartbeat must trigger cancellation signal when lease is lost");
                        return new GradedSubmissionResult(
                                requeuedJobId, 1L, SubmissionGradingOutcome.FAILED,
                                "Aborted", 0, false, 0, 1, 0L, 1L, "", List.of(),
                                CleanupStatus.CLEANUP_SUCCEEDED, "");
                    });

            ExecutionJobProcessor processor = new ExecutionJobProcessor(
                    repo, controlledGrading, quickRuntimeConfig("worker-requeue-race"), sched);
            ProcessOutcome outcome = processor.processOneJob();
            assertEquals(ProcessOutcome.CANCEL_STALE_OR_SUPERSEDED, outcome,
                    "Processor must never report CANCELLED_ACTIVE when sweeper already requeued lease");
        } finally {
            sched.shutdownNow();
        }
        try (Connection admin = adminConn()) {
            assertJobAndSubmission(admin, requeuedJobId, "PENDING", requeuedSubId, "QUEUED", false);
            assertResultCount(admin, requeuedSubId, 0);
        }

        // 2. DB outage during finalizeActiveCancellation -> CancelOutcome.OUTCOME_UNKNOWN & CANCEL_OUTCOME_UNKNOWN
        UUID outageJobId;
        UUID outageSubId;
        try (Connection admin = adminConn()) {
            UUID u2 = PostgresTestSupport.seedUser(admin, "cancel-outage-" + UUID.randomUUID() + "@example.edu");
            var s2 = PostgresTestSupport.seedSubmissionAndPendingJob(
                    admin, problemId, u2, "Main.java", HELLO_MAIN, false, 2, Instant.now().minusSeconds(30));
            outageJobId = s2.jobId();
            outageSubId = s2.submissionId();
        }
        ClaimResult claimedOutage = repo.claimNextPendingJob("worker-outage");
        assertEquals(ClaimResult.Outcome.CLAIMED, claimedOutage.outcome());
        assertEquals(outageJobId, claimedOutage.job().jobId());

        DataSource unreachableDs = mock(DataSource.class);
        org.mockito.Mockito.when(unreachableDs.getConnection()).thenThrow(new SQLException("DB offline during cancel"));
        JdbcExecutionJobRepository offlineCancelRepo = new JdbcExecutionJobRepository(
                unreachableDs, workerDbConfig.queryTimeoutSeconds(), new long[]{5L}, Connection::commit);
        assertEquals(CancelOutcome.OUTCOME_UNKNOWN,
                offlineCancelRepo.finalizeActiveCancellation(
                        outageJobId, outageSubId, claimedOutage.job().fencingToken(), "worker-outage"));
    }

    @Test
    void sweeperStopsSameTickOnConfirmedRollbackPreservesJobsAndRecoversNextTick() throws Exception {
        // Seed 5 expired LEASED jobs across distinct users
        List<UUID> seededJobs = new ArrayList<>();
        try (Connection admin = adminConn()) {
            for (int i = 0; i < 5; i++) {
                UUID u = PostgresTestSupport.seedUser(admin, "swp-rb-" + i + "-" + UUID.randomUUID() + "@example.edu");
                var s = PostgresTestSupport.seedSubmissionAndPendingJob(
                        admin, problemId, u, "Main.java", HELLO_MAIN, false, 2, Instant.now().minusSeconds(5 - i));
                seededJobs.add(s.jobId());
                try (PreparedStatement ps = admin.prepareStatement("""
                        UPDATE execution_jobs
                        SET status = 'LEASED', worker_id = 'dead-rb', attempt_count = 1, fencing_token = 1,
                            job_started_at = NOW() - INTERVAL '90 seconds',
                            locked_until = NOW() - INTERVAL '10 seconds'
                        WHERE id = ?""")) {
                    ps.setObject(1, s.jobId());
                    ps.executeUpdate();
                }
            }
        }

        // Rollback during commit with batchSize=2, maxBatches=10 -> MUST stop after 1 batch without looping 10x
        AtomicInteger commitCalls = new AtomicInteger(0);
        JdbcExecutionJobRepository rollbackSweepRepo = new JdbcExecutionJobRepository(
                workerDataSource, workerDbConfig.queryTimeoutSeconds(), new long[]{5L},
                conn -> {
                    commitCalls.incrementAndGet();
                    conn.rollback();
                    throw new SQLException("simulated broken pipe on sweep commit", "08006");
                });

        SweepSummary rbSummary = rollbackSweepRepo.sweepStaleLeases(2, 10);
        assertEquals(1, commitCalls.get(), "Sweeper must stop current tick after rollback instead of repeating batches");
        assertEquals(1, rbSummary.batchesProcessed());
        assertEquals(0, rbSummary.requeuedCount());
        assertEquals(0, rbSummary.cancelledCount());
        assertEquals(0, rbSummary.deadLetteredCount());
        assertTrue(rbSummary.rolledBackCommitEncountered(), "Confirmed rollback must be flagged");
        assertFalse(rbSummary.unknownCommitEncountered(), "Confirmed rollback must stay distinct from OUTCOME_UNKNOWN");

        // All 5 expired jobs must still be intact in PG (LEASED, attempt_count=1)
        try (Connection admin = adminConn(); Statement st = admin.createStatement();
             ResultSet rs = st.executeQuery("SELECT COUNT(*) FROM execution_jobs WHERE status = 'LEASED' AND attempt_count = 1")) {
            assertTrue(rs.next());
            assertEquals(5, rs.getInt(1));
        }

        // Separate DB outage read-back -> unknownCommitEncountered = true AND rolledBackCommitEncountered = false
        JdbcExecutionJobRepository outageSweepRepo = new JdbcExecutionJobRepository(
                failOnReadOnlyDataSource(workerDataSource), workerDbConfig.queryTimeoutSeconds(), new long[]{5L},
                conn -> {
                    conn.rollback();
                    throw new SQLException("DB offline during sweep commit", "08006");
                });
        SweepSummary unkSummary = outageSweepRepo.sweepStaleLeases(2, 10);
        assertEquals(1, unkSummary.batchesProcessed());
        assertTrue(unkSummary.unknownCommitEncountered());
        assertFalse(unkSummary.rolledBackCommitEncountered());

        // Simulated next scheduled 15s tick -> recovers all 5 jobs with 0 lost
        SweepSummary recovered = newRepo().sweepStaleLeases(50, 10);
        assertEquals(5, recovered.requeuedCount());
        assertFalse(recovered.rolledBackCommitEncountered());
        assertFalse(recovered.unknownCommitEncountered());
        try (Connection admin = adminConn(); Statement st = admin.createStatement();
             ResultSet rs = st.executeQuery("SELECT COUNT(*) FROM execution_jobs WHERE status = 'PENDING' AND worker_id IS NULL")) {
            assertTrue(rs.next());
            assertEquals(5, rs.getInt(1));
        }
        assertEquals(5, seededJobs.size());
    }

    @Test
    void shortJobCancelFinalizesImmediatelyFencesStaleWorkersAndRemainsIdempotent() throws Exception {
        JdbcExecutionJobRepository repo = newRepo();

        // 1. Pre-execution cancel (after claim, before markSubmissionRunning completes) -> CANCELLED_ACTIVE without grading
        UUID preJobId;
        UUID preSubId;
        try (Connection admin = adminConn()) {
            UUID uPre = PostgresTestSupport.seedUser(admin, "cancel-preexec-" + UUID.randomUUID() + "@example.edu");
            var seededPre = PostgresTestSupport.seedSubmissionAndPendingJob(
                    admin, problemId, uPre, "Main.java", HELLO_MAIN, false, 2, Instant.now());
            preJobId = seededPre.jobId();
            preSubId = seededPre.submissionId();
        }
        ClaimResult preClaim = repo.claimNextPendingJob("worker-preexec");
        assertEquals(ClaimResult.Outcome.CLAIMED, preClaim.outcome());
        try (Connection admin = adminConn();
             PreparedStatement ps = admin.prepareStatement("UPDATE execution_jobs SET cancel_requested = TRUE WHERE id = ?")) {
            ps.setObject(1, preJobId);
            ps.executeUpdate();
        }
        assertFalse(repo.markSubmissionRunning(preJobId, preSubId, preClaim.job().fencingToken(), "worker-preexec"));
        assertEquals(CancelOutcome.CANCELLED,
                repo.finalizeActiveCancellation(preJobId, preSubId, preClaim.job().fencingToken(), "worker-preexec"));
        try (Connection admin = adminConn()) {
            assertJobAndSubmission(admin, preJobId, "CANCELLED", preSubId, "CANCELLED", true);
            assertResultCount(admin, preSubId, 0);
            assertAuditCount(admin, "CODING_SUBMISSION_CANCELLED", preSubId.toString(), 1);
        }

        // 2. Short-running job cancelled right before completion (before 15s heartbeat) -> publish rejects, processor finalizes IMMEDIATELY
        UUID shortJobId;
        UUID shortSubId;
        try (Connection admin = adminConn()) {
            UUID uShort = PostgresTestSupport.seedUser(admin, "cancel-short-" + UUID.randomUUID() + "@example.edu");
            var seededShort = PostgresTestSupport.seedSubmissionAndPendingJob(
                    admin, problemId, uShort, "Main.java", HELLO_MAIN, false, 2, Instant.now());
            shortJobId = seededShort.jobId();
            shortSubId = seededShort.submissionId();
        }
        SandboxGradingService shortGrading = mock(SandboxGradingService.class);
        CountDownLatch cancelInjected = new CountDownLatch(1);
        org.mockito.Mockito.when(shortGrading.grade(
                org.mockito.ArgumentMatchers.any(GradedJobRequest.class),
                org.mockito.ArgumentMatchers.any(com.assessment.worker.execution.JobCancellationSignal.class)))
                .thenAnswer(inv -> {
                    GradedJobRequest req = inv.getArgument(0);
                    com.assessment.worker.execution.JobCancellationSignal sig = inv.getArgument(1);
                    assertFalse(sig.isCancelled(), "Heartbeat must not have fired yet for short job");
                    try (Connection admin = adminConn();
                         PreparedStatement ps = admin.prepareStatement(
                                 "UPDATE execution_jobs SET cancel_requested = TRUE WHERE id = ?")) {
                        ps.setObject(1, req.jobId());
                        ps.executeUpdate();
                    }
                    cancelInjected.countDown();
                    return new GradedSubmissionResult(
                            req.jobId(), req.fencingToken(), SubmissionGradingOutcome.PASSED,
                            "Passed", 100, true, 1, 1, 5L, 5L, "",
                            List.of(new GradedTestCaseResult(
                                    testCaseId.toString(), 1, true, 10,
                                    GradedTestCaseOutcome.PASSED, true, 5L, 0,
                                    MemoryClassificationReason.NONE, OutputDiagnosticsStatus.clean(false),
                                    "", "ok\n", "ok\n", "")),
                            CleanupStatus.CLEANUP_SUCCEEDED, "");
                });

        ScheduledExecutorService sched = Executors.newScheduledThreadPool(1);
        try {
            ExecutionJobProcessor processor = new ExecutionJobProcessor(
                    repo, shortGrading, quickRuntimeConfig("worker-short-cancel"), sched);
            long t0 = System.currentTimeMillis();
            ProcessOutcome outcome = processor.processOneJob();
            long elapsedMs = System.currentTimeMillis() - t0;
            assertTrue(cancelInjected.await(1, TimeUnit.SECONDS));
            assertEquals(ProcessOutcome.CANCELLED_ACTIVE, outcome);
            assertTrue(elapsedMs < 5_000L, "Cancellation must finalize without waiting for 60s lease expiry, took " + elapsedMs + "ms");
        } finally {
            sched.shutdownNow();
        }
        try (Connection admin = adminConn()) {
            assertJobAndSubmission(admin, shortJobId, "CANCELLED", shortSubId, "CANCELLED", true);
            assertResultCount(admin, shortSubId, 0);
            assertAuditCount(admin, "CODING_SUBMISSION_CANCELLED", shortSubId.toString(), 1);
        }

        // 3. Duplicate finalization on already-cancelled job is idempotent with single audit row
        assertEquals(CancelOutcome.CANCELLED,
                repo.finalizeActiveCancellation(shortJobId, shortSubId, 1L, "worker-short-cancel"));
        try (Connection admin = adminConn()) {
            assertJobAndSubmission(admin, shortJobId, "CANCELLED", shortSubId, "CANCELLED", true);
            assertAuditCount(admin, "CODING_SUBMISSION_CANCELLED", shortSubId.toString(), 1);
        }

        // 4. Direct publishResultFenced rejection due to cancel_requested + wrong worker / stale worker fencing
        UUID fencedJobId;
        UUID fencedSubId;
        try (Connection admin = adminConn()) {
            UUID uFence = PostgresTestSupport.seedUser(admin, "cancel-fence-" + UUID.randomUUID() + "@example.edu");
            var seededFence = PostgresTestSupport.seedSubmissionAndPendingJob(
                    admin, problemId, uFence, "Main.java", HELLO_MAIN, false, 3, Instant.now());
            fencedJobId = seededFence.jobId();
            fencedSubId = seededFence.submissionId();
        }
        ClaimResult claimW1 = repo.claimNextPendingJob("worker-w1");
        assertEquals(ClaimResult.Outcome.CLAIMED, claimW1.outcome());
        ClaimedJob jobW1 = claimW1.job();
        assertTrue(repo.markSubmissionRunning(fencedJobId, fencedSubId, jobW1.fencingToken(), "worker-w1"));

        // Request cancel while worker-w1 holds lease -> publishResultFenced rejects cleanly
        try (Connection admin = adminConn();
             PreparedStatement ps = admin.prepareStatement("UPDATE execution_jobs SET cancel_requested = TRUE WHERE id = ?")) {
            ps.setObject(1, fencedJobId);
            ps.executeUpdate();
        }
        assertEquals(PublishOutcome.STALE_OR_CANCELLED,
                repo.publishResultFenced(jobW1, "worker-w1", samplePassedResult(jobW1), Map.of(testCaseId.toString(), testCaseId)));
        try (Connection admin = adminConn()) {
            assertJobAndSubmission(admin, fencedJobId, "LEASED", fencedSubId, "RUNNING", false);
            assertResultCount(admin, fencedSubId, 0);
        }

        // Wrong worker ID with same fencing token cannot finalize worker-w1's job
        assertEquals(CancelOutcome.STALE_OR_SUPERSEDED,
                repo.finalizeActiveCancellation(fencedJobId, fencedSubId, jobW1.fencingToken(), "worker-intruder"));
        try (Connection admin = adminConn()) {
            assertJobAndSubmission(admin, fencedJobId, "LEASED", fencedSubId, "RUNNING", false);
        }

        // Simulate lease expiration while cancel_requested=TRUE -> stale worker cannot finalize expired lease directly
        try (Connection admin = adminConn();
             PreparedStatement ps = admin.prepareStatement(
                     "UPDATE execution_jobs SET locked_until = NOW() - INTERVAL '5 seconds', cancel_requested = FALSE WHERE id = ?")) {
            ps.setObject(1, fencedJobId);
            ps.executeUpdate();
        }
        assertEquals(1, repo.sweepStaleLeases(50, 1).requeuedCount());

        // Worker-w2 claims at higher fencing token, cancel_requested=TRUE set for worker-w2
        ClaimResult claimW2 = repo.claimNextPendingJob("worker-w2");
        assertEquals(ClaimResult.Outcome.CLAIMED, claimW2.outcome());
        ClaimedJob jobW2 = claimW2.job();
        assertTrue(jobW2.fencingToken() > jobW1.fencingToken());
        try (Connection admin = adminConn();
             PreparedStatement ps = admin.prepareStatement("UPDATE execution_jobs SET cancel_requested = TRUE WHERE id = ?")) {
            ps.setObject(1, fencedJobId);
            ps.executeUpdate();
        }

        // Stale worker-w1 (with old token OR spoofed new token) MUST NOT finalize worker-w2's job
        assertEquals(CancelOutcome.STALE_OR_SUPERSEDED,
                repo.finalizeActiveCancellation(fencedJobId, fencedSubId, jobW1.fencingToken(), "worker-w1"));
        assertEquals(CancelOutcome.STALE_OR_SUPERSEDED,
                repo.finalizeActiveCancellation(fencedJobId, fencedSubId, jobW2.fencingToken(), "worker-w1"));
        try (Connection admin = adminConn()) {
            assertJobAndSubmission(admin, fencedJobId, "LEASED", fencedSubId, "COMPILING", false);
        }

        // Active owner worker-w2 finalizes cleanly; stale worker-w1 afterwards still gets STALE_OR_SUPERSEDED (not CANCELLED)
        assertEquals(CancelOutcome.CANCELLED,
                repo.finalizeActiveCancellation(fencedJobId, fencedSubId, jobW2.fencingToken(), "worker-w2"));
        assertEquals(CancelOutcome.STALE_OR_SUPERSEDED,
                repo.finalizeActiveCancellation(fencedJobId, fencedSubId, jobW1.fencingToken(), "worker-w1"));

        // 5. Expired LEASED job with cancel_requested=TRUE before sweeper runs rejects stale worker finalize -> sweeper cleans it
        UUID expCancelJobId;
        UUID expCancelSubId;
        try (Connection admin = adminConn()) {
            UUID uExp = PostgresTestSupport.seedUser(admin, "cancel-expired-" + UUID.randomUUID() + "@example.edu");
            var seededExp = PostgresTestSupport.seedSubmissionAndPendingJob(
                    admin, problemId, uExp, "Main.java", HELLO_MAIN, false, 2, Instant.now());
            expCancelJobId = seededExp.jobId();
            expCancelSubId = seededExp.submissionId();
        }
        ClaimResult claimExp = repo.claimNextPendingJob("worker-expired");
        assertEquals(ClaimResult.Outcome.CLAIMED, claimExp.outcome());
        try (Connection admin = adminConn();
             PreparedStatement ps = admin.prepareStatement(
                     "UPDATE execution_jobs SET cancel_requested = TRUE, locked_until = NOW() - INTERVAL '5 seconds' WHERE id = ?")) {
            ps.setObject(1, expCancelJobId);
            ps.executeUpdate();
        }
        assertEquals(CancelOutcome.STALE_OR_SUPERSEDED,
                repo.finalizeActiveCancellation(expCancelJobId, expCancelSubId, claimExp.job().fencingToken(), "worker-expired"));
        assertEquals(1, repo.sweepStaleLeases(50, 1).cancelledCount());
        try (Connection admin = adminConn()) {
            assertJobAndSubmission(admin, expCancelJobId, "CANCELLED", expCancelSubId, "CANCELLED", true);
        }

        // 6. Normal FAILED job completion persists FAILED status cleanly
        UUID failJobId;
        UUID failSubId;
        try (Connection admin = adminConn()) {
            UUID uFail = PostgresTestSupport.seedUser(admin, "normal-fail-" + UUID.randomUUID() + "@example.edu");
            var seededFail = PostgresTestSupport.seedSubmissionAndPendingJob(
                    admin, problemId, uFail, "Main.java", HELLO_MAIN, false, 2, Instant.now());
            failJobId = seededFail.jobId();
            failSubId = seededFail.submissionId();
        }
        SandboxGradingService failGrading = mock(SandboxGradingService.class);
        org.mockito.Mockito.when(failGrading.grade(
                org.mockito.ArgumentMatchers.any(GradedJobRequest.class),
                org.mockito.ArgumentMatchers.any(com.assessment.worker.execution.JobCancellationSignal.class)))
                .thenAnswer(inv -> {
                    GradedJobRequest req = inv.getArgument(0);
                    return new GradedSubmissionResult(
                            req.jobId(), req.fencingToken(), SubmissionGradingOutcome.FAILED,
                            "Wrong Answer", 0, false, 0, 1, 0L, 10L, "",
                            List.of(new GradedTestCaseResult(
                                    testCaseId.toString(), 1, true, 10,
                                    GradedTestCaseOutcome.WRONG_ANSWER, false, 6L, 0,
                                    MemoryClassificationReason.NONE, OutputDiagnosticsStatus.clean(false),
                                    "", "wrong\n", "ok\n", "")),
                            CleanupStatus.CLEANUP_SUCCEEDED, "");
                });
        ScheduledExecutorService failSched = Executors.newScheduledThreadPool(1);
        try {
            ExecutionJobProcessor failProcessor = new ExecutionJobProcessor(
                    repo, failGrading, quickRuntimeConfig("worker-normal-fail"), failSched);
            assertEquals(ProcessOutcome.COMPLETED, failProcessor.processOneJob());
        } finally {
            failSched.shutdownNow();
        }
        try (Connection admin = adminConn()) {
            assertJobAndSubmission(admin, failJobId, "COMPLETED", failSubId, "FAILED", true);
            assertResultCount(admin, failSubId, 1);
            assertAuditCount(admin, "CODING_EXECUTION_COMPLETED", failSubId.toString(), 1);
        }
    }

    private static GradedSubmissionResult samplePassedResult(ClaimedJob job) {
        GradedTestCaseResult tcRes = new GradedTestCaseResult(
                testCaseId.toString(), 1, true, 10,
                GradedTestCaseOutcome.PASSED, true, 12L, 0,
                MemoryClassificationReason.NONE, OutputDiagnosticsStatus.clean(false),
                "", "ok\n", "ok\n", ""
        );
        return new GradedSubmissionResult(
                job.jobId(), job.fencingToken(),
                SubmissionGradingOutcome.PASSED, "Passed",
                100, true, 1, 1, 10L, 10L, "",
                List.of(tcRes), CleanupStatus.CLEANUP_SUCCEEDED, ""
        );
    }

    private static void assertJobAndSubmission(
            Connection admin, UUID jobId, String expectedJobStatus,
            UUID subId, String expectedSubStatus, boolean expectCompletedAt
    ) throws SQLException {
        try (PreparedStatement ps = admin.prepareStatement(
                "SELECT ej.status, cs.status, cs.completed_at FROM execution_jobs ej JOIN coding_submissions cs ON cs.id = ej.submission_id WHERE ej.id = ? AND cs.id = ?")) {
            ps.setObject(1, jobId);
            ps.setObject(2, subId);
            try (ResultSet rs = ps.executeQuery()) {
                assertTrue(rs.next());
                assertEquals(expectedJobStatus, rs.getString(1));
                assertEquals(expectedSubStatus, rs.getString(2));
                assertEquals(expectCompletedAt, rs.getTimestamp(3) != null);
            }
        }
    }

    private static void assertAuditCount(Connection admin, String action, String entityId, int expected) throws SQLException {
        try (PreparedStatement ps = admin.prepareStatement(
                "SELECT COUNT(*) FROM audit_logs WHERE action = ? AND entity_id = ?")) {
            ps.setString(1, action);
            ps.setString(2, entityId);
            try (ResultSet rs = ps.executeQuery()) {
                assertTrue(rs.next());
                assertEquals(expected, rs.getInt(1));
            }
        }
    }

    private static void assertResultCount(Connection admin, UUID subId, int expected) throws SQLException {
        try (PreparedStatement ps = admin.prepareStatement(
                "SELECT COUNT(*) FROM coding_test_case_results WHERE submission_id = ?")) {
            ps.setObject(1, subId);
            try (ResultSet rs = ps.executeQuery()) {
                assertTrue(rs.next());
                assertEquals(expected, rs.getInt(1));
            }
        }
    }

    private static DataSource failOnReadOnlyDataSource(DataSource delegate) {
        return (DataSource) java.lang.reflect.Proxy.newProxyInstance(
                DataSource.class.getClassLoader(),
                new Class<?>[]{DataSource.class},
                (proxy, method, args) -> {
                    if ("getConnection".equals(method.getName())) {
                        Connection real = delegate.getConnection();
                        return java.lang.reflect.Proxy.newProxyInstance(
                                Connection.class.getClassLoader(),
                                new Class<?>[]{Connection.class},
                                (cp, cm, ca) -> {
                                    if ("setReadOnly".equals(cm.getName()) && Boolean.TRUE.equals(ca[0])) {
                                        real.close();
                                        throw new SQLException("simulated DB unreachable on reconciliation");
                                    }
                                    try {
                                        return cm.invoke(real, ca);
                                    } catch (java.lang.reflect.InvocationTargetException ite) {
                                        throw ite.getCause();
                                    }
                                });
                    }
                    return method.invoke(delegate, args);
                });
    }
}
