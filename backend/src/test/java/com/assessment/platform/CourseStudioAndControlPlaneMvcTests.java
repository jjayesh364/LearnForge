package com.assessment.platform;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.assessment.platform.audit.AuditService;
import com.assessment.platform.dto.ControlPlaneDtos;
import com.assessment.platform.dto.CourseStudioDtos;
import com.assessment.platform.entity.UserRole;
import com.assessment.platform.exception.InvalidOperationException;
import com.assessment.platform.exception.ResourceConflictException;
import com.assessment.platform.security.ActorDbContextExecutor;
import com.assessment.platform.security.PlatformUserDetails;
import com.assessment.platform.service.AdminCourseService;
import com.assessment.platform.service.FacultyAiReviewService;
import com.assessment.platform.service.FacultyOfferingService;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpSession;
import java.time.Instant;
import java.util.List;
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
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.MediaType;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import(CourseStudioAndControlPlaneMvcTests.StubServicesConfig.class)
class CourseStudioAndControlPlaneMvcTests {

    private static final UUID SAMPLE_OFFERING_ID = UUID.fromString("33333333-3333-3333-3333-333333333333");
    private static final UUID SAMPLE_STUDENT_ID = UUID.fromString("88888888-8888-8888-8888-888888888888");

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private TestSupport testSupport;

    private Cookie adminCookie;
    private Cookie facultyCookie;
    private Cookie studentCookie;

    @TestConfiguration
    static class StubServicesConfig {

        @Bean
        @Primary
        AdminCourseService stubAdminCourseService(AuditService auditService) {
            return new AdminCourseService(null, auditService) {
                @Override
                public CourseStudioDtos.CourseSummaryResponse createCourse(
                        CourseStudioDtos.CreateCourseRequest request,
                        UUID adminUserId,
                        String ipAddress) {
                    if ("CS-DUP".equalsIgnoreCase(request.code())) {
                        throw new DuplicateKeyException("duplicate key value violates unique constraint");
                    }
                    Instant now = Instant.now();
                    return new CourseStudioDtos.CourseSummaryResponse(
                            UUID.randomUUID(), request.code(), request.title(), request.description(),
                            adminUserId, "MANUAL", "ACTIVE", now, now, 0, null, null);
                }
            };
        }

        @Bean
        @Primary
        FacultyOfferingService stubFacultyOfferingService(
                ObjectProvider<ActorDbContextExecutor> executorProvider,
                AuditService auditService) {
            return new FacultyOfferingService(executorProvider, null, auditService) {
                @Override
                public CourseStudioDtos.ChapterResponse createPermittedDraftChapter(
                        PlatformUserDetails principal,
                        HttpSession session,
                        UUID versionId,
                        CourseStudioDtos.CreateChapterRequest request,
                        String ipAddress) {
                    throw new AccessDeniedException("RLS denied draft chapter insert");
                }

                @Override
                public ControlPlaneDtos.OfferingProgressResponse getOfferingProgress(
                        PlatformUserDetails principal,
                        HttpSession session,
                        UUID offeringId) {
                    Instant now = Instant.now();
                    ControlPlaneDtos.OfferingResponse offering = new ControlPlaneDtos.OfferingResponse(
                            SAMPLE_OFFERING_ID, UUID.randomUUID(), "CS-301", "Algorithms",
                            UUID.randomUUID(), UUID.randomUUID(), 1, "Section A", "Fall 2026",
                            principal.getUserId(), "FACULTY", "ACTIVE", now, now);
                    ControlPlaneDtos.EnrollmentResponse enrollment = new ControlPlaneDtos.EnrollmentResponse(
                            UUID.randomUUID(), SAMPLE_OFFERING_ID, offering.courseId(), SAMPLE_STUDENT_ID,
                            "ACTIVE", now, null, null, true, 0);
                    return new ControlPlaneDtos.OfferingProgressResponse(
                            offering, List.of(enrollment), List.of(), List.of(), List.of());
                }
            };
        }

        @Bean
        @Primary
        FacultyAiReviewService stubFacultyAiReviewService(
                ObjectProvider<ActorDbContextExecutor> executorProvider,
                AuditService auditService,
                ObjectMapper objectMapper) {
            return new FacultyAiReviewService(executorProvider, null, auditService, objectMapper) {
                private final Instant currentUpdatedAt = Instant.parse("2026-12-01T10:00:00Z");

                @Override
                public List<CourseStudioDtos.FacultyAiJobSummaryResponse> listAiJobsByVersion(
                        PlatformUserDetails principal, HttpSession session, UUID versionId) {
                    return List.of(new CourseStudioDtos.FacultyAiJobSummaryResponse(
                            UUID.randomUUID(), versionId, UUID.randomUUID(), "MOCK_DETERMINISTIC",
                            "PPTX_UPLOAD", "slides.pptx", "[PPTX] Syllabus", "a".repeat(64),
                            "GENERATED_PENDING_REVIEW", currentUpdatedAt, currentUpdatedAt, 1, 1, List.of()));
                }

                @Override
                public CourseStudioDtos.AiProposalResponse reviewProposal(
                        PlatformUserDetails principal,
                        HttpSession session,
                        UUID proposalId,
                        CourseStudioDtos.FacultyAiReviewRequest request,
                        String ipAddress) {
                    if (!List.of("FACULTY_ACCEPTED", "FACULTY_EDITED", "FACULTY_REJECTED").contains(request.decision())) {
                        throw new InvalidOperationException("Unsupported Faculty review decision.");
                    }
                    if (!currentUpdatedAt.equals(request.expectedUpdatedAt())) {
                        throw new ResourceConflictException("AI proposal was modified concurrently; refresh and retry.");
                    }
                    if ("FACULTY_EDITED".equals(request.decision())
                            && (request.editedPayloadJson() == null || request.editedPayloadJson().contains("INVALID"))) {
                        throw new InvalidOperationException("Invalid edited proposal payload.");
                    }
                    return new CourseStudioDtos.AiProposalResponse(
                            proposalId, UUID.randomUUID(), "CHAPTER_OUTLINE", 1,
                            "{\"title\":\"Orig\"}", request.editedPayloadJson(), "slide:1;",
                            request.decision(), null, currentUpdatedAt, Instant.now());
                }

                @Override
                public CourseStudioDtos.RequestAiRegenerationResponse requestRegeneration(
                        PlatformUserDetails principal,
                        HttpSession session,
                        UUID jobId,
                        CourseStudioDtos.RequestAiRegenerationRequest request,
                        String ipAddress) {
                    return new CourseStudioDtos.RequestAiRegenerationResponse(
                            jobId, UUID.randomUUID(), request.targetProposalId(),
                            principal.getUserId(), "FACULTY", request.reason(), Instant.now());
                }
            };
        }
    }

    @BeforeEach
    void setUp() throws Exception {
        testSupport.resetDatabase();
        testSupport.createActiveUser("Mvc Admin", "mvc-admin@u.edu", "StrongPass#2026!", UserRole.ADMIN, false);
        testSupport.createActiveUser("Mvc Faculty", "mvc-faculty@u.edu", "StrongPass#2026!", UserRole.FACULTY, false);
        testSupport.createActiveUser("Mvc Student", "mvc-student@u.edu", "StrongPass#2026!", UserRole.STUDENT, false);

        adminCookie = loginCookie("mvc-admin@u.edu", "StrongPass#2026!");
        facultyCookie = loginCookie("mvc-faculty@u.edu", "StrongPass#2026!");
        studentCookie = loginCookie("mvc-student@u.edu", "StrongPass#2026!");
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
    void unauthenticatedRequestsAreRejected() throws Exception {
        mockMvc.perform(get("/api/v1/admin/courses"))
                .andExpect(status().isUnauthorized());

        mockMvc.perform(get("/api/v1/faculty/offerings"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void studentCannotAccessAdminOrFacultyControlPlaneEndpoints() throws Exception {
        mockMvc.perform(get("/api/v1/admin/courses").cookie(studentCookie))
                .andExpect(status().isForbidden());

        mockMvc.perform(get("/api/v1/admin/offerings").cookie(studentCookie))
                .andExpect(status().isForbidden());

        mockMvc.perform(get("/api/v1/faculty/courses").cookie(studentCookie))
                .andExpect(status().isForbidden());

        mockMvc.perform(get("/api/v1/faculty/offerings").cookie(studentCookie))
                .andExpect(status().isForbidden());
    }

    @Test
    void facultyCannotCallAdminStudioOrOfferingEndpoints() throws Exception {
        mockMvc.perform(get("/api/v1/admin/courses").cookie(facultyCookie))
                .andExpect(status().isForbidden());

        mockMvc.perform(post("/api/v1/admin/courses")
                        .cookie(facultyCookie)
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":\"CS101\",\"title\":\"Intro\"}"))
                .andExpect(status().isForbidden());
    }

    @Test
    void mutatingEndpointsEnforceCsrfToken() throws Exception {
        mockMvc.perform(post("/api/v1/admin/courses")
                        .cookie(adminCookie)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":\"CS101\",\"title\":\"Intro\"}"))
                .andExpect(status().isForbidden());

        mockMvc.perform(post("/api/v1/faculty/offerings")
                        .cookie(facultyCookie)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"courseVersionId\":\"" + UUID.randomUUID() + "\",\"title\":\"Sec A\",\"academicTerm\":\"Fall\"}"))
                .andExpect(status().isForbidden());
    }

    @Test
    void validationErrorsReturn400OnInvalidCourseOrAssessmentPayloads() throws Exception {
        mockMvc.perform(post("/api/v1/admin/courses")
                        .cookie(adminCookie)
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":\"   \",\"title\":\"\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("VALIDATION_ERROR"));

        mockMvc.perform(post("/api/v1/admin/chapters/{ch}/assessments", UUID.randomUUID())
                        .cookie(adminCookie)
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"assessmentType\":\"QUIZ\",\"title\":\"Ch1 Quiz\",\"passingScorePercent\":0}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("VALIDATION_ERROR"));
    }

    @Test
    void conflictAndRlsDenialsTranslateToCleanHttpErrors() throws Exception {
        mockMvc.perform(post("/api/v1/admin/courses")
                        .cookie(adminCookie)
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":\"CS-DUP\",\"title\":\"Intro\"}"))
                .andExpect(status().isConflict());

        mockMvc.perform(post("/api/v1/faculty/versions/{id}/chapters", UUID.randomUUID())
                        .cookie(facultyCookie)
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"Ch 1\"}"))
                .andExpect(status().isForbidden());
    }

    @Test
    void facultyProgressMonitoringReturnsStudentUuidOnlyWithoutUserDirectoryPii() throws Exception {
        mockMvc.perform(get("/api/v1/faculty/offerings/{id}/progress", SAMPLE_OFFERING_ID)
                        .cookie(facultyCookie))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.enrollments[0].studentUserId").value(SAMPLE_STUDENT_ID.toString()))
                .andExpect(jsonPath("$.enrollments[0].email").doesNotExist())
                .andExpect(jsonPath("$.enrollments[0].studentName").doesNotExist());
    }

    @Test
    void facultyAiReviewMvcEnforcesRbacCsrfValidationAndOptimisticConcurrency() throws Exception {
        UUID verId = UUID.randomUUID();
        UUID jobId = UUID.randomUUID();
        UUID propId = UUID.randomUUID();
        String expectedTs = "2026-12-01T10:00:00Z";

        // Auth & RBAC isolation
        mockMvc.perform(get("/api/v1/faculty/versions/{vid}/ai-jobs", verId))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/v1/faculty/versions/{vid}/ai-jobs", verId).cookie(studentCookie))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/v1/faculty/versions/{vid}/ai-jobs", verId).cookie(adminCookie))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/v1/admin/ai-proposals/{pid}/history", propId).cookie(facultyCookie))
                .andExpect(status().isForbidden());

        // CSRF required on mutating Faculty AI review endpoints
        mockMvc.perform(post("/api/v1/faculty/ai-proposals/{pid}/review", propId)
                        .cookie(facultyCookie)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"decision\":\"FACULTY_ACCEPTED\",\"expectedUpdatedAt\":\"" + expectedTs + "\"}"))
                .andExpect(status().isForbidden());
        mockMvc.perform(post("/api/v1/faculty/ai-jobs/{jid}/request-regeneration", jobId)
                        .cookie(facultyCookie)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"Needs more edge cases\"}"))
                .andExpect(status().isForbidden());

        // Missing concurrency token or blank regeneration reason -> 400 VALIDATION_ERROR
        mockMvc.perform(post("/api/v1/faculty/ai-proposals/{pid}/review", propId)
                        .cookie(facultyCookie).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"decision\":\"FACULTY_ACCEPTED\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("VALIDATION_ERROR"));
        mockMvc.perform(post("/api/v1/faculty/ai-jobs/{jid}/request-regeneration", jobId)
                        .cookie(facultyCookie).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"   \"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("VALIDATION_ERROR"));

        // Invalid edited JSON rejected 400
        mockMvc.perform(post("/api/v1/faculty/ai-proposals/{pid}/review", propId)
                        .cookie(facultyCookie).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"decision\":\"FACULTY_EDITED\",\"editedPayloadJson\":\"INVALID\",\"expectedUpdatedAt\":\"" + expectedTs + "\"}"))
                .andExpect(status().isBadRequest());

        // Stale concurrency token -> 409 STATE_CONFLICT
        mockMvc.perform(post("/api/v1/faculty/ai-proposals/{pid}/review", propId)
                        .cookie(facultyCookie).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"decision\":\"FACULTY_ACCEPTED\",\"expectedUpdatedAt\":\"2026-12-01T09:00:00Z\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.errorCode").value("STATE_CONFLICT"));

        // All 3 Faculty staging decisions succeed with appliedEntityId=null
        for (String decision : List.of("FACULTY_ACCEPTED", "FACULTY_EDITED", "FACULTY_REJECTED")) {
            String editedPart = "FACULTY_EDITED".equals(decision) ? ",\"editedPayloadJson\":\"{\\\"title\\\":\\\"Ok\\\"}\"" : "";
            mockMvc.perform(post("/api/v1/faculty/ai-proposals/{pid}/review", propId)
                            .cookie(facultyCookie).with(csrf())
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"decision\":\"" + decision + "\"" + editedPart + ",\"expectedUpdatedAt\":\"" + expectedTs + "\"}"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.reviewStatus").value(decision))
                    .andExpect(jsonPath("$.appliedEntityId").doesNotExist());
        }

        // Regeneration request succeeds 201 Created without calling AiProvider
        mockMvc.perform(post("/api/v1/faculty/ai-jobs/{jid}/request-regeneration", jobId)
                        .cookie(facultyCookie).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"Slide 2 examples need harder test cases\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.requestedByRole").value("FACULTY"));
    }
}
