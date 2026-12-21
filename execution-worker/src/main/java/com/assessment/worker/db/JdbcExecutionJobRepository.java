package com.assessment.worker.db;

import com.assessment.worker.config.WorkerDatabaseConfig;
import com.assessment.worker.execution.ExecutionOutcome;
import com.assessment.worker.execution.JobDeadline;
import com.assessment.worker.execution.JobTestCase;
import com.assessment.worker.execution.OutputSanitizer;
import com.assessment.worker.execution.SandboxJobOrchestrator;
import com.assessment.worker.execution.SandboxWorkspaceService;
import com.assessment.worker.grading.GradedSubmissionResult;
import com.assessment.worker.grading.GradedTestCaseResult;
import com.assessment.worker.grading.GradedTestCaseSpec;
import com.assessment.worker.grading.SubmissionGradingOutcome;
import com.assessment.worker.grading.WeightedScoreCalculator;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.sql.DataSource;
import java.nio.charset.StandardCharsets;
import java.sql.Array;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.sql.Types;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * PostgreSQL 16 JDBC implementation of {@link ExecutionJobRepository} enforcing:
 * <ul>
 *   <li>Atomic {@code FOR UPDATE SKIP LOCKED} claiming, pending cancellation, and single-tx invalid-job quarantine.</li>
 *   <li>Expired-lease guarded heartbeat ({@code locked_until > NOW()}).</li>
 *   <li>Bounded stale-lease sweeper ({@code LIMIT <= 50}) preserving terminal submission states.</li>
 *   <li>Explicit post-{@code AMBIGUOUS_COMMIT} read-back reconciliation across all six write paths (A–F).</li>
 * </ul>
 */
public class JdbcExecutionJobRepository implements ExecutionJobRepository {

    private static final Logger log = LoggerFactory.getLogger(JdbcExecutionJobRepository.class);

    static final int MIN_TIME_LIMIT_MS = 500;
    static final int MAX_TIME_LIMIT_MS = 2_000;
    private static final long[] DEFAULT_BACKOFF_MS = {200L, 500L, 1_000L};

    @FunctionalInterface
    interface CommitHook {
        void commit(Connection connection) throws SQLException;
    }

    private static final String CLAIM_SQL = """
            WITH next_job AS (
                SELECT id
                FROM execution_jobs
                WHERE status = 'PENDING'
                ORDER BY created_at ASC
                LIMIT 1
                FOR UPDATE SKIP LOCKED
            )
            UPDATE execution_jobs AS ej
            SET status = CASE WHEN ej.cancel_requested THEN 'CANCELLED' ELSE 'LEASED' END,
                worker_id = CASE WHEN ej.cancel_requested THEN NULL ELSE ? END,
                fencing_token = ej.fencing_token + 1,
                attempt_count = CASE WHEN ej.cancel_requested THEN ej.attempt_count ELSE ej.attempt_count + 1 END,
                job_started_at = CASE WHEN ej.cancel_requested THEN NULL ELSE NOW() END,
                locked_until = CASE WHEN ej.cancel_requested THEN NULL ELSE NOW() + INTERVAL '60 seconds' END,
                last_error_code = CASE WHEN ej.cancel_requested THEN 'CANCELLED_BEFORE_LEASE' ELSE ej.last_error_code END,
                updated_at = NOW()
            FROM next_job
            WHERE ej.id = next_job.id
              AND ej.status = 'PENDING'
            RETURNING ej.id, ej.submission_id, ej.status, ej.fencing_token, ej.attempt_count, ej.job_started_at
            """;

    private static final String RECONCILE_READ_SQL = """
            SELECT ej.status AS job_status,
                   ej.fencing_token,
                   ej.worker_id,
                   ej.cancel_requested,
                   ej.last_error_code,
                   ej.locked_until,
                   NOW() AS db_now,
                   cs.status AS sub_status,
                   cs.completed_at,
                   (SELECT COUNT(*) FROM coding_test_case_results r WHERE r.submission_id = ej.submission_id) AS result_count
            FROM execution_jobs ej
            LEFT JOIN coding_submissions cs ON cs.id = ej.submission_id
            WHERE ej.id = ?
            """;

    private static final String RECONCILE_BATCH_SQL = """
            SELECT ej.id AS job_id,
                   ej.status AS job_status,
                   ej.fencing_token,
                   ej.worker_id,
                   ej.cancel_requested,
                   ej.last_error_code,
                   ej.locked_until,
                   NOW() AS db_now,
                   cs.status AS sub_status,
                   cs.completed_at,
                   (SELECT COUNT(*) FROM coding_test_case_results r WHERE r.submission_id = ej.submission_id) AS result_count
            FROM execution_jobs ej
            LEFT JOIN coding_submissions cs ON cs.id = ej.submission_id
            WHERE ej.id = ANY (?)
            """;

    private static final String AUDIT_INSERT_SQL = """
            INSERT INTO audit_logs (id, actor_user_id, action, entity_type, entity_id, details, ip_address, created_at)
            VALUES (?, NULL, ?, ?, ?, ?, NULL, NOW())
            ON CONFLICT DO NOTHING
            """;

    private final DataSource dataSource;
    private final int queryTimeoutSeconds;
    private final long[] backoffMillis;
    private final CommitHook commitHook;

    public JdbcExecutionJobRepository(DataSource dataSource, WorkerDatabaseConfig dbConfig) {
        this(dataSource, dbConfig.queryTimeoutSeconds(), DEFAULT_BACKOFF_MS, Connection::commit);
    }

    JdbcExecutionJobRepository(
            DataSource dataSource,
            int queryTimeoutSeconds,
            long[] backoffMillis,
            CommitHook commitHook
    ) {
        this.dataSource = Objects.requireNonNull(dataSource, "dataSource must not be null");
        this.queryTimeoutSeconds = queryTimeoutSeconds;
        this.backoffMillis = backoffMillis != null ? backoffMillis.clone() : DEFAULT_BACKOFF_MS;
        this.commitHook = Objects.requireNonNull(commitHook, "commitHook must not be null");
    }

    @Override
    public ClaimResult claimNextPendingJob(String workerInstanceId) {
        Objects.requireNonNull(workerInstanceId, "workerInstanceId must not be null");
        UUID jobId = null;
        UUID submissionId = null;
        String returnedStatus = null;
        long returnedToken = 0L;
        int returnedAttempt = 0;
        Instant returnedStartedAt = null;
        String pendingQuarantineError = null;
        boolean submissionExists = false;
        ClaimedJob candidateJob = null;

        try (Connection conn = dataSource.getConnection()) {
            ensureManualTx(conn);
            try (PreparedStatement psClaim = conn.prepareStatement(CLAIM_SQL)) {
                psClaim.setQueryTimeout(queryTimeoutSeconds);
                psClaim.setString(1, workerInstanceId);
                try (ResultSet rs = psClaim.executeQuery()) {
                    if (!rs.next()) {
                        safeRollback(conn);
                        return ClaimResult.empty();
                    }
                    jobId = rs.getObject("id", UUID.class);
                    submissionId = rs.getObject("submission_id", UUID.class);
                    returnedStatus = rs.getString("status");
                    returnedToken = rs.getLong("fencing_token");
                    returnedAttempt = rs.getInt("attempt_count");
                    Timestamp ts = rs.getTimestamp("job_started_at");
                    returnedStartedAt = ts != null ? ts.toInstant() : null;
                }
            }

            if ("CANCELLED".equals(returnedStatus)) {
                // Path F: atomic pending-job cancellation in same transaction
                boolean transitioned = cancelSubmissionIfNonTerminal(conn, submissionId);
                if (transitioned) {
                    purgePartialTestResults(conn, submissionId);
                    insertAudit(conn,
                            deterministicAuditId(jobId, returnedToken, "CODING_SUBMISSION_CANCELLED"),
                            "CODING_SUBMISSION_CANCELLED",
                            "CODING_SUBMISSION",
                            submissionId.toString(),
                            sanitizeJsonDetails(jobId, returnedToken, "CANCELLED_BEFORE_LEASE", "PENDING_CANCEL_REQUESTED"));
                }
                try {
                    commitHook.commit(conn);
                    return ClaimResult.cancelledPending(jobId, returnedToken, "CANCELLED_BEFORE_LEASE");
                } catch (SQLException commitEx) {
                    return reconcilePendingCancellation(jobId, submissionId, returnedToken, commitEx);
                }
            }

            // Valid or invalid candidate -> load & validate strictly inside claim tx before committing LEASED
            LoadedSubmission sub = loadSubmission(conn, submissionId);
            if (sub == null) {
                pendingQuarantineError = "MISSING_SUBMISSION";
            } else {
                submissionExists = true;
                LoadedProblem prob = loadProblem(conn, sub.problemId());
                if (prob == null) {
                    pendingQuarantineError = "MISSING_PROBLEM";
                } else {
                    List<ProblemTestCaseSpec> cases = loadTestCases(conn, sub.problemId());
                    pendingQuarantineError = validateLoadedPayload(sub, prob, cases);
                    if (pendingQuarantineError == null) {
                        boolean markedCompiling = markSubmissionCompiling(conn, submissionId);
                        if (!markedCompiling) {
                            pendingQuarantineError = "DB_INTEGRITY_INCONSISTENCY";
                        } else {
                            candidateJob = new ClaimedJob(
                                    jobId,
                                    submissionId,
                                    sub.problemId(),
                                    returnedToken,
                                    returnedAttempt,
                                    returnedStartedAt != null ? returnedStartedAt : Instant.now(),
                                    sub.fileName(),
                                    sub.sourceCode(),
                                    prob.passingScorePercent(),
                                    prob.timeLimitMs(),
                                    cases
                            );
                        }
                    }
                }
            }

            if (pendingQuarantineError != null) {
                // Path B: quarantine poisoned/inconsistent job permanently without starting any container
                quarantineJobInTx(conn, jobId, submissionId, submissionExists, returnedToken, pendingQuarantineError);
                try {
                    commitHook.commit(conn);
                    return ClaimResult.quarantined(jobId, returnedToken, pendingQuarantineError);
                } catch (SQLException commitEx) {
                    return reconcileQuarantine(jobId, submissionExists, returnedToken, pendingQuarantineError, commitEx);
                }
            }

            // Path D: commit valid LEASED claim
            try {
                commitHook.commit(conn);
                return ClaimResult.claimed(candidateJob);
            } catch (SQLException commitEx) {
                return reconcileValidClaim(candidateJob, workerInstanceId, commitEx);
            }
        } catch (SQLException ex) {
            log.warn("Claim transaction failed before commit (jobId={}): {}", jobId, ex.getMessage());
            return ClaimResult.empty();
        }
    }

    @Override
    public boolean markSubmissionRunning(UUID jobId, UUID submissionId, long fencingToken, String workerInstanceId) {
        String sql = """
                UPDATE coding_submissions
                SET status = 'RUNNING'
                WHERE id = ?
                  AND status = 'COMPILING'
                  AND EXISTS (
                      SELECT 1
                      FROM execution_jobs ej
                      WHERE ej.id = ?
                        AND ej.submission_id = ?
                        AND ej.status = 'LEASED'
                        AND ej.fencing_token = ?
                        AND ej.worker_id = ?
                        AND ej.cancel_requested = FALSE
                        AND ej.locked_until IS NOT NULL
                        AND ej.locked_until > NOW()
                  )
                """;
        try (Connection conn = dataSource.getConnection()) {
            ensureManualTx(conn);
            int updated;
            try (PreparedStatement ps = conn.prepareStatement(sql)) {
                ps.setQueryTimeout(queryTimeoutSeconds);
                ps.setObject(1, submissionId);
                ps.setObject(2, jobId);
                ps.setObject(3, submissionId);
                ps.setLong(4, fencingToken);
                ps.setString(5, workerInstanceId);
                updated = ps.executeUpdate();
            }
            if (updated == 0) {
                safeRollback(conn);
                // Check if lease lost vs already running
                ReconciliationState state = readAuthoritativeStateOnce(jobId);
                return state != null
                        && "LEASED".equals(state.jobStatus())
                        && state.fencingToken() == fencingToken
                        && workerInstanceId.equals(state.workerId())
                        && !state.cancelRequested()
                        && state.lockedUntil() != null
                        && state.dbNow() != null
                        && state.lockedUntil().isAfter(state.dbNow());
            }
            commitHook.commit(conn);
            return true;
        } catch (SQLException ex) {
            ReconciliationState state = readStateWithBackoff(jobId);
            if (state != null
                    && "LEASED".equals(state.jobStatus())
                    && state.fencingToken() == fencingToken
                    && workerInstanceId.equals(state.workerId())
                    && !state.cancelRequested()
                    && state.lockedUntil() != null
                    && state.dbNow() != null
                    && state.lockedUntil().isAfter(state.dbNow())) {
                return true;
            }
            log.warn("Unable to confirm RUNNING state for job {}: {}", jobId, ex.getMessage());
            return false;
        }
    }

    @Override
    public HeartbeatResult renewLease(UUID jobId, long fencingToken, Instant maxAllowedExpiry) {
        String sql = """
                UPDATE execution_jobs
                SET locked_until = LEAST(NOW() + INTERVAL '45 seconds', job_started_at + INTERVAL '60 seconds'),
                    updated_at = NOW()
                WHERE id = ?
                  AND status = 'LEASED'
                  AND fencing_token = ?
                  AND cancel_requested = FALSE
                  AND job_started_at IS NOT NULL
                  AND locked_until IS NOT NULL
                  AND locked_until > NOW()
                """;
        try (Connection conn = dataSource.getConnection()) {
            ensureManualTx(conn);
            int rows;
            try (PreparedStatement ps = conn.prepareStatement(sql)) {
                ps.setQueryTimeout(queryTimeoutSeconds);
                ps.setObject(1, jobId);
                ps.setLong(2, fencingToken);
                rows = ps.executeUpdate();
            }
            if (rows != 1) {
                safeRollback(conn);
                return HeartbeatResult.LEASE_LOST_OR_CANCELLED;
            }
            commitHook.commit(conn);
            return HeartbeatResult.RENEWED;
        } catch (SQLException ex) {
            log.warn("Heartbeat transient DB error for job {} token {}: {}", jobId, fencingToken, ex.getMessage());
            return HeartbeatResult.TRANSIENT_DB_ERROR;
        }
    }

    @Override
    public CancelOutcome finalizeActiveCancellation(
            UUID jobId,
            UUID submissionId,
            long fencingToken,
            String workerInstanceId
    ) {
        String updateJobSql = """
                UPDATE execution_jobs
                SET status = 'CANCELLED',
                    locked_until = NULL,
                    last_error_code = 'CANCELLED_BY_REQUEST',
                    updated_at = NOW()
                WHERE id = ?
                  AND status = 'LEASED'
                  AND fencing_token = ?
                  AND worker_id = ?
                  AND cancel_requested = TRUE
                  AND locked_until IS NOT NULL
                  AND locked_until > NOW()
                """;
        for (int attempt = 0; attempt <= backoffMillis.length; attempt++) {
            try (Connection conn = dataSource.getConnection()) {
                ensureManualTx(conn);
                int updated;
                try (PreparedStatement ps = conn.prepareStatement(updateJobSql)) {
                    ps.setQueryTimeout(queryTimeoutSeconds);
                    ps.setObject(1, jobId);
                    ps.setLong(2, fencingToken);
                    ps.setString(3, workerInstanceId);
                    updated = ps.executeUpdate();
                }
                if (updated != 1) {
                    safeRollback(conn);
                    ReconciliationState state = readStateWithBackoff(jobId);
                    return classifyCancellationReadBack(state, fencingToken, workerInstanceId);
                }
                if (cancelSubmissionIfNonTerminal(conn, submissionId)) {
                    purgePartialTestResults(conn, submissionId);
                    insertAudit(conn,
                            deterministicAuditId(jobId, fencingToken, "CODING_SUBMISSION_CANCELLED"),
                            "CODING_SUBMISSION_CANCELLED",
                            "CODING_SUBMISSION",
                            submissionId.toString(),
                            sanitizeJsonDetails(jobId, fencingToken, "CANCELLED_BY_REQUEST", "ACTIVE_LEASE_CANCELLED"));
                }
                try {
                    commitHook.commit(conn);
                    return CancelOutcome.CANCELLED;
                } catch (SQLException commitEx) {
                    return reconcileActiveCancellation(jobId, fencingToken, workerInstanceId, commitEx);
                }
            } catch (SQLException preCommitEx) {
                if (attempt == backoffMillis.length) {
                    log.warn("Active cancellation DB transition failed after retries for job {}: {}",
                            jobId, preCommitEx.getMessage());
                    return CancelOutcome.OUTCOME_UNKNOWN;
                }
                sleepQuietly(backoffMillis[attempt]);
            }
        }
        return CancelOutcome.OUTCOME_UNKNOWN;
    }

    @Override
    public PublishOutcome publishResultFenced(
            ClaimedJob job,
            String workerInstanceId,
            GradedSubmissionResult result,
            Map<String, UUID> testCaseUuidById
    ) {
        Objects.requireNonNull(job, "job must not be null");
        Objects.requireNonNull(workerInstanceId, "workerInstanceId must not be null");
        Objects.requireNonNull(result, "result must not be null");

        String subStatus = mapSubmissionStatus(result);
        String jobErrCode = mapJobErrorCode(result);
        String auditAction = result.outcome() == SubmissionGradingOutcome.SYSTEM_ERROR
                ? "CODING_EXECUTION_SYSTEM_ERROR"
                : "CODING_EXECUTION_COMPLETED";
        UUID auditId = deterministicAuditId(job.jobId(), job.fencingToken(), auditAction);

        String fenceJobSql = """
                UPDATE execution_jobs
                SET status = 'COMPLETED',
                    locked_until = NULL,
                    last_error_code = ?,
                    updated_at = NOW()
                WHERE id = ?
                  AND status = 'LEASED'
                  AND fencing_token = ?
                  AND worker_id = ?
                  AND cancel_requested = FALSE
                  AND locked_until IS NOT NULL
                  AND locked_until > NOW()
                """;

        for (int attempt = 0; attempt <= backoffMillis.length; attempt++) {
            try (Connection conn = dataSource.getConnection()) {
                ensureManualTx(conn);
                int fenced;
                try (PreparedStatement psJob = conn.prepareStatement(fenceJobSql)) {
                    psJob.setQueryTimeout(queryTimeoutSeconds);
                    if (jobErrCode == null) {
                        psJob.setNull(1, Types.VARCHAR);
                    } else {
                        psJob.setString(1, jobErrCode);
                    }
                    psJob.setObject(2, job.jobId());
                    psJob.setLong(3, job.fencingToken());
                    psJob.setString(4, workerInstanceId);
                    fenced = psJob.executeUpdate();
                }
                if (fenced != 1) {
                    safeRollback(conn);
                    log.warn("Fenced publish rejected (0 rows) for job {} token {}", job.jobId(), job.fencingToken());
                    return PublishOutcome.STALE_OR_CANCELLED;
                }

                purgePartialTestResults(conn, job.submissionId());
                if (result.outcome() != SubmissionGradingOutcome.SYSTEM_ERROR && !result.testCaseResults().isEmpty()) {
                    insertTestCaseResults(conn, job.submissionId(), result.testCaseResults(), testCaseUuidById);
                }
                updateSubmissionTerminal(conn, job.submissionId(), subStatus, result);
                insertAudit(conn,
                        auditId,
                        auditAction,
                        "CODING_SUBMISSION",
                        job.submissionId().toString(),
                        sanitizeAuditResultDetails(job, result, subStatus));

                try {
                    commitHook.commit(conn);
                    return PublishOutcome.COMMITTED;
                } catch (SQLException commitEx) {
                    int expectedCount = result.outcome() == SubmissionGradingOutcome.SYSTEM_ERROR
                            ? 0
                            : result.testCaseResults().size();
                    InternalPublishReconcile reconciled = reconcilePublish(
                            job, workerInstanceId, subStatus, expectedCount, commitEx);
                    if (reconciled == InternalPublishReconcile.UNKNOWN) {
                        return PublishOutcome.COMMIT_OUTCOME_UNKNOWN;
                    }
                    if (reconciled == InternalPublishReconcile.ALREADY_COMMITTED) {
                        return PublishOutcome.ALREADY_COMMITTED;
                    }
                    if (reconciled == InternalPublishReconcile.STALE_OR_CANCELLED) {
                        return PublishOutcome.STALE_OR_CANCELLED;
                    }
                    // Confirmed rolled back & lease still valid -> retry safely using original fencing token
                    if (attempt < backoffMillis.length) {
                        sleepQuietly(backoffMillis[attempt]);
                        continue;
                    }
                    return PublishOutcome.COMMIT_OUTCOME_UNKNOWN;
                }
            } catch (SQLException preCommitEx) {
                log.warn("Transient pre-commit DB error publishing job {} (attempt {}): {}",
                        job.jobId(), attempt + 1, preCommitEx.getMessage());
                if (attempt == backoffMillis.length) {
                    return PublishOutcome.COMMIT_OUTCOME_UNKNOWN;
                }
                sleepQuietly(backoffMillis[attempt]);
            }
        }
        return PublishOutcome.COMMIT_OUTCOME_UNKNOWN;
    }

    @Override
    public SweepSummary sweepStaleLeases(int batchSize, int maxBatches) {
        int batches = 0;
        int requeued = 0;
        int cancelled = 0;
        int deadLettered = 0;
        boolean unknownCommit = false;
        boolean rolledBackCommit = false;

        String selectExpiredSql = """
                SELECT id, submission_id, attempt_count, max_attempts, cancel_requested, fencing_token
                FROM execution_jobs
                WHERE status = 'LEASED'
                  AND locked_until IS NOT NULL
                  AND locked_until < NOW()
                ORDER BY locked_until ASC
                LIMIT ?
                FOR UPDATE SKIP LOCKED
                """;

        for (int b = 0; b < maxBatches; b++) {
            List<SweepIntent> intents = new ArrayList<>();
            int batchRequeued = 0;
            int batchCancelled = 0;
            int batchDeadLettered = 0;

            try (Connection conn = dataSource.getConnection()) {
                ensureManualTx(conn);
                try (PreparedStatement psSel = conn.prepareStatement(selectExpiredSql)) {
                    psSel.setQueryTimeout(queryTimeoutSeconds);
                    psSel.setInt(1, batchSize);
                    try (ResultSet rs = psSel.executeQuery()) {
                        while (rs.next()) {
                            UUID jobId = rs.getObject("id", UUID.class);
                            UUID subId = rs.getObject("submission_id", UUID.class);
                            int attempts = rs.getInt("attempt_count");
                            int maxAttempts = rs.getInt("max_attempts");
                            boolean cancelReq = rs.getBoolean("cancel_requested");
                            long token = rs.getLong("fencing_token");
                            SweepIntent.Action action;
                            UUID auditId = null;
                            if (cancelReq) {
                                action = SweepIntent.Action.CANCEL;
                                auditId = deterministicAuditId(jobId, token, "CODING_SUBMISSION_CANCELLED");
                            } else if (attempts < maxAttempts) {
                                action = SweepIntent.Action.REQUEUE;
                            } else {
                                action = SweepIntent.Action.DEAD_LETTER;
                                auditId = deterministicAuditId(jobId, token, "CODING_EXECUTION_SYSTEM_ERROR");
                            }
                            intents.add(new SweepIntent(jobId, subId, token, attempts, action, auditId));
                        }
                    }
                }

                if (intents.isEmpty()) {
                    safeRollback(conn);
                    break;
                }

                for (SweepIntent intent : intents) {
                    switch (intent.action()) {
                        case CANCEL -> {
                            sweepCancelJob(conn, intent);
                            batchCancelled++;
                        }
                        case REQUEUE -> {
                            sweepRequeueJob(conn, intent);
                            batchRequeued++;
                        }
                        case DEAD_LETTER -> {
                            sweepDeadLetterJob(conn, intent);
                            batchDeadLettered++;
                        }
                    }
                }

                try {
                    commitHook.commit(conn);
                    batches++;
                    requeued += batchRequeued;
                    cancelled += batchCancelled;
                    deadLettered += batchDeadLettered;
                } catch (SQLException commitEx) {
                    // Path E: reconcile without replaying batch blindly
                    SweepReconcileCounts counts = reconcileSweepBatch(intents, commitEx);
                    batches++;
                    requeued += counts.requeued();
                    cancelled += counts.cancelled();
                    deadLettered += counts.deadLettered();
                    if (counts.unknown()) {
                        unknownCommit = true;
                        break;
                    }
                    if (counts.rolledBack()) {
                        rolledBackCommit = true;
                        break;
                    }
                }
            } catch (SQLException ex) {
                log.warn("Stale-lease sweeper batch failed before commit: {}", ex.getMessage());
                unknownCommit = true;
                break;
            }

            if (intents.size() < batchSize) {
                break;
            }
        }

        return new SweepSummary(batches, requeued, cancelled, deadLettered, unknownCommit, rolledBackCommit);
    }

    // -------------------------------------------------------------------------
    // Reconciliation Paths A - F
    // -------------------------------------------------------------------------

    private CancelOutcome reconcileActiveCancellation(
            UUID jobId,
            long expectedToken,
            String workerInstanceId,
            SQLException commitEx
    ) {
        log.warn("Ambiguous COMMIT during active cancellation of job {}: {}", jobId, commitEx.getMessage());
        ReconciliationState state = readStateWithBackoff(jobId);
        return classifyCancellationReadBack(state, expectedToken, workerInstanceId);
    }

    static CancelOutcome classifyCancellationReadBack(
            ReconciliationState state,
            long expectedToken,
            String workerInstanceId
    ) {
        if (state == null) {
            return CancelOutcome.OUTCOME_UNKNOWN;
        }
        if ("CANCELLED".equals(state.jobStatus())
                && state.fencingToken() == expectedToken
                && (state.workerId() == null || workerInstanceId.equals(state.workerId()))) {
            return CancelOutcome.CANCELLED;
        }
        if (state.fencingToken() > expectedToken
                || (state.workerId() != null && !workerInstanceId.equals(state.workerId()))
                || "PENDING".equals(state.jobStatus())) {
            return CancelOutcome.STALE_OR_SUPERSEDED;
        }
        if ("COMPLETED".equals(state.jobStatus()) || "DEAD_LETTER".equals(state.jobStatus())) {
            return CancelOutcome.ALREADY_FINALIZED;
        }
        if ("LEASED".equals(state.jobStatus())
                && state.fencingToken() == expectedToken
                && workerInstanceId.equals(state.workerId())) {
            // Either cancel update rolled back (cancelRequested == true) or lease expired without cancel (cancelRequested == false)
            return CancelOutcome.STALE_OR_SUPERSEDED;
        }
        return CancelOutcome.OUTCOME_UNKNOWN;
    }

    private ClaimResult reconcilePendingCancellation(
            UUID jobId,
            UUID submissionId,
            long returnedToken,
            SQLException commitEx
    ) {
        log.warn("Ambiguous COMMIT during pending cancellation of job {}: {}", jobId, commitEx.getMessage());
        ReconciliationState state = readStateWithBackoff(jobId);
        if (state == null) {
            return ClaimResult.unknown(jobId, returnedToken, "PENDING_CANCEL_COMMIT_UNKNOWN");
        }
        if ("CANCELLED".equals(state.jobStatus()) && state.fencingToken() == returnedToken) {
            if ("CANCELLED".equals(state.submissionStatus()) && state.submissionCompletedAt() != null) {
                return ClaimResult.cancelledPending(jobId, returnedToken, "CANCELLED_BEFORE_LEASE_CONFIRMED");
            }
            if (isTerminalSubmissionStatus(state.submissionStatus())) {
                return ClaimResult.cancelledPending(jobId, returnedToken, "PRESERVED_TERMINAL_SUBMISSION");
            }
        }
        if (state.fencingToken() > returnedToken
                || "COMPLETED".equals(state.jobStatus())
                || "DEAD_LETTER".equals(state.jobStatus())) {
            return ClaimResult.cancelledPending(jobId, returnedToken, "SUPERSEDED_OR_FINALIZED");
        }
        if ("PENDING".equals(state.jobStatus()) && state.fencingToken() < returnedToken) {
            // Confirmed rolled back cleanly; normal poll loop will re-acquire and cancel atomically
            return ClaimResult.empty();
        }
        return ClaimResult.unknown(jobId, returnedToken, "PENDING_CANCEL_INCONSISTENT");
    }

    private ClaimResult reconcileQuarantine(
            UUID jobId,
            boolean submissionExists,
            long returnedToken,
            String errorCode,
            SQLException commitEx
    ) {
        log.warn("Ambiguous COMMIT during invalid-job quarantine of job {}: {}", jobId, commitEx.getMessage());
        ReconciliationState state = readStateWithBackoff(jobId);
        if (state == null) {
            return ClaimResult.unknown(jobId, returnedToken, "QUARANTINE_COMMIT_UNKNOWN");
        }
        if ("DEAD_LETTER".equals(state.jobStatus())
                && state.fencingToken() == returnedToken
                && errorCode.equals(state.lastErrorCode())
                && (!submissionExists
                        || ("SYSTEM_ERROR".equals(state.submissionStatus()) && state.submissionCompletedAt() != null)
                        || ("DB_INTEGRITY_INCONSISTENCY".equals(errorCode) && isTerminalSubmissionStatus(state.submissionStatus())))) {
            return ClaimResult.quarantined(jobId, returnedToken, errorCode);
        }
        if (state.fencingToken() > returnedToken
                || "COMPLETED".equals(state.jobStatus())
                || "DEAD_LETTER".equals(state.jobStatus())
                || "CANCELLED".equals(state.jobStatus())) {
            return ClaimResult.quarantined(jobId, returnedToken, "SUPERSEDED_OR_TERMINAL");
        }
        if ("PENDING".equals(state.jobStatus()) && state.fencingToken() < returnedToken) {
            return ClaimResult.empty();
        }
        return ClaimResult.unknown(jobId, returnedToken, "QUARANTINE_COMMIT_UNKNOWN");
    }

    private ClaimResult reconcileValidClaim(
            ClaimedJob candidateJob,
            String workerInstanceId,
            SQLException commitEx
    ) {
        log.warn("Ambiguous COMMIT during valid job claim {}: {}", candidateJob.jobId(), commitEx.getMessage());
        ReconciliationState state = readStateWithBackoff(candidateJob.jobId());
        if (state == null) {
            return ClaimResult.unknown(candidateJob.jobId(), candidateJob.fencingToken(), "CLAIM_COMMIT_UNKNOWN");
        }
        return evaluateClaimReconciliation(candidateJob, workerInstanceId, state);
    }

    static ClaimResult evaluateClaimReconciliation(
            ClaimedJob candidateJob,
            String workerInstanceId,
            ReconciliationState state
    ) {
        if ("LEASED".equals(state.jobStatus())
                && state.fencingToken() == candidateJob.fencingToken()
                && workerInstanceId.equals(state.workerId())
                && !state.cancelRequested()
                && state.lockedUntil() != null
                && state.dbNow() != null
                && state.lockedUntil().isAfter(state.dbNow())
                && "COMPILING".equals(state.submissionStatus())) {
            return ClaimResult.claimed(candidateJob);
        }
        if ("PENDING".equals(state.jobStatus()) && state.fencingToken() < candidateJob.fencingToken()) {
            // Rolled back cleanly -> allow fresh poll claim
            return ClaimResult.empty();
        }
        // Superseded, expired, or cancelled -> never start container
        return ClaimResult.empty();
    }

    private InternalPublishReconcile reconcilePublish(
            ClaimedJob job,
            String workerInstanceId,
            String expectedSubmissionStatus,
            int expectedResultCount,
            SQLException commitEx
    ) {
        log.warn("Ambiguous COMMIT publishing job {} token {}: {}",
                job.jobId(), job.fencingToken(), commitEx.getMessage());
        ReconciliationState state = readStateWithBackoff(job.jobId());
        if (state == null) {
            return InternalPublishReconcile.UNKNOWN;
        }
        return evaluatePublishState(
                job.fencingToken(), workerInstanceId, expectedSubmissionStatus, expectedResultCount, state);
    }

    enum InternalPublishReconcile {
        ALREADY_COMMITTED,
        ROLLED_BACK_LEASE_VALID,
        STALE_OR_CANCELLED,
        UNKNOWN
    }

    static InternalPublishReconcile evaluatePublishState(
            long expectedToken,
            String workerInstanceId,
            String expectedSubmissionStatus,
            int expectedResultCount,
            ReconciliationState state
    ) {
        if ("COMPLETED".equals(state.jobStatus())
                && state.fencingToken() == expectedToken
                && workerInstanceId.equals(state.workerId())
                && expectedSubmissionStatus.equals(state.submissionStatus())
                && state.submissionCompletedAt() != null
                && state.resultCount() == expectedResultCount) {
            return InternalPublishReconcile.ALREADY_COMMITTED;
        }
        if ("LEASED".equals(state.jobStatus())
                && state.fencingToken() == expectedToken
                && workerInstanceId.equals(state.workerId())
                && !state.cancelRequested()
                && state.lockedUntil() != null
                && state.dbNow() != null
                && state.lockedUntil().isAfter(state.dbNow())) {
            return InternalPublishReconcile.ROLLED_BACK_LEASE_VALID;
        }
        return InternalPublishReconcile.STALE_OR_CANCELLED;
    }

    private record SweepReconcileCounts(
            int requeued,
            int cancelled,
            int deadLettered,
            boolean rolledBack,
            boolean unknown
    ) {
    }

    private SweepReconcileCounts reconcileSweepBatch(List<SweepIntent> intents, SQLException commitEx) {
        log.warn("Ambiguous COMMIT during stale-lease sweeper batch ({} items): {}",
                intents.size(), commitEx.getMessage());
        Map<UUID, ReconciliationState> states = readBatchStatesWithBackoff(
                intents.stream().map(SweepIntent::jobId).toList());
        if (states == null) {
            return new SweepReconcileCounts(0, 0, 0, false, true);
        }
        int req = 0;
        int can = 0;
        int dead = 0;
        boolean anyRolledBack = false;
        boolean anyUnresolved = false;
        for (SweepIntent intent : intents) {
            ReconciliationState s = states.get(intent.jobId());
            if (s == null) {
                anyUnresolved = true;
                continue;
            }
            boolean committed = switch (intent.action()) {
                case REQUEUE -> {
                    boolean matched = ("PENDING".equals(s.jobStatus()) && s.workerId() == null && s.fencingToken() == intent.expectedOldToken())
                            || s.fencingToken() > intent.expectedOldToken()
                            || isTerminalJobStatus(s.jobStatus());
                    if (matched) req++;
                    yield matched;
                }
                case CANCEL -> {
                    boolean matched = "CANCELLED".equals(s.jobStatus())
                            || s.fencingToken() > intent.expectedOldToken()
                            || "COMPLETED".equals(s.jobStatus())
                            || "DEAD_LETTER".equals(s.jobStatus());
                    if (matched) can++;
                    yield matched;
                }
                case DEAD_LETTER -> {
                    boolean matched = ("DEAD_LETTER".equals(s.jobStatus())
                            && s.fencingToken() == intent.expectedOldToken()
                            && "MAX_ATTEMPTS_EXCEEDED".equals(s.lastErrorCode())
                            && s.resultCount() == 0)
                            || s.fencingToken() > intent.expectedOldToken()
                            || isTerminalJobStatus(s.jobStatus());
                    if (matched) dead++;
                    yield matched;
                }
            };
            if (!committed) {
                if ("LEASED".equals(s.jobStatus()) && s.fencingToken() == intent.expectedOldToken()) {
                    anyRolledBack = true;
                } else {
                    anyUnresolved = true;
                }
            }
        }
        return new SweepReconcileCounts(req, can, dead, anyRolledBack && !anyUnresolved, anyUnresolved);
    }

    // -------------------------------------------------------------------------
    // Internal SQL helpers
    // -------------------------------------------------------------------------

    record LoadedSubmission(UUID problemId, String fileName, String sourceCode, String status) {
    }

    record LoadedProblem(int passingScorePercent, int timeLimitMs, int memoryLimitMs) {
    }

    private LoadedSubmission loadSubmission(Connection conn, UUID submissionId) throws SQLException {
        String sql = "SELECT problem_id, file_name, source_code, status FROM coding_submissions WHERE id = ?";
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setQueryTimeout(queryTimeoutSeconds);
            ps.setObject(1, submissionId);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) {
                    return null;
                }
                return new LoadedSubmission(
                        rs.getObject("problem_id", UUID.class),
                        rs.getString("file_name"),
                        rs.getString("source_code"),
                        rs.getString("status")
                );
            }
        }
    }

    private LoadedProblem loadProblem(Connection conn, UUID problemId) throws SQLException {
        String sql = "SELECT passing_score_percent, time_limit_ms, memory_limit_mb FROM coding_problems WHERE id = ?";
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setQueryTimeout(queryTimeoutSeconds);
            ps.setObject(1, problemId);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) {
                    return null;
                }
                return new LoadedProblem(
                        rs.getInt("passing_score_percent"),
                        rs.getInt("time_limit_ms"),
                        rs.getInt("memory_limit_mb")
                );
            }
        }
    }

    private List<ProblemTestCaseSpec> loadTestCases(Connection conn, UUID problemId) throws SQLException {
        String sql = """
                SELECT id, case_order, is_public, input_data, expected_output, weight
                FROM coding_test_cases
                WHERE problem_id = ?
                ORDER BY case_order ASC
                """;
        List<ProblemTestCaseSpec> list = new ArrayList<>();
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setQueryTimeout(queryTimeoutSeconds);
            ps.setObject(1, problemId);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    UUID id = rs.getObject("id", UUID.class);
                    int order = rs.getInt("case_order");
                    boolean pub = rs.getBoolean("is_public");
                    String inStr = rs.getString("input_data");
                    String exp = rs.getString("expected_output");
                    int weight = rs.getInt("weight");
                    byte[] stdinBytes = inStr == null || inStr.isEmpty()
                            ? new byte[0]
                            : inStr.getBytes(StandardCharsets.UTF_8);
                    list.add(new ProblemTestCaseSpec(id, order, pub, weight, stdinBytes, exp == null ? "" : exp));
                }
            }
        }
        return list;
    }

    static String validateLoadedPayload(LoadedSubmission sub, LoadedProblem prob, List<ProblemTestCaseSpec> cases) {
        if (!"Main.java".equals(sub.fileName())) {
            return "INVALID_SOURCE";
        }
        try {
            SandboxWorkspaceService.validateSource(sub.sourceCode());
        } catch (IllegalArgumentException ex) {
            return "INVALID_SOURCE";
        }
        if (prob.passingScorePercent() < WeightedScoreCalculator.MIN_PASSING_SCORE_PERCENT
                || prob.passingScorePercent() > WeightedScoreCalculator.MAX_PASSING_SCORE_PERCENT) {
            return "INVALID_LIMITS";
        }
        if (prob.timeLimitMs() < MIN_TIME_LIMIT_MS || prob.timeLimitMs() > MAX_TIME_LIMIT_MS) {
            return "INVALID_LIMITS";
        }
        if (cases == null || cases.isEmpty() || cases.size() > SandboxJobOrchestrator.MAX_TEST_CASES) {
            return "INVALID_TEST_CASES";
        }
        long totalWeight = 0L;
        long totalStdinBytes = 0L;
        Set<Integer> seenOrders = new HashSet<>();
        for (ProblemTestCaseSpec tc : cases) {
            if (tc.caseOrder() < 1 || !seenOrders.add(tc.caseOrder())) {
                return "INVALID_TEST_CASES";
            }
            if (tc.weight() < WeightedScoreCalculator.MIN_WEIGHT
                    || tc.weight() > WeightedScoreCalculator.MAX_WEIGHT) {
                return "INVALID_WEIGHTS";
            }
            totalWeight += tc.weight();
            if (totalWeight > WeightedScoreCalculator.MAX_TOTAL_WEIGHT) {
                return "INVALID_WEIGHTS";
            }
            int stdinLen = tc.stdinBytes().length;
            if (stdinLen > JobTestCase.MAX_STDIN_BYTES_PER_TEST) {
                return "INVALID_TEST_CASES";
            }
            totalStdinBytes += stdinLen;
            if (totalStdinBytes > JobTestCase.MAX_TOTAL_STDIN_BYTES_PER_JOB) {
                return "INVALID_TEST_CASES";
            }
            if (tc.expectedOutput().getBytes(StandardCharsets.UTF_8).length > GradedTestCaseSpec.MAX_EXPECTED_OUTPUT_BYTES) {
                return "INVALID_TEST_CASES";
            }
        }
        return null;
    }

    private boolean markSubmissionCompiling(Connection conn, UUID submissionId) throws SQLException {
        String sql = """
                UPDATE coding_submissions
                SET status = 'COMPILING',
                    started_at = NOW()
                WHERE id = ?
                  AND status IN ('QUEUED', 'COMPILING', 'RUNNING')
                """;
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setQueryTimeout(queryTimeoutSeconds);
            ps.setObject(1, submissionId);
            return ps.executeUpdate() == 1;
        }
    }

    private void quarantineJobInTx(
            Connection conn,
            UUID jobId,
            UUID submissionId,
            boolean submissionExists,
            long token,
            String errorCode
    ) throws SQLException {
        String jobSql = """
                UPDATE execution_jobs
                SET status = 'DEAD_LETTER',
                    worker_id = NULL,
                    job_started_at = NULL,
                    locked_until = NULL,
                    last_error_code = ?,
                    updated_at = NOW()
                WHERE id = ?
                """;
        try (PreparedStatement ps = conn.prepareStatement(jobSql)) {
            ps.setQueryTimeout(queryTimeoutSeconds);
            ps.setString(1, errorCode);
            ps.setObject(2, jobId);
            ps.executeUpdate();
        }
        if (submissionExists) {
            String subSql = """
                    UPDATE coding_submissions
                    SET status = 'SYSTEM_ERROR',
                        passed_count = 0,
                        total_count = 0,
                        earned_weight = 0,
                        total_weight = 0,
                        score_percent = 0,
                        passed = FALSE,
                        completed_at = COALESCE(completed_at, NOW())
                    WHERE id = ?
                      AND status IN ('QUEUED', 'COMPILING', 'RUNNING')
                    """;
            try (PreparedStatement psSub = conn.prepareStatement(subSql)) {
                psSub.setQueryTimeout(queryTimeoutSeconds);
                psSub.setObject(1, submissionId);
                psSub.executeUpdate();
            }
        }
        String entityType = submissionExists ? "CODING_SUBMISSION" : "EXECUTION_JOB";
        String entityId = (submissionExists ? submissionId : jobId).toString();
        insertAudit(conn,
                deterministicAuditId(jobId, token, "CODING_EXECUTION_SYSTEM_ERROR"),
                "CODING_EXECUTION_SYSTEM_ERROR",
                entityType,
                entityId,
                sanitizeJsonDetails(jobId, token, errorCode, "INVALID_OR_INCONSISTENT_JOB"));
    }

    private boolean cancelSubmissionIfNonTerminal(Connection conn, UUID submissionId) throws SQLException {
        String sql = """
                UPDATE coding_submissions
                SET status = 'CANCELLED',
                    completed_at = COALESCE(completed_at, NOW())
                WHERE id = ?
                  AND status IN ('QUEUED', 'COMPILING', 'RUNNING')
                """;
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setQueryTimeout(queryTimeoutSeconds);
            ps.setObject(1, submissionId);
            return ps.executeUpdate() == 1;
        }
    }

    private void purgePartialTestResults(Connection conn, UUID submissionId) throws SQLException {
        String sql = "DELETE FROM coding_test_case_results WHERE submission_id = ?";
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setQueryTimeout(queryTimeoutSeconds);
            ps.setObject(1, submissionId);
            ps.executeUpdate();
        }
    }

    private void insertTestCaseResults(
            Connection conn,
            UUID submissionId,
            List<GradedTestCaseResult> results,
            Map<String, UUID> testCaseUuidById
    ) throws SQLException {
        String sql = """
                INSERT INTO coding_test_case_results (
                    id, submission_id, test_case_id, case_order, is_public, weight,
                    outcome, passed, execution_time_ms, exit_code, memory_classification_reason,
                    diagnostic_excerpt_truncated, raw_output_limit_exceeded, comparison_data_incomplete,
                    actual_output_excerpt, error_excerpt
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """;
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setQueryTimeout(queryTimeoutSeconds);
            for (GradedTestCaseResult r : results) {
                UUID tcUuid = testCaseUuidById != null
                        ? testCaseUuidById.get(r.testCaseId())
                        : UUID.fromString(r.testCaseId());
                if (tcUuid == null) {
                    tcUuid = UUID.fromString(r.testCaseId());
                }
                String actualOut = stripNul(OutputSanitizer.sanitizeAndCap(r.actualOutputExcerpt()));
                String errOut = stripNul(OutputSanitizer.sanitizeAndCap(r.errorExcerpt()));
                String[] fitted = fitCombined16Kb(actualOut, errOut);

                ps.setObject(1, UUID.randomUUID());
                ps.setObject(2, submissionId);
                ps.setObject(3, tcUuid);
                ps.setInt(4, r.caseOrder());
                ps.setBoolean(5, r.isPublic());
                ps.setInt(6, r.weight());
                ps.setString(7, r.outcome().name());
                ps.setBoolean(8, r.passed());
                if (r.executionTimeMs() == null) {
                    ps.setNull(9, Types.INTEGER);
                } else {
                    ps.setInt(9, (int) Math.min(Integer.MAX_VALUE, Math.max(0L, r.executionTimeMs())));
                }
                if (r.exitCode() == null) {
                    ps.setNull(10, Types.INTEGER);
                } else {
                    ps.setInt(10, r.exitCode());
                }
                ps.setString(11, r.memoryClassificationReason().name());
                ps.setBoolean(12, r.outputDiagnosticsStatus().diagnosticExcerptTruncated());
                ps.setBoolean(13, r.outputDiagnosticsStatus().rawOutputLimitExceeded());
                ps.setBoolean(14, r.outputDiagnosticsStatus().comparisonDataIncomplete());
                ps.setString(15, fitted[0]);
                ps.setString(16, fitted[1]);
                ps.addBatch();
            }
            ps.executeBatch();
        }
    }

    private void updateSubmissionTerminal(
            Connection conn,
            UUID submissionId,
            String subStatus,
            GradedSubmissionResult result
    ) throws SQLException {
        String sql = """
                UPDATE coding_submissions
                SET status = ?,
                    compiler_output = ?,
                    passed_count = ?,
                    total_count = ?,
                    earned_weight = ?,
                    total_weight = ?,
                    score_percent = ?,
                    passed = ?,
                    completed_at = NOW()
                WHERE id = ?
                """;
        String sanitizedCompiler = capUtf8Bytes(stripNul(OutputSanitizer.sanitizeAndCap(result.compilerOutput())), 16_384);
        boolean systemError = result.outcome() == SubmissionGradingOutcome.SYSTEM_ERROR;
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setQueryTimeout(queryTimeoutSeconds);
            ps.setString(1, subStatus);
            ps.setString(2, sanitizedCompiler);
            ps.setInt(3, systemError ? 0 : result.passedCount());
            ps.setInt(4, result.totalCount());
            ps.setInt(5, systemError ? 0 : (int) Math.min(Integer.MAX_VALUE, result.earnedWeight()));
            ps.setInt(6, (int) Math.min(Integer.MAX_VALUE, result.totalWeight()));
            ps.setInt(7, systemError ? 0 : result.scorePercent());
            ps.setBoolean(8, !systemError && result.passed());
            ps.setObject(9, submissionId);
            ps.executeUpdate();
        }
    }

    private void sweepCancelJob(Connection conn, SweepIntent intent) throws SQLException {
        try (PreparedStatement psJob = conn.prepareStatement("""
                UPDATE execution_jobs
                SET status = 'CANCELLED',
                    worker_id = NULL,
                    job_started_at = NULL,
                    locked_until = NULL,
                    last_error_code = 'CANCELLED_WHILE_LEASED',
                    updated_at = NOW()
                WHERE id = ?
                """)) {
            psJob.setQueryTimeout(queryTimeoutSeconds);
            psJob.setObject(1, intent.jobId());
            psJob.executeUpdate();
        }
        if (cancelSubmissionIfNonTerminal(conn, intent.submissionId())) {
            purgePartialTestResults(conn, intent.submissionId());
            insertAudit(conn,
                    intent.deterministicAuditId(),
                    "CODING_SUBMISSION_CANCELLED",
                    "CODING_SUBMISSION",
                    intent.submissionId().toString(),
                    sanitizeJsonDetails(intent.jobId(), intent.expectedOldToken(), "CANCELLED_WHILE_LEASED", "SWEEPER_CANCEL"));
        }
    }

    private void sweepRequeueJob(Connection conn, SweepIntent intent) throws SQLException {
        try (PreparedStatement psJob = conn.prepareStatement("""
                UPDATE execution_jobs
                SET status = 'PENDING',
                    worker_id = NULL,
                    job_started_at = NULL,
                    locked_until = NULL,
                    last_error_code = 'LEASE_EXPIRED',
                    updated_at = NOW()
                WHERE id = ?
                """)) {
            psJob.setQueryTimeout(queryTimeoutSeconds);
            psJob.setObject(1, intent.jobId());
            psJob.executeUpdate();
        }
        try (PreparedStatement psSub = conn.prepareStatement("""
                UPDATE coding_submissions
                SET status = 'QUEUED',
                    started_at = NULL
                WHERE id = ?
                  AND status IN ('QUEUED', 'COMPILING', 'RUNNING')
                """)) {
            psSub.setQueryTimeout(queryTimeoutSeconds);
            psSub.setObject(1, intent.submissionId());
            psSub.executeUpdate();
        }
    }

    private void sweepDeadLetterJob(Connection conn, SweepIntent intent) throws SQLException {
        purgePartialTestResults(conn, intent.submissionId());
        try (PreparedStatement psJob = conn.prepareStatement("""
                UPDATE execution_jobs
                SET status = 'DEAD_LETTER',
                    worker_id = NULL,
                    job_started_at = NULL,
                    locked_until = NULL,
                    last_error_code = 'MAX_ATTEMPTS_EXCEEDED',
                    updated_at = NOW()
                WHERE id = ?
                """)) {
            psJob.setQueryTimeout(queryTimeoutSeconds);
            psJob.setObject(1, intent.jobId());
            psJob.executeUpdate();
        }
        try (PreparedStatement psSub = conn.prepareStatement("""
                UPDATE coding_submissions
                SET status = 'SYSTEM_ERROR',
                    passed_count = 0,
                    total_count = 0,
                    earned_weight = 0,
                    total_weight = 0,
                    score_percent = 0,
                    passed = FALSE,
                    completed_at = COALESCE(completed_at, NOW())
                WHERE id = ?
                  AND status IN ('QUEUED', 'COMPILING', 'RUNNING')
                """)) {
            psSub.setQueryTimeout(queryTimeoutSeconds);
            psSub.setObject(1, intent.submissionId());
            psSub.executeUpdate();
        }
        insertAudit(conn,
                intent.deterministicAuditId(),
                "CODING_EXECUTION_SYSTEM_ERROR",
                "CODING_SUBMISSION",
                intent.submissionId().toString(),
                sanitizeJsonDetails(intent.jobId(), intent.expectedOldToken(), "MAX_ATTEMPTS_EXCEEDED", "SWEEPER_DEAD_LETTER"));
    }

    private void insertAudit(
            Connection conn,
            UUID auditId,
            String action,
            String entityType,
            String entityId,
            String detailsJson
    ) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(AUDIT_INSERT_SQL)) {
            ps.setQueryTimeout(queryTimeoutSeconds);
            ps.setObject(1, auditId);
            ps.setString(2, action);
            ps.setString(3, entityType);
            ps.setString(4, entityId);
            ps.setString(5, detailsJson);
            ps.executeUpdate();
        }
    }

    private ReconciliationState readStateWithBackoff(UUID jobId) {
        for (int i = 0; i <= backoffMillis.length; i++) {
            ReconciliationState s = readAuthoritativeStateOnce(jobId);
            if (s != null) {
                return s;
            }
            if (i < backoffMillis.length) {
                sleepQuietly(backoffMillis[i]);
            }
        }
        return null;
    }

    private ReconciliationState readAuthoritativeStateOnce(UUID jobId) {
        try (Connection conn = dataSource.getConnection()) {
            conn.setReadOnly(true);
            try (PreparedStatement ps = conn.prepareStatement(RECONCILE_READ_SQL)) {
                ps.setQueryTimeout(queryTimeoutSeconds);
                ps.setObject(1, jobId);
                try (ResultSet rs = ps.executeQuery()) {
                    if (!rs.next()) {
                        return null;
                    }
                    ReconciliationState st = mapReconcileRow(rs);
                    if (!conn.getAutoCommit()) {
                        conn.rollback();
                    }
                    return st;
                }
            }
        } catch (SQLException ex) {
            log.warn("Reconciliation read-back failed for job {}: {}", jobId, ex.getMessage());
            return null;
        }
    }

    private Map<UUID, ReconciliationState> readBatchStatesWithBackoff(List<UUID> jobIds) {
        for (int i = 0; i <= backoffMillis.length; i++) {
            try (Connection conn = dataSource.getConnection()) {
                conn.setReadOnly(true);
                Array uuidArray = conn.createArrayOf("uuid", jobIds.toArray(new UUID[0]));
                try (PreparedStatement ps = conn.prepareStatement(RECONCILE_BATCH_SQL)) {
                    ps.setQueryTimeout(queryTimeoutSeconds);
                    ps.setArray(1, uuidArray);
                    Map<UUID, ReconciliationState> map = new HashMap<>(jobIds.size() * 2);
                    try (ResultSet rs = ps.executeQuery()) {
                        while (rs.next()) {
                            map.put(rs.getObject("job_id", UUID.class), mapReconcileRow(rs));
                        }
                    }
                    if (!conn.getAutoCommit()) {
                        conn.rollback();
                    }
                    return map;
                } finally {
                    uuidArray.free();
                }
            } catch (SQLException ex) {
                log.warn("Batch reconciliation read-back failed: {}", ex.getMessage());
                if (i < backoffMillis.length) {
                    sleepQuietly(backoffMillis[i]);
                }
            }
        }
        return null;
    }

    private static ReconciliationState mapReconcileRow(ResultSet rs) throws SQLException {
        Timestamp lockTs = rs.getTimestamp("locked_until");
        Timestamp nowTs = rs.getTimestamp("db_now");
        Timestamp compTs = rs.getTimestamp("completed_at");
        return new ReconciliationState(
                rs.getString("job_status"),
                rs.getLong("fencing_token"),
                rs.getString("worker_id"),
                rs.getBoolean("cancel_requested"),
                rs.getString("last_error_code"),
                lockTs != null ? lockTs.toInstant() : null,
                nowTs != null ? nowTs.toInstant() : null,
                rs.getString("sub_status"),
                compTs != null ? compTs.toInstant() : null,
                rs.getInt("result_count")
        );
    }

    static UUID deterministicAuditId(UUID jobId, long fencingToken, String action) {
        String key = "worker-audit:" + jobId + ":" + fencingToken + ":" + action;
        return UUID.nameUUIDFromBytes(key.getBytes(StandardCharsets.UTF_8));
    }

    private static String mapSubmissionStatus(GradedSubmissionResult result) {
        return switch (result.outcome()) {
            case PASSED -> "PASSED";
            case FAILED -> "FAILED";
            case COMPILATION_ERROR -> "COMPILATION_ERROR";
            case TIME_LIMIT_EXCEEDED -> "TIME_LIMIT_EXCEEDED";
            case SYSTEM_ERROR -> "SYSTEM_ERROR";
        };
    }

    private static String mapJobErrorCode(GradedSubmissionResult result) {
        if (result.outcome() != SubmissionGradingOutcome.SYSTEM_ERROR) {
            return null;
        }
        return result.cleanupStatus().name().equals("CLEANUP_FAILED")
                ? "CONTAINER_CLEANUP_TIMEOUT"
                : "WORKER_SYSTEM_ERROR";
    }

    private static boolean isTerminalSubmissionStatus(String status) {
        return status != null && !status.equals("QUEUED") && !status.equals("COMPILING") && !status.equals("RUNNING");
    }

    private static boolean isTerminalJobStatus(String status) {
        return "COMPLETED".equals(status) || "DEAD_LETTER".equals(status) || "CANCELLED".equals(status);
    }

    private static String sanitizeJsonDetails(UUID jobId, long token, String errorCode, String category) {
        return "{\"jobId\":\"" + jobId + "\",\"fencingToken\":" + token
                + ",\"errorCode\":\"" + escapeJson(errorCode)
                + "\",\"category\":\"" + escapeJson(category) + "\"}";
    }

    private static String sanitizeAuditResultDetails(
            ClaimedJob job,
            GradedSubmissionResult result,
            String subStatus
    ) {
        return "{\"jobId\":\"" + job.jobId()
                + "\",\"fencingToken\":" + job.fencingToken()
                + ",\"status\":\"" + subStatus
                + "\",\"scorePercent\":" + (result.outcome() == SubmissionGradingOutcome.SYSTEM_ERROR ? 0 : result.scorePercent())
                + ",\"passedCount\":" + (result.outcome() == SubmissionGradingOutcome.SYSTEM_ERROR ? 0 : result.passedCount())
                + ",\"totalCount\":" + result.totalCount()
                + ",\"cleanupStatus\":\"" + result.cleanupStatus().name() + "\"}";
    }

    private static String escapeJson(String value) {
        if (value == null) {
            return "";
        }
        return value.replace("\\", "\\\\").replace("\"", "\\\"");
    }

    private static String[] fitCombined16Kb(String a, String b) {
        String s1 = a == null ? "" : a;
        String s2 = b == null ? "" : b;
        byte[] b1 = s1.getBytes(StandardCharsets.UTF_8);
        byte[] b2 = s2.getBytes(StandardCharsets.UTF_8);
        if (b1.length + b2.length <= 16_384) {
            return new String[]{s1, s2};
        }
        String c1 = capUtf8Bytes(s1, Math.min(8_192, b1.length));
        int remaining = 16_384 - c1.getBytes(StandardCharsets.UTF_8).length;
        String c2 = capUtf8Bytes(s2, Math.max(0, remaining));
        return new String[]{c1, c2};
    }

    private static String stripNul(String text) {
        return text == null ? "" : text.replace("\u0000", "");
    }

    private static String capUtf8Bytes(String input, int maxBytes) {
        if (input == null) {
            return "";
        }
        byte[] raw = input.getBytes(StandardCharsets.UTF_8);
        if (raw.length <= maxBytes) {
            return input;
        }
        int end = maxBytes;
        while (end > 0 && (raw[end] & 0xC0) == 0x80) {
            end--;
        }
        return new String(raw, 0, end, StandardCharsets.UTF_8);
    }

    private static void ensureManualTx(Connection conn) throws SQLException {
        if (conn.getAutoCommit()) {
            conn.setAutoCommit(false);
        }
    }

    private static void safeRollback(Connection conn) {
        try {
            if (!conn.getAutoCommit()) {
                conn.rollback();
            }
        } catch (SQLException ignored) {
            // Best-effort rollback
        }
    }

    private static void sleepQuietly(long millis) {
        if (millis <= 0L) {
            return;
        }
        try {
            Thread.sleep(millis);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
        }
    }
}
