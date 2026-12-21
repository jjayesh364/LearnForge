package com.assessment.worker.db;

import com.assessment.worker.db.JdbcExecutionJobRepository.InternalPublishReconcile;
import com.assessment.worker.db.JdbcExecutionJobRepository.LoadedProblem;
import com.assessment.worker.db.JdbcExecutionJobRepository.LoadedSubmission;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class JdbcExecutionJobRepositoryTest {

    private static final String VALID_SOURCE = "public class Main { public static void main(String[] args) {} }";

    @Test
    void evaluateClaimReconciliationRequiresConfirmedValidOwnership() {
        UUID jobId = UUID.randomUUID();
        UUID subId = UUID.randomUUID();
        UUID probId = UUID.randomUUID();
        Instant now = Instant.parse("2026-12-03T10:00:00Z");
        ClaimedJob job = new ClaimedJob(
                jobId, subId, probId, 2L, 1, now,
                "Main.java", VALID_SOURCE, 100, 1000,
                List.of(new ProblemTestCaseSpec(UUID.randomUUID(), 1, true, 1, new byte[0], "ok"))
        );

        ReconciliationState activeOwn = new ReconciliationState(
                "LEASED", 2L, "worker-a", false, null,
                now.plusSeconds(30), now, "COMPILING", null, 0
        );
        assertEquals(ClaimResult.Outcome.CLAIMED,
                JdbcExecutionJobRepository.evaluateClaimReconciliation(job, "worker-a", activeOwn).outcome());

        ReconciliationState rolledBackPending = new ReconciliationState(
                "PENDING", 1L, null, false, null,
                null, now, "QUEUED", null, 0
        );
        assertEquals(ClaimResult.Outcome.EMPTY,
                JdbcExecutionJobRepository.evaluateClaimReconciliation(job, "worker-a", rolledBackPending).outcome());

        ReconciliationState supersededWorker = new ReconciliationState(
                "LEASED", 3L, "worker-b", false, null,
                now.plusSeconds(30), now, "COMPILING", null, 0
        );
        assertEquals(ClaimResult.Outcome.EMPTY,
                JdbcExecutionJobRepository.evaluateClaimReconciliation(job, "worker-a", supersededWorker).outcome());

        ReconciliationState expiredLock = new ReconciliationState(
                "LEASED", 2L, "worker-a", false, null,
                now.minusSeconds(1), now, "COMPILING", null, 0
        );
        assertEquals(ClaimResult.Outcome.EMPTY,
                JdbcExecutionJobRepository.evaluateClaimReconciliation(job, "worker-a", expiredLock).outcome());

        ReconciliationState cancelledMidFlight = new ReconciliationState(
                "LEASED", 2L, "worker-a", true, null,
                now.plusSeconds(30), now, "COMPILING", null, 0
        );
        assertEquals(ClaimResult.Outcome.EMPTY,
                JdbcExecutionJobRepository.evaluateClaimReconciliation(job, "worker-a", cancelledMidFlight).outcome());
    }

    @Test
    void evaluatePublishStateDistinguishesCommittedRolledBackAndStale() {
        Instant now = Instant.parse("2026-12-03T10:00:00Z");

        ReconciliationState committed = new ReconciliationState(
                "COMPLETED", 4L, "worker-a", false, null,
                null, now, "PASSED", now, 3
        );
        assertEquals(InternalPublishReconcile.ALREADY_COMMITTED,
                JdbcExecutionJobRepository.evaluatePublishState(4L, "worker-a", "PASSED", 3, committed));

        ReconciliationState rolledBackLeaseValid = new ReconciliationState(
                "LEASED", 4L, "worker-a", false, null,
                now.plusSeconds(20), now, "RUNNING", null, 0
        );
        assertEquals(InternalPublishReconcile.ROLLED_BACK_LEASE_VALID,
                JdbcExecutionJobRepository.evaluatePublishState(4L, "worker-a", "PASSED", 3, rolledBackLeaseValid));

        ReconciliationState cancelRequested = new ReconciliationState(
                "LEASED", 4L, "worker-a", true, null,
                now.plusSeconds(20), now, "RUNNING", null, 0
        );
        assertEquals(InternalPublishReconcile.STALE_OR_CANCELLED,
                JdbcExecutionJobRepository.evaluatePublishState(4L, "worker-a", "PASSED", 3, cancelRequested));

        ReconciliationState expired = new ReconciliationState(
                "LEASED", 4L, "worker-a", false, null,
                now.minusSeconds(1), now, "RUNNING", null, 0
        );
        assertEquals(InternalPublishReconcile.STALE_OR_CANCELLED,
                JdbcExecutionJobRepository.evaluatePublishState(4L, "worker-a", "PASSED", 3, expired));
    }

    @Test
    void classifyCancellationReadBackCoversAllStates() {
        Instant now = Instant.parse("2026-12-03T10:00:00Z");
        assertEquals(CancelOutcome.OUTCOME_UNKNOWN,
                JdbcExecutionJobRepository.classifyCancellationReadBack(null, 5L, "worker-a"));

        ReconciliationState cancelled = new ReconciliationState(
                "CANCELLED", 5L, null, true, "CANCELLED_WHILE_LEASED",
                null, now, "CANCELLED", now, 0
        );
        assertEquals(CancelOutcome.CANCELLED,
                JdbcExecutionJobRepository.classifyCancellationReadBack(cancelled, 5L, "worker-a"));

        ReconciliationState alreadyCompleted = new ReconciliationState(
                "COMPLETED", 5L, "worker-a", false, null,
                null, now, "PASSED", now, 2
        );
        assertEquals(CancelOutcome.ALREADY_FINALIZED,
                JdbcExecutionJobRepository.classifyCancellationReadBack(alreadyCompleted, 5L, "worker-a"));

        ReconciliationState stillLeasedBySelf = new ReconciliationState(
                "LEASED", 5L, "worker-a", true, null,
                now.plusSeconds(20), now, "RUNNING", null, 0
        );
        assertEquals(CancelOutcome.STALE_OR_SUPERSEDED,
                JdbcExecutionJobRepository.classifyCancellationReadBack(stillLeasedBySelf, 5L, "worker-a"));

        ReconciliationState expiredUnCancelledSelf = new ReconciliationState(
                "LEASED", 5L, "worker-a", false, null,
                now.minusSeconds(5), now, "RUNNING", null, 0
        );
        assertEquals(CancelOutcome.STALE_OR_SUPERSEDED,
                JdbcExecutionJobRepository.classifyCancellationReadBack(expiredUnCancelledSelf, 5L, "worker-a"));

        ReconciliationState sweeperRequeued = new ReconciliationState(
                "PENDING", 5L, null, false, "LEASE_EXPIRED",
                null, now, "QUEUED", null, 0
        );
        assertEquals(CancelOutcome.STALE_OR_SUPERSEDED,
                JdbcExecutionJobRepository.classifyCancellationReadBack(sweeperRequeued, 5L, "worker-a"));

        ReconciliationState supersededByOtherWorker = new ReconciliationState(
                "LEASED", 6L, "worker-b", false, null,
                now.plusSeconds(30), now, "COMPILING", null, 0
        );
        assertEquals(CancelOutcome.STALE_OR_SUPERSEDED,
                JdbcExecutionJobRepository.classifyCancellationReadBack(supersededByOtherWorker, 5L, "worker-a"));

        ReconciliationState cancelledByNewerToken = new ReconciliationState(
                "CANCELLED", 6L, "worker-b", true, "CANCELLED_BY_REQUEST",
                null, now, "CANCELLED", now, 0
        );
        assertEquals(CancelOutcome.STALE_OR_SUPERSEDED,
                JdbcExecutionJobRepository.classifyCancellationReadBack(cancelledByNewerToken, 5L, "worker-a"));

        ReconciliationState cancelledByOtherWorkerSameToken = new ReconciliationState(
                "CANCELLED", 5L, "worker-b", true, "CANCELLED_BY_REQUEST",
                null, now, "CANCELLED", now, 0
        );
        assertEquals(CancelOutcome.STALE_OR_SUPERSEDED,
                JdbcExecutionJobRepository.classifyCancellationReadBack(cancelledByOtherWorkerSameToken, 5L, "worker-a"));
    }

    @Test
    void validateLoadedPayloadRejectsInvalidInputsAndAcceptsValidPayload() {
        UUID probId = UUID.randomUUID();
        LoadedSubmission validSub = new LoadedSubmission(probId, "Main.java", VALID_SOURCE, "QUEUED");
        LoadedProblem validProb = new LoadedProblem(100, 1000, 256);
        List<ProblemTestCaseSpec> validCases = List.of(
                new ProblemTestCaseSpec(UUID.randomUUID(), 1, true, 10, "1".getBytes(StandardCharsets.UTF_8), "1")
        );
        assertNull(JdbcExecutionJobRepository.validateLoadedPayload(validSub, validProb, validCases));
        assertNull(JdbcExecutionJobRepository.validateLoadedPayload(
                validSub, new LoadedProblem(1, 1000, 256), validCases));

        assertEquals("INVALID_LIMITS", JdbcExecutionJobRepository.validateLoadedPayload(
                validSub, new LoadedProblem(0, 1000, 256), validCases));
        assertEquals("INVALID_LIMITS", JdbcExecutionJobRepository.validateLoadedPayload(
                validSub, new LoadedProblem(-1, 1000, 256), validCases));
        assertEquals("INVALID_LIMITS", JdbcExecutionJobRepository.validateLoadedPayload(
                validSub, new LoadedProblem(101, 1000, 256), validCases));

        assertEquals("INVALID_SOURCE", JdbcExecutionJobRepository.validateLoadedPayload(
                new LoadedSubmission(probId, "Solution.java", VALID_SOURCE, "QUEUED"), validProb, validCases));
        assertEquals("INVALID_LIMITS", JdbcExecutionJobRepository.validateLoadedPayload(
                validSub, new LoadedProblem(100, 2500, 256), validCases));
        assertEquals("INVALID_LIMITS", JdbcExecutionJobRepository.validateLoadedPayload(
                validSub, new LoadedProblem(100, 499, 256), validCases));
        assertEquals("INVALID_TEST_CASES", JdbcExecutionJobRepository.validateLoadedPayload(
                validSub, validProb, List.of()));

        List<ProblemTestCaseSpec> tooManyCases = new ArrayList<>();
        for (int i = 1; i <= 26; i++) {
            tooManyCases.add(new ProblemTestCaseSpec(UUID.randomUUID(), i, true, 1, new byte[0], "1"));
        }
        assertEquals("INVALID_TEST_CASES", JdbcExecutionJobRepository.validateLoadedPayload(validSub, validProb, tooManyCases));

        assertEquals("INVALID_WEIGHTS", JdbcExecutionJobRepository.validateLoadedPayload(
                validSub, validProb, List.of(new ProblemTestCaseSpec(UUID.randomUUID(), 1, true, 0, new byte[0], "1"))));
    }

    @Test
    void deterministicAuditIdIsStableAndUniquePerActionAndToken() {
        UUID jobId = UUID.fromString("11111111-1111-1111-1111-111111111111");
        UUID id1 = JdbcExecutionJobRepository.deterministicAuditId(jobId, 3L, "CODING_SUBMISSION_GRADED");
        UUID id2 = JdbcExecutionJobRepository.deterministicAuditId(jobId, 3L, "CODING_SUBMISSION_GRADED");
        UUID id3 = JdbcExecutionJobRepository.deterministicAuditId(jobId, 4L, "CODING_SUBMISSION_GRADED");
        UUID id4 = JdbcExecutionJobRepository.deterministicAuditId(jobId, 3L, "CODING_SUBMISSION_CANCELLED");

        assertEquals(id1, id2);
        assertNotEquals(id1, id3);
        assertNotEquals(id1, id4);
    }
}
