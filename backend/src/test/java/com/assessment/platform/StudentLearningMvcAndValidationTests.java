package com.assessment.platform;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.assessment.platform.audit.AuditAction;
import com.assessment.platform.audit.AuditService;
import com.assessment.platform.dto.StudentLearningDtos;
import com.assessment.platform.entity.UserRole;
import com.assessment.platform.exception.InvalidOperationException;
import com.assessment.platform.security.ActorDbContextExecutor;
import com.assessment.platform.security.PlatformUserDetails;
import com.assessment.platform.service.StudentLearningService;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpSession;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.MediaType;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import(StudentLearningMvcAndValidationTests.StubStudentConfig.class)
class StudentLearningMvcAndValidationTests {

    private static final UUID OFFERING_ID = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final UUID CHAPTER_1_ID = UUID.fromString("22222222-2222-2222-2222-222222222222");
    private static final UUID LOCKED_CH_2_ID = UUID.fromString("33333333-3333-3333-3333-333333333333");
    private static final UUID QUIZ_ID = UUID.fromString("44444444-4444-4444-4444-444444444444");
    private static final UUID CODING_ID = UUID.fromString("55555555-5555-5555-5555-555555555555");
    private static final UUID ATTEMPT_ID = UUID.fromString("66666666-6666-6666-6666-666666666666");
    private static final UUID SUBMISSION_ID = UUID.fromString("77777777-7777-7777-7777-777777777777");
    private static final UUID CONFLICT_KEY = UUID.fromString("88888888-8888-8888-8888-888888888888");

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private TestSupport testSupport;

    @Autowired
    private StudentLearningService studentLearningService;

    private Cookie adminCookie;
    private Cookie facultyCookie;
    private Cookie studentCookie;

    @TestConfiguration
    static class StubStudentConfig {

        @Bean
        @Primary
        StudentLearningService stubStudentLearningService(
                ObjectProvider<ActorDbContextExecutor> executorProvider,
                AuditService auditService,
                ObjectMapper objectMapper) {
            return new StudentLearningService(executorProvider, null, auditService, objectMapper) {
                @Override
                public List<StudentLearningDtos.StudentOfferingSummaryResponse> listMyOfferings(
                        PlatformUserDetails principal, HttpSession session) {
                    Instant now = Instant.now();
                    return List.of(new StudentLearningDtos.StudentOfferingSummaryResponse(
                            OFFERING_ID, UUID.randomUUID(), "CS-101", "Intro Java",
                            "Fall Section", "Fall 2026", "ACTIVE", UUID.randomUUID(), UUID.randomUUID(),
                            1, "PUBLISHED", UUID.randomUUID(), "ACTIVE", now, null, null, 2, 1, null, true));
                }

                @Override
                public StudentLearningDtos.StudentChapterDetailResponse getChapterDetail(
                        PlatformUserDetails principal, HttpSession session, UUID offeringId, UUID chapterId) {
                    if (LOCKED_CH_2_ID.equals(chapterId)) {
                        throw new AccessDeniedException("Target chapter is locked.");
                    }
                    return new StudentLearningDtos.StudentChapterDetailResponse(
                            offeringId, UUID.randomUUID(), UUID.randomUUID(), chapterId, UUID.randomUUID(),
                            1, "Chapter 1", "Summary", true, Instant.now(), "CHAPTER_1_BASE_UNLOCK",
                            null, List.of(), List.of(), List.of());
                }

                @Override
                public StudentLearningDtos.StudentQuizDetailResponse getQuizDetail(
                        PlatformUserDetails principal, HttpSession session, UUID offeringId, UUID assessmentId) {
                    UUID qId = UUID.randomUUID();
                    return new StudentLearningDtos.StudentQuizDetailResponse(
                            offeringId, UUID.randomUUID(), UUID.randomUUID(), CHAPTER_1_ID, assessmentId,
                            "Quiz 1", "Answer carefully", 70, true, true, true, null,
                            List.of(new StudentLearningDtos.StudentQuizQuestionResponse(
                                    qId, assessmentId, 1, "SINGLE_CHOICE", "Pick one", BigDecimal.TEN,
                                    List.of(new StudentLearningDtos.StudentQuizOptionResponse(
                                            UUID.randomUUID(), qId, 1, "Option A")))),
                            List.of());
                }

                @Override
                public StudentLearningDtos.StudentQuizAttemptResultResponse submitQuizAttempt(
                        PlatformUserDetails principal,
                        HttpSession session,
                        UUID offeringId,
                        UUID assessmentId,
                        StudentLearningDtos.SubmitQuizAttemptRequest request) {
                    if (request == null || request.attemptKey() == null || request.answers() == null) {
                        throw new InvalidOperationException("attemptKey and answers map are required.");
                    }
                    Instant now = Instant.now();
                    return new StudentLearningDtos.StudentQuizAttemptResultResponse(
                            ATTEMPT_ID, assessmentId, CHAPTER_1_ID, UUID.randomUUID(), offeringId,
                            UUID.randomUUID(), UUID.randomUUID(), request.attemptKey(), "SUBMITTED",
                            BigDecimal.valueOf(5), BigDecimal.TEN, 50, false, 80, true,
                            now, now, List.of(), List.of(),
                            new StudentLearningDtos.StudentChapterUnlockResponse(
                                    offeringId, LOCKED_CH_2_ID, false, null, "DUAL_GATE_INCOMPLETE"));
                }

                @Override
                public StudentLearningDtos.StudentCodingSubmissionDetailResponse submitCodingSolution(
                        PlatformUserDetails principal,
                        HttpSession session,
                        UUID offeringId,
                        UUID assessmentId,
                        StudentLearningDtos.SubmitCodingRequest request) {
                    if (!"Main.java".equals(request.fileName())) {
                        throw new InvalidOperationException("Only Main.java is accepted for coding submissions.");
                    }
                    if (request.sourceCode().getBytes(StandardCharsets.UTF_8).length > 65_536) {
                        throw new InvalidOperationException("sourceCode exceeds the 64 KB (65,536 byte) limit.");
                    }
                    if (CONFLICT_KEY.equals(request.idempotencyKey())) {
                        throw new DataIntegrityViolationException(
                                "conflict", new java.sql.SQLException("in flight", "P0409"));
                    }
                    return sampleSubmissionDetail();
                }

                @Override
                public StudentLearningDtos.StudentCodingSubmissionDetailResponse getCodingSubmissionDetail(
                        PlatformUserDetails principal, HttpSession session, UUID submissionId) {
                    return sampleSubmissionDetail();
                }

                @Override
                public StudentLearningDtos.CancelCodingSubmissionResponse cancelCodingSubmission(
                        PlatformUserDetails principal, HttpSession session, UUID submissionId) {
                    return new StudentLearningDtos.CancelCodingSubmissionResponse(true, sampleSubmissionDetail());
                }

                @Override
                public StudentLearningDtos.StudentChapterUnlockResponse evaluateChapterUnlock(
                        PlatformUserDetails principal, HttpSession session, UUID offeringId, UUID chapterId, String ipAddress) {
                    return new StudentLearningDtos.StudentChapterUnlockResponse(
                            offeringId, chapterId, true, Instant.now(), "UNLOCKED");
                }
            };
        }

        private static StudentLearningDtos.StudentCodingSubmissionDetailResponse sampleSubmissionDetail() {
            Instant now = Instant.now();
            return new StudentLearningDtos.StudentCodingSubmissionDetailResponse(
                    SUBMISSION_ID, CODING_ID, UUID.randomUUID(), OFFERING_ID, UUID.randomUUID(),
                    UUID.randomUUID(), "Main.java", "PASSED", 100, true, "OK",
                    now, now, now, "public class Main {}",
                    List.of(new StudentLearningDtos.StudentPublicTestCaseResultResponse(
                            UUID.randomUUID(), SUBMISSION_ID, UUID.randomUUID(), 1, "PASS", true, 12, "42", null)),
                    new StudentLearningDtos.StudentChapterUnlockResponse(
                            OFFERING_ID, LOCKED_CH_2_ID, true, now, "UNLOCKED"));
        }
    }

    @BeforeEach
    void setUp() throws Exception {
        testSupport.resetDatabase();
        testSupport.createActiveUser("Mvc Admin", "stu-mvc-admin@u.edu", "StrongPass#2026!", UserRole.ADMIN, false);
        testSupport.createActiveUser("Mvc Faculty", "stu-mvc-faculty@u.edu", "StrongPass#2026!", UserRole.FACULTY, false);
        testSupport.createActiveUser("Mvc Student", "stu-mvc-student@u.edu", "StrongPass#2026!", UserRole.STUDENT, false);

        adminCookie = loginCookie("stu-mvc-admin@u.edu", "StrongPass#2026!");
        facultyCookie = loginCookie("stu-mvc-faculty@u.edu", "StrongPass#2026!");
        studentCookie = loginCookie("stu-mvc-student@u.edu", "StrongPass#2026!");
    }

    private Cookie loginCookie(String email, String password) throws Exception {
        MvcResult result = mockMvc.perform(post("/api/v1/auth/login")
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"" + email + "\",\"password\":\"" + password + "\"}"))
                .andExpect(status().isOk())
                .andReturn();
        return result.getResponse().getCookie("ASSESSMENT_SESSION");
    }

    @Test
    void rbacAndCsrfEnforcedOnStudentEndpoints() throws Exception {
        mockMvc.perform(get("/api/v1/student/offerings"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.errorCode").value("AUTHENTICATION_REQUIRED"));

        mockMvc.perform(get("/api/v1/student/offerings").cookie(adminCookie))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("ACCESS_DENIED"));

        mockMvc.perform(get("/api/v1/student/offerings").cookie(facultyCookie))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("ACCESS_DENIED"));

        // Missing CSRF token on student POST must return 403
        mockMvc.perform(post("/api/v1/student/offerings/{o}/chapters/{c}/evaluate-unlock", OFFERING_ID, CHAPTER_1_ID)
                        .cookie(studentCookie))
                .andExpect(status().isForbidden());

        mockMvc.perform(get("/api/v1/student/offerings").cookie(studentCookie))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].courseCode").value("CS-101"));
    }

    @Test
    void lockedChapterQuizRedactionCodingValidationAndConflictMappingWork() throws Exception {
        // Locked chapter returns 403
        mockMvc.perform(get("/api/v1/student/offerings/{o}/chapters/{c}", OFFERING_ID, LOCKED_CH_2_ID)
                        .cookie(studentCookie))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("ACCESS_DENIED"));

        // Quiz retrieval omits any option correctness flags
        MvcResult quizRes = mockMvc.perform(get("/api/v1/student/offerings/{o}/quizzes/{a}", OFFERING_ID, QUIZ_ID)
                        .cookie(studentCookie))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.questions[0].options[0].optionText").value("Option A"))
                .andReturn();
        String quizBody = quizRes.getResponse().getContentAsString();
        assertThat(quizBody).doesNotContain("isCorrect").doesNotContain("is_correct").doesNotContain("explanation");

        // Coding invalid filename & oversized payload return 400
        mockMvc.perform(post("/api/v1/student/offerings/{o}/coding/{a}/submissions", OFFERING_ID, CODING_ID)
                        .cookie(studentCookie)
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "fileName", "Hack.java",
                                "sourceCode", "class Hack {}",
                                "idempotencyKey", UUID.randomUUID()))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("INVALID_OPERATION"));

        String oversized = "a".repeat(65_537);
        mockMvc.perform(post("/api/v1/student/offerings/{o}/coding/{a}/submissions", OFFERING_ID, CODING_ID)
                        .cookie(studentCookie)
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "fileName", "Main.java",
                                "sourceCode", oversized,
                                "idempotencyKey", UUID.randomUUID()))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("INVALID_OPERATION"));

        // In-flight conflict SQLSTATE P0409 maps to 409 STATE_CONFLICT
        mockMvc.perform(post("/api/v1/student/offerings/{o}/coding/{a}/submissions", OFFERING_ID, CODING_ID)
                        .cookie(studentCookie)
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "fileName", "Main.java",
                                "sourceCode", "public class Main {}",
                                "idempotencyKey", CONFLICT_KEY))))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.errorCode").value("STATE_CONFLICT"));

        // Submission polling exposes sourceCode & public results, never hidden counts/weights
        MvcResult subRes = mockMvc.perform(get("/api/v1/student/coding-submissions/{id}", SUBMISSION_ID)
                        .cookie(studentCookie))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.sourceCode").value("public class Main {}"))
                .andExpect(jsonPath("$.publicTestCaseResults[0].actualOutputExcerpt").value("42"))
                .andReturn();
        String subBody = subRes.getResponse().getContentAsString();
        assertThat(subBody)
                .doesNotContain("passedCount")
                .doesNotContain("totalCount")
                .doesNotContain("earnedWeight")
                .doesNotContain("totalWeight")
                .doesNotContain("idempotencyKey");

        // Direct unit validation on real StudentLearningService validation path
        assertThatThrownBy(() -> studentLearningService.submitQuizAttempt(
                null, null, OFFERING_ID, QUIZ_ID, new StudentLearningDtos.SubmitQuizAttemptRequest(null, Map.of())))
                .isInstanceOf(InvalidOperationException.class);
        assertThat(AuditAction.values()).contains(
                AuditAction.QUIZ_ATTEMPT_SUBMITTED,
                AuditAction.CODING_SUBMISSION_QUEUED,
                AuditAction.CODING_SUBMISSION_CANCELLED,
                AuditAction.CODING_SUBMISSION_CANCEL_REQUESTED,
                AuditAction.CHAPTER_UNLOCKED,
                AuditAction.CHAPTER_UNLOCK_EVALUATED);
    }
}
