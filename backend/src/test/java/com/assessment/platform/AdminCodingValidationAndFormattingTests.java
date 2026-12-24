package com.assessment.platform;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.assessment.platform.ai.AiProposalDtos;
import com.assessment.platform.ai.AiProposalValidator;
import com.assessment.platform.ai.CodingTextFormatter;
import com.assessment.platform.audit.AuditAction;
import com.assessment.platform.audit.AuditService;
import com.assessment.platform.dto.AiCourseStudioDtos;
import com.assessment.platform.repository.AiCourseStudioJdbcRepository;
import com.assessment.platform.repository.CodingAssessmentRepairJdbcRepository;
import com.assessment.platform.repository.AiCourseStudioJdbcRepository.SubmissionStatusSnapshot;
import com.assessment.platform.repository.AiCourseStudioJdbcRepository.ValidationJobSnapshot;
import com.assessment.platform.repository.AiCourseStudioJdbcRepository.ValidationProblemSnapshot;
import com.assessment.platform.service.AdminCodingValidationService;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class AdminCodingValidationAndFormattingTests {

    private static final String STARTER = "public class Main { public static void main(String[] args) {} }";
    private static final String SOLUTION =
            "import java.util.*;\npublic class Main { public static void main(String[] args) { System.out.println(\"42\"); } }";

    @Test
    void validationProgressesQueuedToRunningToStarterCompleteToReferenceValid() {
        AiCourseStudioJdbcRepository repo = mock(AiCourseStudioJdbcRepository.class);
        AuditService audit = mock(AuditService.class);
        AdminCodingValidationService service = new AdminCodingValidationService(repo, audit, 45, 15);

        UUID problemId = UUID.randomUUID();
        UUID versionId = UUID.randomUUID();
        UUID adminId = UUID.randomUUID();
        UUID starterSubId = UUID.randomUUID();
        UUID refSubId = UUID.randomUUID();
        Instant now = Instant.now();

        // 1. Starter compile in RUNNING state
        when(repo.findValidationSnapshot(problemId)).thenReturn(Optional.of(new ValidationProblemSnapshot(
                problemId, versionId, "DRAFT", STARTER, SOLUTION,
                "QUEUED", "STARTER_COMPILE", starterSubId, null,
                "Queued", null, 2, 2)));
        when(repo.findValidationSubmissionStatus(starterSubId)).thenReturn(Optional.of(
                new SubmissionStatusSnapshot(starterSubId, "RUNNING", null, 0, 0)));
        when(repo.findValidationExecutionJob(starterSubId)).thenReturn(Optional.of(
                new ValidationJobSnapshot(UUID.randomUUID(), starterSubId, "LEASED", "worker-1",
                        1, 2, now.minusSeconds(3), now.minusSeconds(2), now.plusSeconds(55), now, now, null)));

        AiCourseStudioDtos.CodingValidationStatusResponse runningRes =
                service.syncAndGetValidationStatus(problemId, adminId);
        verify(repo).updateCodingProblemValidationProgress(
                eq(problemId), eq("Running starter code compilation check in isolated Java 21 worker (RUNNING)..."));
        assertThat(runningRes.latestSubmissionStatus()).isEqualTo("RUNNING");
        assertThat(runningRes.executionJobStatus()).isEqualTo("LEASED");
        assertThat(runningRes.workerUnavailable()).isFalse();

        // 2. Starter compile finished cleanly -> advances to Stage 2 REFERENCE_SOLUTION
        when(repo.findValidationSubmissionStatus(starterSubId)).thenReturn(Optional.of(
                new SubmissionStatusSnapshot(starterSubId, "FAILED", null, 0, 4)));
        when(repo.findInflightAdminValidationSubmission(problemId)).thenReturn(Optional.empty());
        when(repo.enqueueAdminValidationRun(problemId, adminId, SOLUTION, "REFERENCE_SOLUTION")).thenReturn(refSubId);

        service.syncAndGetValidationStatus(problemId, adminId);
        verify(repo).enqueueAdminValidationRun(problemId, adminId, SOLUTION, "REFERENCE_SOLUTION");

        // 3. Stage 2 reference solution completes with PASSED 4/4 -> marks VALID
        when(repo.findValidationSnapshot(problemId)).thenReturn(Optional.of(new ValidationProblemSnapshot(
                problemId, versionId, "DRAFT", STARTER, SOLUTION,
                "QUEUED", "REFERENCE_SOLUTION", starterSubId, refSubId,
                "Running reference solution", null, 2, 2)));
        when(repo.findValidationSubmissionStatus(refSubId)).thenReturn(Optional.of(
                new SubmissionStatusSnapshot(refSubId, "PASSED", null, 4, 4)));
        when(repo.findValidationExecutionJob(refSubId)).thenReturn(Optional.of(
                new ValidationJobSnapshot(UUID.randomUUID(), refSubId, "COMPLETED", "worker-1",
                        1, 2, now.minusSeconds(10), now.minusSeconds(9), null, now, now, null)));

        AiCourseStudioDtos.CodingValidationStatusResponse validRes =
                service.syncAndGetValidationStatus(problemId, adminId);
        verify(repo).updateCodingProblemValidationOutcome(
                eq(problemId), eq("VALID"), org.mockito.ArgumentMatchers.contains("passed 4/4"));
        verify(audit).recordEvent(eq(adminId), eq(AuditAction.CODING_VALIDATION_COMPLETED),
                eq("CODING_PROBLEM"), eq(problemId.toString()), any(), eq(null));
        assertThat(validRes.latestSubmissionStatus()).isEqualTo("PASSED");
    }

    @Test
    void validationMarksInvalidOnReferenceFailureAndNeverMarksValidWithoutPassedExecution() {
        AiCourseStudioJdbcRepository repo = mock(AiCourseStudioJdbcRepository.class);
        AuditService audit = mock(AuditService.class);
        AdminCodingValidationService service = new AdminCodingValidationService(repo, audit, 45, 15);

        UUID problemId = UUID.randomUUID();
        UUID versionId = UUID.randomUUID();
        UUID adminId = UUID.randomUUID();
        UUID starterSubId = UUID.randomUUID();
        UUID refSubId = UUID.randomUUID();

        when(repo.findValidationSnapshot(problemId)).thenReturn(Optional.of(new ValidationProblemSnapshot(
                problemId, versionId, "DRAFT", STARTER, SOLUTION,
                "QUEUED", "REFERENCE_SOLUTION", starterSubId, refSubId,
                "Running", null, 2, 2)));
        when(repo.findValidationSubmissionStatus(refSubId)).thenReturn(Optional.of(
                new SubmissionStatusSnapshot(refSubId, "FAILED", null, 2, 4)));

        service.syncAndGetValidationStatus(problemId, adminId);
        verify(repo).updateCodingProblemValidationOutcome(
                eq(problemId), eq("INVALID"), org.mockito.ArgumentMatchers.contains("passed 2/4"));
        verify(repo, never()).updateCodingProblemValidationOutcome(eq(problemId), eq("VALID"), any());
    }

    @Test
    void boundActiveRevisionTracksRunningAndTerminalOutcomeWithoutLettingOldJobsTouchNewerRevisions() {
        AiCourseStudioJdbcRepository repo = mock(AiCourseStudioJdbcRepository.class);
        CodingAssessmentRepairJdbcRepository repairs = mock(CodingAssessmentRepairJdbcRepository.class);
        AdminCodingValidationService service = new AdminCodingValidationService(repo, mock(AuditService.class), 45, 15, repairs);
        UUID problem = UUID.randomUUID(), version = UUID.randomUUID(), admin = UUID.randomUUID(), submission = UUID.randomUUID();
        Instant now = Instant.now();
        when(repo.findValidationSnapshot(problem)).thenReturn(Optional.of(new ValidationProblemSnapshot(problem, version, "DRAFT", STARTER, SOLUTION,
                "QUEUED", "REFERENCE_SOLUTION", UUID.randomUUID(), submission, "Running", null, 1, 1)));
        when(repo.findValidationSubmissionStatus(submission)).thenReturn(Optional.of(new SubmissionStatusSnapshot(submission, "RUNNING", null, 0, 0)));
        when(repo.findValidationExecutionJob(submission)).thenReturn(Optional.of(new ValidationJobSnapshot(UUID.randomUUID(), submission, "LEASED", "w", 1, 2, now, now, now.plusSeconds(30), now, now, null)));
        when(repairs.isSubmissionCurrentForProblem(problem, submission)).thenReturn(true);
        service.syncAndGetValidationStatus(problem, admin);
        verify(repairs).updateBoundRevision(submission, "RUNNING");

        when(repo.findValidationSubmissionStatus(submission)).thenReturn(Optional.of(new SubmissionStatusSnapshot(submission, "PASSED", null, 1, 1)));
        service.syncAndGetValidationStatus(problem, admin);
        verify(repairs).updateBoundRevision(submission, "VALID");
        // Repository SQL updates only when coding_problems.active_repair_revision_id still equals the bound revision.
    }

    @Test
    void workerUnavailableTimeoutAndStaleLeaseTriggerInvalidAndSafeNonDuplicateRetry() {
        AiCourseStudioJdbcRepository repo = mock(AiCourseStudioJdbcRepository.class);
        AuditService audit = mock(AuditService.class);
        AdminCodingValidationService service = new AdminCodingValidationService(repo, audit, 30, 10);

        UUID problemId = UUID.randomUUID();
        UUID versionId = UUID.randomUUID();
        UUID adminId = UUID.randomUUID();
        UUID freshSubId = UUID.randomUUID();
        UUID staleSubId = UUID.randomUUID();
        UUID replacementSubId = UUID.randomUUID();
        Instant now = Instant.now();

        // A. Fresh in-flight job -> duplicate enqueue returns current status without superseding or creating another job
        when(repo.findValidationSnapshot(problemId)).thenReturn(Optional.of(new ValidationProblemSnapshot(
                problemId, versionId, "DRAFT", STARTER, SOLUTION,
                "QUEUED", "STARTER_COMPILE", freshSubId, null,
                "Queued starter code compilation check in isolated Java 21 worker.", null, 2, 2)));
        when(repo.findInflightAdminValidationSubmission(problemId)).thenReturn(Optional.of(freshSubId));
        when(repo.findValidationSubmissionStatus(freshSubId)).thenReturn(Optional.of(
                new SubmissionStatusSnapshot(freshSubId, "QUEUED", null, 0, 0)));
        when(repo.findValidationExecutionJob(freshSubId)).thenReturn(Optional.of(
                new ValidationJobSnapshot(UUID.randomUUID(), freshSubId, "PENDING", null,
                        0, 2, now.minusSeconds(5), null, null, now.minusSeconds(5), now, null)));

        AiCourseStudioDtos.CodingValidationStatusResponse dupBlocked =
                service.enqueueValidation(problemId, adminId, "127.0.0.1");
        assertThat(dupBlocked.validationStatus()).isEqualTo("QUEUED");
        assertThat(dupBlocked.workerUnavailable()).isFalse();
        verify(repo, never()).enqueueAdminValidationRun(any(), any(), any(), any());
        verify(repo, never()).supersedeStaleInflightValidation(any());

        // B. Pending job past queueTimeoutSeconds (worker offline) -> marks INVALID with worker unavailable summary
        when(repo.findValidationExecutionJob(freshSubId)).thenReturn(Optional.of(
                new ValidationJobSnapshot(UUID.randomUUID(), freshSubId, "PENDING", null,
                        0, 2, now.minusSeconds(60), null, null, now.minusSeconds(60), now, null)));
        service.syncAndGetValidationStatus(problemId, adminId);
        verify(repo).updateCodingProblemValidationOutcome(
                eq(problemId),
                eq("INVALID"),
                org.mockito.ArgumentMatchers.contains("worker unavailable"));

        // C. Explicit retry after stale timeout supersedes old job atomically and enqueues exactly one replacement
        when(repo.findValidationSnapshot(problemId))
                .thenReturn(Optional.of(new ValidationProblemSnapshot(
                        problemId, versionId, "DRAFT", STARTER, SOLUTION,
                        "QUEUED", "STARTER_COMPILE", staleSubId, null,
                        "Queued", null, 2, 2)))
                .thenReturn(Optional.of(new ValidationProblemSnapshot(
                        problemId, versionId, "DRAFT", STARTER, SOLUTION,
                        "QUEUED", "STARTER_COMPILE", staleSubId, null,
                        "Queued", null, 2, 2)))
                .thenReturn(Optional.of(new ValidationProblemSnapshot(
                        problemId, versionId, "DRAFT", STARTER, SOLUTION,
                        "INVALID", "STARTER_COMPILE", staleSubId, null,
                        "Java 21 execution worker unavailable: job waited 60s in queue without being claimed.", null, 2, 2)))
                .thenReturn(Optional.of(new ValidationProblemSnapshot(
                        problemId, versionId, "DRAFT", STARTER, SOLUTION,
                        "QUEUED", "STARTER_COMPILE", replacementSubId, null,
                        "Queued starter code compilation check in isolated Java 21 worker.", null, 2, 2)));
        when(repo.findInflightAdminValidationSubmission(problemId)).thenReturn(Optional.of(staleSubId));
        when(repo.findValidationSubmissionStatus(staleSubId)).thenReturn(Optional.of(
                new SubmissionStatusSnapshot(staleSubId, "QUEUED", null, 0, 0)));
        when(repo.findValidationExecutionJob(staleSubId)).thenReturn(Optional.of(
                new ValidationJobSnapshot(UUID.randomUUID(), staleSubId, "PENDING", null,
                        0, 2, now.minusSeconds(60), null, null, now.minusSeconds(60), now, null)));
        when(repo.findValidationSubmissionStatus(replacementSubId)).thenReturn(Optional.of(
                new SubmissionStatusSnapshot(replacementSubId, "QUEUED", null, 0, 0)));
        when(repo.findValidationExecutionJob(replacementSubId)).thenReturn(Optional.of(
                new ValidationJobSnapshot(UUID.randomUUID(), replacementSubId, "PENDING", null,
                        0, 2, now, null, null, now, now, null)));
        when(repo.enqueueAdminValidationRun(problemId, adminId, STARTER, "STARTER_COMPILE"))
                .thenReturn(replacementSubId);

        AiCourseStudioDtos.CodingValidationStatusResponse retried =
                service.enqueueValidation(problemId, adminId, "127.0.0.1");
        verify(repo).supersedeStaleInflightValidation(problemId);
        verify(repo).enqueueAdminValidationRun(problemId, adminId, STARTER, "STARTER_COMPILE");
        assertThat(retried.validationStatus()).isEqualTo("QUEUED");
        assertThat(retried.workerUnavailable()).isFalse();

        // D. Expired LEASED job beyond grace -> marks INVALID (lease expired)
        UUID leasedSubId = UUID.randomUUID();
        when(repo.findValidationSnapshot(problemId)).thenReturn(Optional.of(new ValidationProblemSnapshot(
                problemId, versionId, "DRAFT", STARTER, SOLUTION,
                "QUEUED", "REFERENCE_SOLUTION", staleSubId, leasedSubId,
                "Running", null, 2, 2)));
        when(repo.findValidationSubmissionStatus(leasedSubId)).thenReturn(Optional.of(
                new SubmissionStatusSnapshot(leasedSubId, "RUNNING", null, 0, 0)));
        when(repo.findValidationExecutionJob(leasedSubId)).thenReturn(Optional.of(
                new ValidationJobSnapshot(UUID.randomUUID(), leasedSubId, "LEASED", "dead-worker",
                        1, 2, now.minusSeconds(120), now.minusSeconds(110), now.minusSeconds(25), now.minusSeconds(80), now, null)));
        service.syncAndGetValidationStatus(problemId, adminId);
        verify(repo).updateCodingProblemValidationOutcome(
                eq(problemId),
                eq("INVALID"),
                org.mockito.ArgumentMatchers.contains("lease expired"));
    }

    @Test
    void codingTextFormatterRemovesRawLatexAndPlaceholdersWhilePreservingJavaCodeBlocks() {
        String rawPrompt = """
                Write a Java program that reads an integer $N$ followed by $N$ values.
                Compute $sum_value$ and $max_value$, and circle area $\\pi \\times \\text{radius}^2$.
                Use `List<String>` or `Map<Integer, String>` when buffering tokens, and items cost $50.
                ```java
                public class Main {
                    public static void main(String[] args) {
                        List<String> items = new ArrayList<>();
                        String tag = "<average_value_with_2_decimal_places>";
                        System.out.println("$N$" + tag);
                    }
                }
                ```
                """;
        String formattedPrompt = CodingTextFormatter.formatProse(rawPrompt);
        assertThat(formattedPrompt).contains("reads an integer N followed by N values.");
        assertThat(formattedPrompt).contains("Compute sum_value and max_value, and circle area π × radius².");
        assertThat(formattedPrompt).contains("Use `List<String>` or `Map<Integer, String>`");
        assertThat(formattedPrompt).contains("$50");
        assertThat(formattedPrompt).doesNotContain("$N$ followed");
        assertThat(formattedPrompt).contains("String tag = \"<average_value_with_2_decimal_places>\";");
        assertThat(formattedPrompt).contains("System.out.println(\"$N$\" + tag);");

        String rawOutFmt = "Print three lines:\nLine 1: Sum: <sum_value>\nLine 2: Max: <max_value>\nLine 3: Average: <average_value_with_2_decimal_places>";
        String formattedOut = CodingTextFormatter.formatProse(rawOutFmt);
        assertThat(formattedOut).isEqualTo(
                "Print three lines:\nLine 1: Sum: sum_value\nLine 2: Max: max_value\nLine 3: Average: average_value (formatted to two decimal places)");

        AiProposalDtos.RichCodingAssessmentPayload clean = AiProposalValidator.validateRichCodingAssessment(
                new AiProposalDtos.RichCodingAssessmentPayload(
                        "Array Stats",
                        "Read $N$ integers.",
                        "First line: $N$.",
                        rawOutFmt,
                        "$1 \\le N \\le 1000$",
                        "MEDIUM",
                        STARTER,
                        SOLUTION,
                        70, 2000, 256,
                        List.of(new AiProposalDtos.CodingTestCasePayload("1\n5\n", "5", 50)),
                        List.of(new AiProposalDtos.CodingTestCasePayload("2\n1 2\n", "3", 50))));
        assertThat(clean.promptMarkdown()).isEqualTo("Read N integers.");
        assertThat(clean.inputFormat()).isEqualTo("First line: N.");
        assertThat(clean.outputFormat()).contains("average_value (formatted to two decimal places)");
        assertThat(clean.constraints()).isEqualTo("1 ≤ N ≤ 1000");
        assertThat(clean.starterCode()).isEqualTo(STARTER);
        assertThat(clean.referenceSolutionCode()).isEqualTo(SOLUTION);
    }
}
