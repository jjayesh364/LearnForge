package com.assessment.platform;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.assessment.platform.audit.AuditService;
import com.assessment.platform.dto.AiCourseStudioDtos;
import com.assessment.platform.dto.StudentLearningDtos;
import com.assessment.platform.entity.AccountStatus;
import com.assessment.platform.entity.User;
import com.assessment.platform.entity.UserRole;
import com.assessment.platform.execution.CodeExecutionException;
import com.assessment.platform.execution.CodeExecutionModels;
import com.assessment.platform.execution.CodeExecutionProvider;
import com.assessment.platform.repository.AiCourseStudioJdbcRepository;
import com.assessment.platform.repository.StudentLearningJdbcRepository;
import com.assessment.platform.security.ActorDbContextExecutor;
import com.assessment.platform.security.PlatformUserDetails;
import com.assessment.platform.service.AdminCodingValidationService;
import com.assessment.platform.service.StudentLearningService;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpSession;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;

class OnlineCompilerServiceIntegrationTests {

    @SuppressWarnings("unchecked")
    private static ObjectProvider<ActorDbContextExecutor> executorReturning(JdbcTemplate jdbc) {
        ActorDbContextExecutor executor = mock(ActorDbContextExecutor.class);
        when(executor.inStudentReadTx(any(), any(), any())).thenAnswer(inv -> {
            Function<JdbcTemplate, ?> cb = inv.getArgument(2);
            return cb.apply(jdbc);
        });
        when(executor.inStudentWriteTx(any(), any(), any())).thenAnswer(inv -> {
            Function<JdbcTemplate, ?> cb = inv.getArgument(2);
            return cb.apply(jdbc);
        });
        ObjectProvider<ActorDbContextExecutor> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(executor);
        return provider;
    }

    private static PlatformUserDetails studentPrincipal(UUID userId) {
        return new PlatformUserDetails(new User(
                userId, "Student", "student@learnforge.edu", "hash",
                UserRole.STUDENT, AccountStatus.ACTIVE, false));
    }

    @Test
    void runCodingPreviewEnforcesDisabledProviderAndRateLimitWithoutLocalFallback() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        StudentLearningJdbcRepository repo = mock(StudentLearningJdbcRepository.class);
        AuditService audit = mock(AuditService.class);
        CodeExecutionProvider codeProvider = mock(CodeExecutionProvider.class);
        StudentLearningService service = new StudentLearningService(
                executorReturning(jdbc), repo, audit, new ObjectMapper());
        service.setCodeExecutionProvider(codeProvider);

        UUID userId = UUID.randomUUID();
        UUID offeringId = UUID.randomUUID();
        UUID assessmentId = UUID.randomUUID();
        UUID chapterId = UUID.randomUUID();
        UUID problemId = UUID.randomUUID();
        UUID enrollmentId = UUID.randomUUID();
        UUID versionId = UUID.randomUUID();

        var assessment = new StudentLearningJdbcRepository.AssessmentRow(
                assessmentId, versionId, chapterId, "CODING", "Lab 1", "Solve", 70, true, true, problemId);
        when(repo.findVisibleAssessment(jdbc, assessmentId, "CODING")).thenReturn(Optional.of(assessment));
        when(repo.findStudentOffering(jdbc, offeringId)).thenReturn(Optional.of(
                new StudentLearningDtos.StudentOfferingSummaryResponse(
                        offeringId, UUID.randomUUID(), "CSC2104", "OOP", "OOP Section A", "Fall 2026",
                        "ACTIVE", UUID.randomUUID(), versionId, 1, "PUBLISHED", enrollmentId,
                        "ACTIVE", Instant.now(), null, null, 1, 1, null, true)));
        when(repo.findVisibleChapter(jdbc, versionId, chapterId, enrollmentId)).thenReturn(Optional.of(
                new StudentLearningJdbcRepository.ChapterRow(
                        chapterId, versionId, chapterId, 1, "Ch 1", "Summary", Instant.now(), "INITIAL")));
        when(repo.isChapterUnlockedForStudent(any(), any())).thenReturn(true);
        when(repo.listCodingSubmissionsForAssessment(jdbc, offeringId, assessmentId)).thenReturn(List.of());
        when(repo.findCodingProblemWithPublicTestCases(jdbc, problemId)).thenReturn(Optional.of(
                new StudentLearningDtos.StudentCodingProblemResponse(
                        problemId, chapterId, "Hello", "Prompt",
                        "class Main {}", 70, 2000, 256, List.of())));
        when(repo.mapPublicTestCaseResultsBySubmission(eq(jdbc), any())).thenReturn(java.util.Map.of());

        // Disabled provider -> NOT_CONFIGURED, never falls back to local javac/java
        when(codeProvider.isEnabled()).thenReturn(false);
        assertThatThrownBy(() -> service.runCodingPreview(
                studentPrincipal(userId), mock(HttpSession.class), offeringId, assessmentId,
                new StudentLearningDtos.RunCodingRequest("Main.java", "public class Main {}", "")))
                .isInstanceOf(CodeExecutionException.class)
                .satisfies(ex -> assertThat(((CodeExecutionException) ex).getCategory())
                        .isEqualTo(CodeExecutionException.ErrorCategory.NOT_CONFIGURED));

        // Enabled provider -> succeeds up to 15/min, 16th is RATE_LIMITED
        when(codeProvider.isEnabled()).thenReturn(true);
        when(codeProvider.runSync(any())).thenReturn(new CodeExecutionModels.CodeRunResult(
                "SUCCESS", "Hello\n", "", 0, null, 0.05, 0.2, 1024.0, false, false, false));

        for (int i = 0; i < 15; i++) {
            var res = service.runCodingPreview(
                    studentPrincipal(userId), mock(HttpSession.class), offeringId, assessmentId,
                    new StudentLearningDtos.RunCodingRequest("Main.java", "public class Main {}", ""));
            assertThat(res.stdout()).isEqualTo("Hello\n");
        }
        assertThatThrownBy(() -> service.runCodingPreview(
                studentPrincipal(userId), mock(HttpSession.class), offeringId, assessmentId,
                new StudentLearningDtos.RunCodingRequest("Main.java", "public class Main {}", "")))
                .isInstanceOf(CodeExecutionException.class)
                .satisfies(ex -> assertThat(((CodeExecutionException) ex).getCategory())
                        .isEqualTo(CodeExecutionException.ErrorCategory.RATE_LIMITED));
    }

    @Test
    void submitCodingSolutionProtectsHiddenTestsHandlesProviderOutageAndHonorsIdempotency() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        StudentLearningJdbcRepository repo = mock(StudentLearningJdbcRepository.class);
        AuditService audit = mock(AuditService.class);
        CodeExecutionProvider codeProvider = mock(CodeExecutionProvider.class);
        StudentLearningService service = new StudentLearningService(
                executorReturning(jdbc), repo, audit, new ObjectMapper());
        service.setCodeExecutionProvider(codeProvider);
        service.setAppJdbcTemplate(jdbc);

        UUID userId = UUID.randomUUID();
        UUID offeringId = UUID.randomUUID();
        UUID assessmentId = UUID.randomUUID();
        UUID chapterId = UUID.randomUUID();
        UUID problemId = UUID.randomUUID();
        UUID subId = UUID.randomUUID();
        UUID idempKey = UUID.randomUUID();
        UUID pubCaseId = UUID.randomUUID();
        UUID hidCaseId = UUID.randomUUID();
        Instant now = Instant.now();

        UUID versionId = UUID.randomUUID();
        UUID enrollmentId = UUID.randomUUID();
        when(repo.enqueueCodingSubmission(eq(jdbc), eq(offeringId), eq(assessmentId), eq("Main.java"), any(), eq(idempKey)))
                .thenReturn(subId);
        when(repo.findCodingSubmissionSummary(jdbc, subId)).thenReturn(Optional.of(
                new StudentLearningDtos.StudentCodingSubmissionSummaryResponse(
                        subId, assessmentId, problemId, offeringId, UUID.randomUUID(), enrollmentId,
                        "Main.java", "QUEUED", 0, false, null, now, null, null, "public class Main {}")));
        when(repo.mapPublicTestCaseResultsBySubmission(eq(jdbc), any())).thenReturn(java.util.Map.of());
        when(repo.findVisibleAssessment(jdbc, assessmentId, "CODING")).thenReturn(Optional.of(
                new StudentLearningJdbcRepository.AssessmentRow(
                        assessmentId, versionId, chapterId, "CODING", "Lab", "Solve", 70, true, true, problemId)));
        when(repo.findStudentOffering(jdbc, offeringId)).thenReturn(Optional.of(
                new StudentLearningDtos.StudentOfferingSummaryResponse(
                        offeringId, UUID.randomUUID(), "CSC2104", "OOP", "OOP Section A", "Fall 2026",
                        "ACTIVE", UUID.randomUUID(), versionId, 1, "PUBLISHED", enrollmentId,
                        "ACTIVE", now, null, null, 1, 1, null, true)));
        when(repo.findVisibleChapter(jdbc, versionId, chapterId, enrollmentId)).thenReturn(Optional.of(
                new StudentLearningJdbcRepository.ChapterRow(
                        chapterId, versionId, chapterId, 1, "Ch 1", "Summary", now, "INITIAL")));
        when(repo.isChapterUnlockedForStudent(any(), any())).thenReturn(true);
        when(repo.findCodingProblemWithPublicTestCases(jdbc, problemId)).thenReturn(Optional.of(
                new StudentLearningDtos.StudentCodingProblemResponse(
                        problemId, chapterId, "Lab", "Prompt", "class Main {}", 70, 2000, 256, List.of())));
        when(repo.listAllCodingTestCasesForProblem(jdbc, problemId)).thenReturn(List.of(
                new StudentLearningJdbcRepository.CodingTestCaseSpec(pubCaseId, 1, true, "pub-in", "pub-out", 40),
                new StudentLearningJdbcRepository.CodingTestCaseSpec(hidCaseId, 2, false, "SECRET_INPUT", "SECRET_EXPECTED", 60)));

        when(codeProvider.isEnabled()).thenReturn(true);
        when(codeProvider.runTests(any())).thenReturn(new CodeExecutionModels.TestSuiteRunResult(
                "COMPLETED",
                "",
                List.of(
                        new CodeExecutionModels.TestCaseVerdict(0, "Public Case 1", false, "ACCEPTED", true, "pub-out", "", 0, 0.05, 1024.0, false),
                        new CodeExecutionModels.TestCaseVerdict(1, "Hidden Case 2", true, "WRONG_ANSWER", false, "SECRET_ACTUAL_LEAK", "SECRET_STDERR", 0, 0.06, 1024.0, false)),
                false));

        when(repo.persistOnlineCompilerSubmissionResult(
                eq(jdbc), any(), any(), any(), any(Integer.class), any(Integer.class),
                any(Integer.class), any(Integer.class), any(Integer.class), any(Boolean.class),
                any(), any(), any(), any(), any())).thenReturn(true);

        var detail = service.submitCodingSolution(
                studentPrincipal(userId), mock(HttpSession.class), offeringId, assessmentId,
                new StudentLearningDtos.SubmitCodingRequest("Main.java", "public class Main {}", idempKey));

        assertThat(detail.status()).isEqualTo("FAILED");
        assertThat(detail.scorePercent()).isEqualTo(40);
        assertThat(detail.passed()).isFalse();
        // Only public case returned to student; hidden outputs never exposed
        assertThat(detail.publicTestCaseResults()).hasSize(1);
        assertThat(detail.publicTestCaseResults().get(0).actualOutputExcerpt()).isEqualTo("pub-out");

        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<StudentLearningJdbcRepository.CodingTestCaseResultInsert>> insertsCaptor =
                ArgumentCaptor.forClass(List.class);
        verify(repo).persistOnlineCompilerSubmissionResult(
                eq(jdbc), eq(subId), eq("FAILED"), eq(null),
                eq(1), eq(2), eq(40), eq(100), eq(40), eq(false),
                any(), any(), insertsCaptor.capture(), eq("COMPLETED"), eq(null));
        assertThat(insertsCaptor.getValue().get(1).actualOutputExcerpt()).isNull();
        assertThat(insertsCaptor.getValue().get(1).errorExcerpt()).isNull();

        // Duplicate idempotent submission when already graded (status != QUEUED) does NOT re-call provider
        when(repo.findCodingSubmissionSummary(jdbc, subId)).thenReturn(Optional.of(
                new StudentLearningDtos.StudentCodingSubmissionSummaryResponse(
                        subId, assessmentId, problemId, offeringId, UUID.randomUUID(), UUID.randomUUID(),
                        "Main.java", "FAILED", 40, false, null, now, now, now, "public class Main {}")));
        service.submitCodingSolution(
                studentPrincipal(userId), mock(HttpSession.class), offeringId, assessmentId,
                new StudentLearningDtos.SubmitCodingRequest("Main.java", "public class Main {}", idempKey));
        verify(codeProvider, times(1)).runTests(any());

        // Provider outage -> SYSTEM_ERROR (never COMPILATION_ERROR, never left QUEUED)
        UUID subId2 = UUID.randomUUID();
        UUID idempKey2 = UUID.randomUUID();
        when(repo.enqueueCodingSubmission(eq(jdbc), eq(offeringId), eq(assessmentId), eq("Main.java"), any(), eq(idempKey2)))
                .thenReturn(subId2);
        when(repo.findCodingSubmissionSummary(jdbc, subId2)).thenReturn(Optional.of(
                new StudentLearningDtos.StudentCodingSubmissionSummaryResponse(
                        subId2, assessmentId, problemId, offeringId, UUID.randomUUID(), UUID.randomUUID(),
                        "Main.java", "QUEUED", 0, false, null, now, null, null, "public class Main {}")));
        when(codeProvider.runTests(any())).thenThrow(
                new CodeExecutionException(CodeExecutionException.ErrorCategory.TRANSIENT_PROVIDER_ERROR, "Provider down"));

        var outageDetail = service.submitCodingSolution(
                studentPrincipal(userId), mock(HttpSession.class), offeringId, assessmentId,
                new StudentLearningDtos.SubmitCodingRequest("Main.java", "public class Main {}", idempKey2));
        assertThat(outageDetail.status()).isEqualTo("SYSTEM_ERROR");
        assertThat(outageDetail.compilerOutput()).contains("Java 25 execution service unavailable");

        // When DB function returns FALSE (e.g. submission was CANCELLED concurrently), reload DB state
        UUID subId3 = UUID.randomUUID();
        UUID idempKey3 = UUID.randomUUID();
        when(repo.enqueueCodingSubmission(eq(jdbc), eq(offeringId), eq(assessmentId), eq("Main.java"), any(), eq(idempKey3)))
                .thenReturn(subId3);
        when(repo.findCodingSubmissionSummary(jdbc, subId3))
                .thenReturn(Optional.of(new StudentLearningDtos.StudentCodingSubmissionSummaryResponse(
                        subId3, assessmentId, problemId, offeringId, UUID.randomUUID(), enrollmentId,
                        "Main.java", "QUEUED", 0, false, null, now, null, null, "public class Main {}")))
                .thenReturn(Optional.of(new StudentLearningDtos.StudentCodingSubmissionSummaryResponse(
                        subId3, assessmentId, problemId, offeringId, UUID.randomUUID(), enrollmentId,
                        "Main.java", "CANCELLED", 0, false, null, now, null, now, "public class Main {}")));
        doReturn(new CodeExecutionModels.TestSuiteRunResult(
                "COMPLETED", "", List.of(
                        new CodeExecutionModels.TestCaseVerdict(0, "Public Case 1", false, "ACCEPTED", true, "pub-out", "", 0, 0.05, 1024.0, false),
                        new CodeExecutionModels.TestCaseVerdict(1, "Hidden Case 2", true, "ACCEPTED", true, "", "", 0, 0.05, 1024.0, false)),
                false)).when(codeProvider).runTests(any());
        when(repo.persistOnlineCompilerSubmissionResult(
                eq(jdbc), eq(subId3), any(), any(), any(Integer.class), any(Integer.class),
                any(Integer.class), any(Integer.class), any(Integer.class), any(Boolean.class),
                any(), any(), any(), any(), any())).thenReturn(false);

        var cancelledDetail = service.submitCodingSolution(
                studentPrincipal(userId), mock(HttpSession.class), offeringId, assessmentId,
                new StudentLearningDtos.SubmitCodingRequest("Main.java", "public class Main {}", idempKey3));
        assertThat(cancelledDetail.status()).isEqualTo("CANCELLED");
    }

    @Test
    void getCodingSubmissionDetailEnforcesSubmissionOwnership() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        StudentLearningJdbcRepository repo = mock(StudentLearningJdbcRepository.class);
        StudentLearningService service = new StudentLearningService(
                executorReturning(jdbc), repo, mock(AuditService.class), new ObjectMapper());

        UUID otherSubmissionId = UUID.randomUUID();
        when(repo.findCodingSubmissionSummary(jdbc, otherSubmissionId)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.getCodingSubmissionDetail(
                studentPrincipal(UUID.randomUUID()), mock(HttpSession.class), otherSubmissionId))
                .isInstanceOf(AccessDeniedException.class);
    }

    @Test
    void adminCodingValidationUsesOnlineCompilerWhenEnabled() {
        AiCourseStudioJdbcRepository aiRepo = mock(AiCourseStudioJdbcRepository.class);
        AuditService audit = mock(AuditService.class);
        CodeExecutionProvider codeProvider = mock(CodeExecutionProvider.class);
        AdminCodingValidationService valService = new AdminCodingValidationService(aiRepo, audit);
        valService.setCodeExecutionProvider(codeProvider);

        UUID problemId = UUID.randomUUID();
        UUID adminId = UUID.randomUUID();
        String starter = "public class Main { public static void main(String[] a) {} }";
        String ref = "public class Main { public static void main(String[] a) { System.out.println(5); } }";
        var snap = new AiCourseStudioJdbcRepository.ValidationProblemSnapshot(
                problemId, UUID.randomUUID(), "DRAFT", starter, ref, "UNVALIDATED", null,
                null, null, null, null, 1L, 1L);

        when(aiRepo.findValidationSnapshot(problemId)).thenReturn(Optional.of(snap));
        when(aiRepo.listCodingTestCases(problemId)).thenReturn(List.of(
                new AiCourseStudioDtos.ReviewStudioCodingCaseDto(UUID.randomUUID(), problemId, 1, true, "", "5", 50, Instant.now()),
                new AiCourseStudioDtos.ReviewStudioCodingCaseDto(UUID.randomUUID(), problemId, 2, false, "", "5", 50, Instant.now())));
        when(codeProvider.isEnabled()).thenReturn(true);
        when(codeProvider.runSync(any())).thenReturn(new CodeExecutionModels.CodeRunResult(
                "SUCCESS", "", "", 0, null, 0.05, 0.1, 1024.0, false, false, false));
        when(codeProvider.runTests(any())).thenReturn(new CodeExecutionModels.TestSuiteRunResult(
                "COMPLETED", "", List.of(
                        new CodeExecutionModels.TestCaseVerdict(0, "Public Case 1", false, "ACCEPTED", true, "5", "", 0, 0.05, 1024.0, false),
                        new CodeExecutionModels.TestCaseVerdict(1, "Hidden Case 2", true, "ACCEPTED", true, "5", "", 0, 0.05, 1024.0, false)),
                false));

        valService.enqueueValidation(problemId, adminId, "127.0.0.1");

        verify(aiRepo).updateCodingProblemValidationOutcome(eq(problemId), eq("VALID"), any());
        verify(aiRepo, never()).enqueueAdminValidationRun(any(), any(), any(), any());
    }
}
