package com.assessment.platform;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.assessment.platform.ai.AiProposalDtos;
import com.assessment.platform.ai.AiProposalValidator;
import com.assessment.platform.ai.AiProviderException;
import com.assessment.platform.ai.AiProviderProperties;
import com.assessment.platform.ai.GeminiAiProvider;
import com.assessment.platform.ai.MockDeterministicAiProvider;
import com.assessment.platform.ai.extract.DocxSyllabusExtractor;
import com.assessment.platform.ai.extract.ExtractedSyllabusDocument;
import com.assessment.platform.ai.extract.PdfSyllabusExtractor;
import com.assessment.platform.ai.extract.PlainTextSyllabusExtractor;
import com.assessment.platform.ai.extract.PowerPointSyllabusExtractor;
import com.assessment.platform.ai.extract.SyllabusDocumentExtractionService;
import com.assessment.platform.ai.extract.SyllabusDocumentProperties;
import com.assessment.platform.ai.extract.TextFileSyllabusExtractor;
import com.assessment.platform.audit.AuditAction;
import com.assessment.platform.audit.AuditService;
import com.assessment.platform.dto.AiCourseStudioDtos;
import com.assessment.platform.dto.CourseStudioDtos;
import com.assessment.platform.entity.UserRole;
import com.assessment.platform.exception.InvalidOperationException;
import com.assessment.platform.exception.ResourceConflictException;
import com.assessment.platform.exception.ResourceNotFoundException;
import com.assessment.platform.repository.AdminAssessmentJdbcRepository;
import com.assessment.platform.repository.AdminCourseJdbcRepository;
import com.assessment.platform.repository.AdminCurriculumJdbcRepository;
import com.assessment.platform.repository.AiCourseStudioJdbcRepository;
import com.assessment.platform.service.AdminCodingValidationService;
import com.assessment.platform.service.AdminReviewStudioService;
import com.assessment.platform.service.AiCourseGenerationService;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import jakarta.servlet.http.Cookie;
import java.io.ByteArrayOutputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.AbstractExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.apache.poi.xslf.usermodel.XMLSlideShow;
import org.apache.poi.xslf.usermodel.XSLFSlide;
import org.apache.poi.xslf.usermodel.XSLFTextBox;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.apache.poi.xwpf.usermodel.XWPFParagraph;
import org.apache.poi.xwpf.usermodel.XWPFTable;
import org.apache.poi.xwpf.usermodel.XWPFTableRow;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.mockito.ArgumentCaptor;
import org.mockito.Mockito;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockMultipartHttpServletRequestBuilder;
import org.springframework.web.multipart.MultipartFile;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import(AiCourseStudioExtractionAndGenerationTests.StubAiStudioServicesConfig.class)
class AiCourseStudioExtractionAndGenerationTests {

    private static final String MIME_DOCX =
            "application/vnd.openxmlformats-officedocument.wordprocessingml.document";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private TestSupport testSupport;

    @Autowired
    private SyllabusDocumentProperties configuredUploadProperties;

    @Autowired
    private AiProviderProperties configuredAiProperties;

    @Value("${spring.servlet.multipart.max-file-size}")
    private String configuredMultipartMaxFileSize;

    @Value("${spring.servlet.multipart.max-request-size}")
    private String configuredMultipartMaxRequestSize;

    private final ObjectMapper objectMapper = new ObjectMapper();

    @TestConfiguration
    static class StubAiStudioServicesConfig {

        @Bean
        @Primary
        AiCourseGenerationService stubAiCourseGenerationService(AuditService auditService) {
            return new AiCourseGenerationService(
                    null, null, null, null, null, null,
                    new SyllabusDocumentProperties(),
                    new MockDeterministicAiProvider(),
                    null,
                    auditService,
                    new org.springframework.transaction.support.ResourceTransactionManager() {
                        @Override public Object getResourceFactory() { return this; }
                        @Override public org.springframework.transaction.TransactionStatus getTransaction(org.springframework.transaction.TransactionDefinition def) {
                            return new org.springframework.transaction.support.SimpleTransactionStatus();
                        }
                        @Override public void commit(org.springframework.transaction.TransactionStatus s) {}
                        @Override public void rollback(org.springframework.transaction.TransactionStatus s) {}
                    }) {
                @Override
                public AiCourseStudioDtos.AiCourseGenerationStatusResponse startFullCourseGeneration(
                        UUID courseId,
                        MultipartFile syllabusFile,
                        List<MultipartFile> studyMaterialFiles,
                        boolean useUploadedDocuments,
                        boolean useOnlineMaterials,
                        String courseLanguage,
                        String difficultyLevel,
                        String programmingLanguage,
                        UUID adminUserId,
                        String ipAddress) {
                    Instant now = Instant.now();
                    return new AiCourseStudioDtos.AiCourseGenerationStatusResponse(
                            UUID.fromString("aaaaaaaa-1111-1111-1111-111111111111"),
                            courseId,
                            UUID.fromString("bbbbbbbb-2222-2222-2222-222222222222"),
                            "FULL_COURSE_DRAFT",
                            null,
                            "RUNNING",
                            "DESIGNING_CHAPTERS",
                            "Designing chapters for " + syllabusFile.getOriginalFilename(),
                            3,
                            0,
                            courseLanguage,
                            difficultyLevel,
                            programmingLanguage,
                            useUploadedDocuments,
                            useOnlineMaterials,
                            "MOCK_DETERMINISTIC",
                            null,
                            null,
                            useOnlineMaterials ? "Official links require Admin review" : null,
                            List.of(),
                            now,
                            now,
                            null);
                }

                @Override
                public AiCourseStudioDtos.AiCourseGenerationStatusResponse retryFailedJob(
                        UUID jobId, UUID adminUserId, String ipAddress) {
                    if (UUID.fromString("bbbbbbbb-1111-1111-1111-111111111111").equals(jobId)) {
                        throw new ResourceConflictException(
                                "Only FAILED course generation jobs can be retried (current status is RUNNING).");
                    }
                    if (UUID.fromString("cccccccc-1111-1111-1111-111111111111").equals(jobId)) {
                        throw new ResourceNotFoundException("AI generation job not found.");
                    }
                    Instant now = Instant.now();
                    return new AiCourseStudioDtos.AiCourseGenerationStatusResponse(
                            jobId,
                            UUID.randomUUID(),
                            UUID.randomUUID(),
                            "FULL_COURSE_DRAFT",
                            null,
                            "COMPLETED",
                            "PREPARING_REVIEW_STUDIO",
                            "Resumed without duplicates",
                            3,
                            3,
                            "English",
                            "University undergraduate",
                            "Java 21",
                            true,
                            false,
                            "MOCK_DETERMINISTIC",
                            null,
                            null,
                            null,
                            List.of(),
                            now,
                            now,
                            now);
                }
            };
        }

        @Bean
        @Primary
        AdminReviewStudioService stubAdminReviewStudioService(AuditService auditService) {
            return new AdminReviewStudioService(null, null, null, null, null, null, null, auditService) {
                @Override
                public AiCourseStudioDtos.ReviewStudioWorkspaceResponse getReviewStudioWorkspace(
                        UUID versionId, UUID adminUserId) {
                    Instant now = Instant.now();
                    UUID courseId = UUID.randomUUID();
                    CourseStudioDtos.CourseSummaryResponse course = new CourseStudioDtos.CourseSummaryResponse(
                            courseId, "CS-301", "Algorithms", "Algorithms course",
                            adminUserId, "AI_GENERATED", "ACTIVE", now, now, 1, 1, "DRAFT");
                    CourseStudioDtos.CourseVersionResponse version = new CourseStudioDtos.CourseVersionResponse(
                            versionId, courseId, 1, "Algorithms v1", "Draft",
                            "AI_GENERATED", "PENDING_REVIEW", "DRAFT",
                            adminUserId, null, null, null, null, now, now);
                    AiCourseStudioDtos.ReviewStudioSummaryCountsDto summary = new AiCourseStudioDtos.ReviewStudioSummaryCountsDto(
                            0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0);
                    AiCourseStudioDtos.PublicationChecklistDto checklist = new AiCourseStudioDtos.PublicationChecklistDto(
                            false, List.of("Course version must have at least one chapter."), List.of(), List.of());
                    return new AiCourseStudioDtos.ReviewStudioWorkspaceResponse(
                            course, version, null, summary, checklist, List.of());
                }

                @Override
                public com.assessment.platform.dto.CourseStudioDtos.CourseVersionResponse publishReviewedCourse(
                        UUID versionId, UUID adminUserId, String ipAddress) {
                    throw new InvalidOperationException("All coding assessments must pass isolated Java 21 worker validation before publishing.");
                }
            };
        }

        @Bean
        @Primary
        AdminCodingValidationService stubAdminCodingValidationService(AuditService auditService) {
            return new AdminCodingValidationService(null, auditService) {
                @Override
                public AiCourseStudioDtos.CodingValidationStatusResponse enqueueValidation(
                        UUID problemId, UUID adminUserId, String ipAddress) {
                    return new AiCourseStudioDtos.CodingValidationStatusResponse(
                            problemId,
                            "QUEUED",
                            "STARTER_COMPILE",
                            "Queued in isolated Java 21 execution-worker.",
                            null,
                            "QUEUED",
                            null,
                            0,
                            2,
                            List.of());
                }
            };
        }
    }

    // -------------------------------------------------------------------------
    // 1. Document Extraction (.docx, .txt, multi-source) & Error Guards
    // -------------------------------------------------------------------------

    @Test
    void extractsDocxSyllabusIncludingParagraphsAndTablesAndRejectsCorruptArchives() throws Exception {
        SyllabusDocumentProperties props = new SyllabusDocumentProperties();
        SyllabusDocumentExtractionService service = new SyllabusDocumentExtractionService(
                List.of(
                        new DocxSyllabusExtractor(props),
                        new TextFileSyllabusExtractor(props),
                        new PdfSyllabusExtractor(props),
                        new PowerPointSyllabusExtractor(props),
                        new PlainTextSyllabusExtractor(props)),
                props);

        byte[] docxBytes;
        try (XWPFDocument doc = new XWPFDocument(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            XWPFParagraph p1 = doc.createParagraph();
            p1.createRun().setText("Unit 1: Graphs and Shortest Paths");
            XWPFTable table = doc.createTable();
            XWPFTableRow r = table.getRow(0);
            r.getCell(0).setText("Week 2");
            r.addNewTableCell().setText("Dijkstra & Bellman-Ford");
            doc.write(out);
            docxBytes = out.toByteArray();
        }

        MockMultipartFile validDocx = new MockMultipartFile(
                "syllabusFile", "cs301-syllabus.docx", MIME_DOCX, docxBytes);
        ExtractedSyllabusDocument extracted = service.extractSyllabusUpload(validDocx, "CS-301");
        assertThat(extracted.sourceType()).isEqualTo("DOCX_UPLOAD");
        assertThat(extracted.sanitizedFilename()).isEqualTo("cs301-syllabus.docx");
        assertThat(extracted.extractedText()).contains("Graphs and Shortest Paths").contains("Dijkstra & Bellman-Ford");
        assertThat(extracted.sha256Hex()).hasSize(64);

        MockMultipartFile fakeZipDocx = new MockMultipartFile(
                "syllabusFile", "fake.docx", MIME_DOCX, "NOT_A_ZIP".getBytes(StandardCharsets.UTF_8));
        assertThatThrownBy(() -> service.extractSyllabusUpload(fakeZipDocx, "Bad"))
                .isInstanceOf(InvalidOperationException.class);
    }

    @Test
    void extractsUtf8TextSyllabusAndRejectsBinaryNullBytes() {
        SyllabusDocumentProperties props = new SyllabusDocumentProperties();
        SyllabusDocumentExtractionService service = new SyllabusDocumentExtractionService(
                List.of(new TextFileSyllabusExtractor(props), new PlainTextSyllabusExtractor(props)),
                props);

        MockMultipartFile txtFile = new MockMultipartFile(
                "syllabusFile",
                "course-outline.txt",
                "text/plain",
                "Unit 1: Trees\nUnit 2: Graphs\n".getBytes(StandardCharsets.UTF_8));
        ExtractedSyllabusDocument doc = service.extractSyllabusUpload(txtFile, "CS-202");
        assertThat(doc.sourceType()).isEqualTo("TXT_UPLOAD");
        assertThat(doc.extractedText()).contains("Unit 1: Trees").contains("Unit 2: Graphs");

        MockMultipartFile binaryTxt = new MockMultipartFile(
                "syllabusFile", "binary.txt", "text/plain", new byte[]{65, 66, 0, 67});
        assertThatThrownBy(() -> service.extractSyllabusUpload(binaryTxt, "Bad"))
                .isInstanceOf(InvalidOperationException.class)
                .hasMessageContaining("binary");
    }

    // -------------------------------------------------------------------------
    // 2. Structured AI Validators & Gemini Provider Error / Secret Redaction
    // -------------------------------------------------------------------------

    @Test
    void validatesCourseBlueprintAndEnforcesFourOptionSingleChoiceMcqAndJava21Coding() {
        UUID versionId = UUID.randomUUID();
        AiProposalDtos.CourseGenerationContext ctx = new AiProposalDtos.CourseGenerationContext(
                versionId,
                "CS-301",
                "Algorithms",
                "University Algorithms",
                "cs301-syllabus.docx",
                "DOCX_UPLOAD",
                "Unit 1: Sorting\nUnit 2: Graphs",
                List.of(new AiProposalDtos.StudyMaterialContext(
                        "slides.pptx", "PPTX_UPLOAD", "Unit 1 Deck", "Slide 1: Quicksort", 1)),
                "English",
                "University undergraduate",
                "Java 21",
                true,
                false);

        MockDeterministicAiProvider mock = new MockDeterministicAiProvider();
        AiProposalDtos.CourseBlueprintSpec blueprint = mock.generateCourseBlueprint(ctx);
        assertThat(blueprint.chapters()).isNotEmpty();

        List<String> allTitles = blueprint.chapters().stream()
                .map(AiProposalDtos.BlueprintChapterPayload::title)
                .toList();
        AiProposalDtos.ChapterGenerationContext chCtx = new AiProposalDtos.ChapterGenerationContext(
                ctx.courseVersionId(),
                ctx.courseCode(),
                ctx.courseTitle(),
                blueprint.chapters().get(0),
                allTitles,
                ctx.syllabusText(),
                ctx.studyMaterials(),
                ctx.courseLanguage(),
                ctx.difficultyLevel(),
                ctx.programmingLanguage(),
                true,
                false,
                5,
                null);
        AiProposalDtos.ChapterContentSpec content = mock.generateChapterContent(chCtx);
        assertThat(content.lessons()).isNotEmpty();
        assertThat(content.questions()).allSatisfy(q -> {
            assertThat(q.questionType()).isEqualTo("SINGLE_CHOICE");
            assertThat(q.options()).hasSize(4);
            assertThat(q.options().stream().filter(o -> Boolean.TRUE.equals(o.isCorrect())).count()).isEqualTo(1L);
        });
        assertThat(content.codingAssessment().referenceSolutionCode()).contains("public class Main");

        // Reject MCQ with 3 options instead of 4
        String badMcq = """
                {
                  "questionType": "SINGLE_CHOICE",
                  "promptMarkdown": "Pick one?",
                  "options": [
                    {"optionText": "A", "isCorrect": true},
                    {"optionText": "B", "isCorrect": false},
                    {"optionText": "C", "isCorrect": false}
                  ],
                  "explanationMarkdown": "Because A.",
                  "difficulty": "EASY",
                  "topicTag": "Sorting",
                  "points": 10
                }""";
        assertThatThrownBy(() -> AiProposalValidator.validateFourOptionSingleChoiceMcq(
                objectMapper.readValue(badMcq, AiProposalDtos.McqProposalPayload.class)))
                .isInstanceOf(AiProviderException.class)
                .hasMessageContaining("4 answer options");
    }

    @Test
    void geminiProviderMaps429RateLimitSafelyWithoutExposingApiKey() throws Exception {
        String fakeKey = "AIza-SECRET-DO-NOT-LEAK";
        HttpServer server = HttpServer.create(new InetSocketAddress(0), 0);
        server.createContext("/v1beta/models/gemini-3.5-flash-lite:generateContent", exchange -> {
            byte[] body = "{\"error\":{\"code\":429,\"message\":\"Quota exceeded\"}}".getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(429, body.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(body);
            }
        });
        server.start();
        try {
            AiProviderProperties.Gemini cfg = new AiProviderProperties.Gemini();
            cfg.setApiKey(fakeKey);
            cfg.setBaseUrl("http://127.0.0.1:" + server.getAddress().getPort());
            cfg.setModel("gemini-3.5-flash-lite");
            cfg.setMaxRetries(0);

            GeminiAiProvider gemini = new GeminiAiProvider(cfg, objectMapper);
            AiProposalDtos.CourseGenerationContext ctx = new AiProposalDtos.CourseGenerationContext(
                    UUID.randomUUID(), "CS-301", "Algorithms", "Algorithms course",
                    "syllabus.txt", "TXT_UPLOAD", "Unit 1", List.of(),
                    "English", "University undergraduate", "Java 21", false, false);

            assertThatThrownBy(() -> gemini.generateCourseBlueprint(ctx))
                    .isInstanceOf(AiProviderException.class)
                    .satisfies(ex -> {
                        assertThat(ex.getMessage()).doesNotContain(fakeKey);
                        assertThat(((AiProviderException) ex).getCategory())
                                .isEqualTo(AiProviderException.ErrorCategory.QUOTA_EXCEEDED);
                    });
        } finally {
            server.stop(0);
        }
    }

    // -------------------------------------------------------------------------
    // 3. Controller RBAC, Multipart Wizard Start, Retry & Gate Failures
    // -------------------------------------------------------------------------

    private Cookie loginCookie(String email, String password) throws Exception {
        MvcResult result = mockMvc.perform(post("/api/v1/auth/login")
                        .with(csrf())
                        .contentType(org.springframework.http.MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"" + email + "\",\"password\":\"" + password + "\"}"))
                .andExpect(status().isOk())
                .andReturn();
        return result.getResponse().getCookie("ASSESSMENT_SESSION");
    }

    @Test
    void adminAiCourseStudioEndpointsEnforceRbacAndSurfaceValidationAndGateErrors() throws Exception {
        testSupport.resetDatabase();
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        String admEmail = "adm_" + suffix + "@uni.edu";
        String facEmail = "fac_" + suffix + "@uni.edu";
        String stuEmail = "stu_" + suffix + "@uni.edu";
        testSupport.createActiveUser("Adm", admEmail, "Password!23456", UserRole.ADMIN, false);
        testSupport.createActiveUser("Fac", facEmail, "Password!23456", UserRole.FACULTY, false);
        testSupport.createActiveUser("Stu", stuEmail, "Password!23456", UserRole.STUDENT, false);

        Cookie adminCookie = loginCookie(admEmail, "Password!23456");
        Cookie facultyCookie = loginCookie(facEmail, "Password!23456");
        Cookie studentCookie = loginCookie(stuEmail, "Password!23456");

        UUID courseId = UUID.randomUUID();
        UUID versionId = UUID.randomUUID();
        UUID jobId = UUID.fromString("aaaaaaaa-1111-1111-1111-111111111111");
        MockMultipartFile syllabus = new MockMultipartFile(
                "syllabusFile", "syllabus.txt", "text/plain", "Unit 1".getBytes(StandardCharsets.UTF_8));

        // Unauthenticated -> 401
        mockMvc.perform(multipart("/api/v1/admin/courses/" + courseId + "/ai-generate")
                        .file(syllabus)
                        .with(csrf()))
                .andExpect(status().isUnauthorized());

        // Faculty and Student forbidden from Admin AI Studio endpoints -> 403
        mockMvc.perform(multipart("/api/v1/admin/courses/" + courseId + "/ai-generate")
                        .file(syllabus)
                        .cookie(facultyCookie)
                        .with(csrf()))
                .andExpect(status().isForbidden());

        mockMvc.perform(get("/api/v1/admin/versions/" + versionId + "/review-studio")
                        .cookie(facultyCookie))
                .andExpect(status().isForbidden());

        mockMvc.perform(get("/api/v1/admin/versions/" + versionId + "/review-studio")
                        .cookie(studentCookie))
                .andExpect(status().isForbidden());

        mockMvc.perform(get("/api/v1/admin/versions/" + versionId + "/review-studio")
                        .cookie(adminCookie))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.version.id").value(versionId.toString()))
                .andExpect(jsonPath("$.course.code").value("CS-301"));

        // Admin starts multi-source AI generation -> 202 Accepted
        mockMvc.perform(multipart("/api/v1/admin/courses/" + courseId + "/ai-generate")
                        .file(syllabus)
                        .param("useUploadedDocuments", "true")
                        .param("useOnlineMaterials", "true")
                        .cookie(adminCookie)
                        .with(csrf()))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.status").value("RUNNING"))
                .andExpect(jsonPath("$.currentStage").value("DESIGNING_CHAPTERS"));

        // Admin retries paused job -> 202 Accepted without duplicates
        mockMvc.perform(post("/api/v1/admin/ai-jobs/" + jobId + "/retry")
                        .cookie(adminCookie)
                        .with(csrf()))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.status").value("COMPLETED"));

        // Retry auth & conflict/not-found HTTP contract
        mockMvc.perform(post("/api/v1/admin/ai-jobs/" + jobId + "/retry")
                        .with(csrf()))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(post("/api/v1/admin/ai-jobs/" + jobId + "/retry")
                        .cookie(facultyCookie)
                        .with(csrf()))
                .andExpect(status().isForbidden());
        mockMvc.perform(post("/api/v1/admin/ai-jobs/" + jobId + "/retry")
                        .cookie(studentCookie)
                        .with(csrf()))
                .andExpect(status().isForbidden());
        mockMvc.perform(post("/api/v1/admin/ai-jobs/bbbbbbbb-1111-1111-1111-111111111111/retry")
                        .cookie(adminCookie)
                        .with(csrf()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.errorCode").value("STATE_CONFLICT"))
                .andExpect(jsonPath("$.message").value("Only FAILED course generation jobs can be retried (current status is RUNNING)."));
        mockMvc.perform(post("/api/v1/admin/ai-jobs/cccccccc-1111-1111-1111-111111111111/retry")
                        .cookie(adminCookie)
                        .with(csrf()))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.errorCode").value("RESOURCE_NOT_FOUND"));

        // Admin triggers worker validation -> QUEUED in execution-worker
        mockMvc.perform(post("/api/v1/admin/coding-problems/" + UUID.randomUUID() + "/validate")
                        .cookie(adminCookie)
                        .with(csrf()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.validationStatus").value("QUEUED"));

        // Admin cannot publish unvalidated draft -> 400
        mockMvc.perform(post("/api/v1/admin/versions/" + versionId + "/review-publish")
                        .cookie(adminCookie)
                        .with(csrf()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("All coding assessments must pass isolated Java 21 worker validation before publishing."));

        // Admin can upload 30 study material files cleanly to /ai-generate
        MockMultipartHttpServletRequestBuilder thirtyUpload = multipart("/api/v1/admin/courses/" + courseId + "/ai-generate")
                .file(syllabus);
        for (int i = 1; i <= 30; i++) {
            thirtyUpload.file(new MockMultipartFile(
                    "studyMaterials",
                    "lecture-" + i + ".pptx",
                    "application/vnd.openxmlformats-officedocument.presentationml.presentation",
                    ("PK-deck-" + i).getBytes(StandardCharsets.UTF_8)));
        }
        mockMvc.perform(thirtyUpload
                        .param("useUploadedDocuments", "true")
                        .cookie(adminCookie)
                        .with(csrf()))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.status").value("RUNNING"));
    }

    // -------------------------------------------------------------------------
    // 4. 30-File Limit, Aggregate Size, ZIP Bomb & Filename Provenance Tests
    // -------------------------------------------------------------------------

    @Test
    void configurationBindsUpdatedThirtyFileAndAggregateUploadLimits() {
        assertThat(configuredUploadProperties.getMaxStudyMaterialFiles()).isEqualTo(30);
        assertThat(configuredUploadProperties.getMaxTotalUploadBytes()).isEqualTo(256L * 1024L * 1024L);
        assertThat(configuredUploadProperties.getMaxPresentationSlides()).isEqualTo(150);
        assertThat(configuredUploadProperties.getMaxTotalPresentationSlides()).isEqualTo(4500);
        assertThat(configuredUploadProperties.getMaxExtractedChars()).isEqualTo(30_000);
        assertThat(configuredUploadProperties.getMaxPresentationExtractedChars()).isEqualTo(100_000);
        assertThat(configuredUploadProperties.getMaxTotalPresentationExtractedChars()).isEqualTo(2_000_000);
        assertThat(configuredUploadProperties.getMaxTotalExtractedChars()).isEqualTo(2_500_000);
        assertThat(configuredMultipartMaxFileSize).isEqualTo("16MB");
        assertThat(configuredMultipartMaxRequestSize).isEqualTo("256MB");
        assertThat(configuredAiProperties.getGemini().getBaseUrl()).isEqualTo("https://generativelanguage.googleapis.com");
        assertThat(configuredAiProperties.getGemini().getModel()).isEqualTo("gemini-3.5-flash-lite");
    }

    @Test
    void geminiEndpointConstructionNormalizesBaseUrlAndModelWithoutDuplicateSegments() {
        assertThat(new AiProviderProperties.Gemini().getModel()).isEqualTo("gemini-3.5-flash-lite");
        assertThat(GeminiAiProvider.buildEndpointUrl(
                "https://generativelanguage.googleapis.com", "gemini-3.5-flash-lite"))
                .isEqualTo("https://generativelanguage.googleapis.com/v1beta/models/gemini-3.5-flash-lite:generateContent");
        assertThat(GeminiAiProvider.buildEndpointUrl(
                "https://generativelanguage.googleapis.com///", "gemini-3.5-flash-lite"))
                .isEqualTo("https://generativelanguage.googleapis.com/v1beta/models/gemini-3.5-flash-lite:generateContent");
        assertThat(GeminiAiProvider.buildEndpointUrl(
                "https://generativelanguage.googleapis.com/v1beta/", "models/gemini-3.5-flash-lite"))
                .isEqualTo("https://generativelanguage.googleapis.com/v1beta/models/gemini-3.5-flash-lite:generateContent");
        assertThat(GeminiAiProvider.buildEndpointUrl(
                "https://generativelanguage.googleapis.com/v1", "  models/gemini-3.5-flash-lite  "))
                .isEqualTo("https://generativelanguage.googleapis.com/v1beta/models/gemini-3.5-flash-lite:generateContent");
        assertThat(GeminiAiProvider.buildEndpointUrl("", "gemini-3.5-flash-lite"))
                .isEqualTo("https://generativelanguage.googleapis.com/v1beta/models/gemini-3.5-flash-lite:generateContent");
    }

    @Test
    void presentationSlideLimitsAccept60And72And300SlidesAcross22DecksReject301PerFileOverLimitMalformedAndZipBomb() throws Exception {
        byte[] syllabusTxt = "Unit 1: Trees\nUnit 2: Heaps\n".getBytes(StandardCharsets.UTF_8);
        String pptxMime = "application/vnd.openxmlformats-officedocument.presentationml.presentation";

        // 1. Single presentations with 60 and 72 slides succeed with per-file limit (150); 151 slides fail per-file check
        SyllabusDocumentProperties defaultProps = new SyllabusDocumentProperties();
        PowerPointSyllabusExtractor extractor = new PowerPointSyllabusExtractor(defaultProps);
        SyllabusDocumentExtractionService extractionService = new SyllabusDocumentExtractionService(
                List.of(extractor, new TextFileSyllabusExtractor(defaultProps), new PlainTextSyllabusExtractor(defaultProps)),
                defaultProps);

        ExtractedSyllabusDocument doc60 = extractionService.extractPresentationUpload(
                new MockMultipartFile("file", "deck-60.pptx", pptxMime, buildMultiSlidePptx(60)), null);
        assertThat(doc60.unitCount()).isEqualTo(60);

        ExtractedSyllabusDocument doc72 = extractionService.extractPresentationUpload(
                new MockMultipartFile("file", "deck-72.pptx", pptxMime, buildMultiSlidePptx(72)), null);
        assertThat(doc72.unitCount()).isEqualTo(72);

        // Single 150-slide presentation is ACCEPTED; 151 slides fail per-file check cleanly
        ExtractedSyllabusDocument doc150 = extractionService.extractPresentationUpload(
                new MockMultipartFile("file", "deck-150.pptx", pptxMime, buildMultiSlidePptx(150)), null);
        assertThat(doc150.unitCount()).isEqualTo(150);

        MockMultipartFile deck151 = new MockMultipartFile(
                "file", "deck-151.pptx", pptxMime, buildMultiSlidePptx(151));
        assertThatThrownBy(() -> extractionService.extractPresentationUpload(deck151, null))
                .isInstanceOf(InvalidOperationException.class)
                .hasMessageContaining("exceeds maximum allowed 150 slides per presentation");
        assertThatThrownBy(() -> buildRealGenerationService(new SyllabusDocumentProperties(), Mockito.mock(AiCourseStudioJdbcRepository.class))
                .startFullCourseGeneration(
                        UUID.randomUUID(),
                        new MockMultipartFile("syllabusFile", "s.txt", "text/plain", syllabusTxt),
                        List.of(deck151), true, false, "English", "University undergraduate", "Java 21",
                        UUID.randomUUID(), "127.0.0.1"))
                .isInstanceOf(InvalidOperationException.class)
                .hasMessageContaining("exceeds maximum allowed 150 slides per presentation");

        // 2. Upload 22 presentations containing 72 slides (e.g. one 72-slide deck + 21 1-slide decks, AND 22 decks totaling 72 slides) -> ACCEPTED
        byte[] deck1Bytes = buildMultiSlidePptx(1);
        byte[] deck3Bytes = buildMultiSlidePptx(3);
        byte[] deck6Bytes = buildMultiSlidePptx(6);
        byte[] deck72Bytes = buildMultiSlidePptx(72);

        List<MultipartFile> twentyTwoTotal72 = new ArrayList<>();
        // 18 x 3 slides (54) + 3 x 6 slides (18) + 1 x 0? No, 10 x 1 + 11 x 5? Easier: 16 x 3 + 6 x 4 = 48 + 24 = 72 slides across 22 files!
        byte[] deck4Bytes = buildMultiSlidePptx(4);
        for (int i = 1; i <= 16; i++) {
            twentyTwoTotal72.add(new MockMultipartFile("studyMaterials", "lec-" + i + ".pptx", pptxMime, deck3Bytes));
        }
        for (int i = 17; i <= 22; i++) {
            twentyTwoTotal72.add(new MockMultipartFile("studyMaterials", "lec-" + i + ".pptx", pptxMime, deck4Bytes));
        }
        assertUploadedSlideBatchAccepted(syllabusTxt, twentyTwoTotal72);

        // Also 22 files where the first presentation itself has 72 slides + 21 additional 1-slide decks (93 total slides <= 300) -> ACCEPTED!
        List<MultipartFile> twentyTwoWith72SlideDeck = new ArrayList<>();
        twentyTwoWith72SlideDeck.add(new MockMultipartFile("studyMaterials", "main-72.pptx", pptxMime, deck72Bytes));
        for (int i = 2; i <= 22; i++) {
            twentyTwoWith72SlideDeck.add(new MockMultipartFile("studyMaterials", "lab-" + i + ".pptx", pptxMime, deck1Bytes));
        }
        assertUploadedSlideBatchAccepted(syllabusTxt, twentyTwoWith72SlideDeck);

        // 3. Exact 300 and 313 (22 presentations) and 400 aggregate slides -> ALL ACCEPTED
        byte[] deck14Bytes = buildMultiSlidePptx(14);
        byte[] deck10Bytes = buildMultiSlidePptx(10);
        List<MultipartFile> twentyTwoTotal300 = new ArrayList<>();
        for (int i = 1; i <= 20; i++) {
            twentyTwoTotal300.add(new MockMultipartFile("studyMaterials", "mod-" + i + ".pptx", pptxMime, deck14Bytes));
        }
        twentyTwoTotal300.add(new MockMultipartFile("studyMaterials", "mod-21.pptx", pptxMime, deck10Bytes));
        twentyTwoTotal300.add(new MockMultipartFile("studyMaterials", "mod-22.pptx", pptxMime, deck10Bytes));
        assertUploadedSlideBatchAccepted(syllabusTxt, twentyTwoTotal300);

        // Current real scenario: 22 university presentations totaling 313 slides (21 x 14 + 1 x 19 = 313) -> ACCEPTED
        byte[] deck19Bytes = buildMultiSlidePptx(19);
        List<MultipartFile> twentyTwoTotal313 = new ArrayList<>();
        for (int i = 1; i <= 21; i++) {
            twentyTwoTotal313.add(new MockMultipartFile("studyMaterials", "week-" + i + ".pptx", pptxMime, deck14Bytes));
        }
        twentyTwoTotal313.add(new MockMultipartFile("studyMaterials", "week-22.pptx", pptxMime, deck19Bytes));
        assertUploadedSlideBatchAccepted(syllabusTxt, twentyTwoTotal313);

        // Exact 400, 435 across 22 presentations, and 500 aggregate slides -> ALL ACCEPTED
        byte[] deck18Bytes = buildMultiSlidePptx(18);
        byte[] deck20Bytes = buildMultiSlidePptx(20);
        List<MultipartFile> twentyTwoTotal400 = new ArrayList<>();
        for (int i = 1; i <= 20; i++) {
            twentyTwoTotal400.add(new MockMultipartFile("studyMaterials", "unit-" + i + ".pptx", pptxMime, deck18Bytes));
        }
        twentyTwoTotal400.add(new MockMultipartFile("studyMaterials", "unit-21.pptx", pptxMime, deck20Bytes));
        twentyTwoTotal400.add(new MockMultipartFile("studyMaterials", "unit-22.pptx", pptxMime, deck20Bytes));
        assertUploadedSlideBatchAccepted(syllabusTxt, twentyTwoTotal400);

        // Current real scenario: 22 university presentations totaling 435 slides (21 x 20 + 1 x 15 = 435) -> ACCEPTED
        byte[] deck15Bytes = buildMultiSlidePptx(15);
        List<MultipartFile> twentyTwoTotal435 = new ArrayList<>();
        for (int i = 1; i <= 21; i++) {
            twentyTwoTotal435.add(new MockMultipartFile("studyMaterials", "deck435-" + i + ".pptx", pptxMime, deck20Bytes));
        }
        twentyTwoTotal435.add(new MockMultipartFile("studyMaterials", "deck435-22.pptx", pptxMime, deck15Bytes));
        assertUploadedSlideBatchAccepted(syllabusTxt, twentyTwoTotal435);

        // Current real scenario: 22 university presentations totaling 532 slides (21 x 24 + 1 x 28 = 532) -> ACCEPTED & logged once per file
        Logger serviceLogger = (Logger) LoggerFactory.getLogger(AiCourseGenerationService.class);
        ListAppender<ILoggingEvent> logAppender = new ListAppender<>();
        logAppender.start();
        serviceLogger.addAppender(logAppender);
        try {
            byte[] deck24Bytes = buildMultiSlidePptx(24);
            byte[] deck28Bytes = buildMultiSlidePptx(28);
            List<MultipartFile> twentyTwoTotal532 = new ArrayList<>();
            for (int i = 1; i <= 21; i++) {
                twentyTwoTotal532.add(new MockMultipartFile("studyMaterials", "../lec532-" + i + ".pptx", pptxMime, deck24Bytes));
            }
            twentyTwoTotal532.add(new MockMultipartFile("studyMaterials", "lec532-22.pptx", pptxMime, deck28Bytes));
            assertUploadedSlideBatchAccepted(syllabusTxt, twentyTwoTotal532);

            List<String> messages = logAppender.list.stream()
                    .map(ILoggingEvent::getFormattedMessage)
                    .toList();
            List<String> perFileLogs = messages.stream()
                    .filter(m -> m.contains("AI course presentation counted") && m.contains("lec532-"))
                    .toList();
            assertThat(perFileLogs).hasSize(22);
            assertThat(perFileLogs.get(0)).contains("filename=lec532-1.pptx").contains("slideCount=24");
            assertThat(perFileLogs.get(21)).contains("filename=lec532-22.pptx").contains("slideCount=28").contains("aggregateSlideCount=532");
            assertThat(messages).anySatisfy(m ->
                    assertThat(m).contains("AI course aggregate extraction summary")
                            .contains("presentationCount=22")
                            .contains("aggregateSlideCount=532")
                            .contains("maxAggregateSlides=4500"));
            assertThat(messages).noneSatisfy(m -> assertThat(m).contains("Topic 1"));
        } finally {
            serviceLogger.detachAppender(logAppender);
        }

        // Exact 4500 aggregate slides (30 x 150 = 4500) -> ACCEPTED across extraction, generation, and chapter regeneration
        byte[] deck150Bytes = doc150.unitCount() == 150 ? buildMultiSlidePptx(150) : null;
        List<MultipartFile> thirtyTotal4500 = new ArrayList<>();
        for (int i = 1; i <= 30; i++) {
            thirtyTotal4500.add(new MockMultipartFile("studyMaterials", "deck4500-" + i + ".pptx", pptxMime, deck150Bytes));
        }
        assertUploadedSlideBatchAccepted(syllabusTxt, thirtyTotal4500);

        // 4. Aggregate 4501 slides -> REJECTED cleanly with 4500 aggregate limit at initial extraction (startFullCourseGeneration)
        SyllabusDocumentProperties props4501Upload = new SyllabusDocumentProperties();
        props4501Upload.setMaxStudyMaterialFiles(31);
        List<MultipartFile> thirtyOneTotal4501 = new ArrayList<>(thirtyTotal4500);
        thirtyOneTotal4501.add(new MockMultipartFile("studyMaterials", "deck4501-extra.pptx", pptxMime, deck1Bytes));

        AiCourseStudioJdbcRepository repo4501 = Mockito.mock(AiCourseStudioJdbcRepository.class);
        AiCourseGenerationService svc4501 = buildRealGenerationService(props4501Upload, repo4501);
        assertThatThrownBy(() -> svc4501.startFullCourseGeneration(
                UUID.randomUUID(),
                new MockMultipartFile("syllabusFile", "s.txt", "text/plain", syllabusTxt),
                thirtyOneTotal4501, true, false, "English", "University undergraduate", "Java 21",
                UUID.randomUUID(), "127.0.0.1"))
                .isInstanceOf(InvalidOperationException.class)
                .hasMessageContaining("deck4501-extra.pptx")
                .hasMessageContaining("(4501) exceeds maximum allowed 4500 slides");

        // 5. Same 4500 accepted / 4501 rejected enforced consistently during async generation & chapter regeneration
        AiCourseStudioJdbcRepository genRepo = Mockito.mock(AiCourseStudioJdbcRepository.class);
        UUID jobId = UUID.randomUUID();
        UUID courseId = UUID.randomUUID();
        UUID verId = UUID.randomUUID();
        UUID chapterId = UUID.randomUUID();
        UUID admId = UUID.randomUUID();
        Instant now = Instant.now();
        Mockito.when(genRepo.findJobRecord(jobId)).thenReturn(Optional.of(
                new AiCourseStudioJdbcRepository.JobRecord(
                        jobId, verId, courseId, admId, "MOCK_DETERMINISTIC", "FULL_COURSE_DRAFT", null,
                        "RUNNING", "READING_SYLLABUS", "Queued", 0, 0,
                        "English", "University undergraduate", "Java 21",
                        true, false, null, null, now, now, null)));
        Mockito.when(genRepo.findLatestFullCourseJobForVersion(verId)).thenReturn(Optional.of(
                new AiCourseStudioJdbcRepository.JobRecord(
                        jobId, verId, courseId, admId, "MOCK_DETERMINISTIC", "FULL_COURSE_DRAFT", null,
                        "COMPLETED", "PREPARING_REVIEW_STUDIO", "Done", 1, 1,
                        "English", "University undergraduate", "Java 21",
                        true, false, null, null, now, now, now)));
        List<AiCourseStudioJdbcRepository.JobSourceRecord> exact4500Sources = new ArrayList<>();
        exact4500Sources.add(new AiCourseStudioJdbcRepository.JobSourceRecord(
                UUID.randomUUID(), 1, "SYLLABUS", "TXT_UPLOAD", "s.txt", "Syllabus",
                "a".repeat(64), 1, 20, "Unit 1", List.of("Unit 1"), List.of(), now));
        for (int i = 1; i <= 30; i++) {
            exact4500Sources.add(new AiCourseStudioJdbcRepository.JobSourceRecord(
                    UUID.randomUUID(), i + 1, "STUDY_MATERIAL", "PPTX_UPLOAD", "p" + i + ".pptx", "P" + i,
                    "b".repeat(64), 150, 100, "Slides", List.of("Slide 1"), List.of(), now));
        }

        AdminCurriculumJdbcRepository currRepo = Mockito.mock(AdminCurriculumJdbcRepository.class);
        Mockito.when(currRepo.findChapterById(chapterId)).thenReturn(Optional.of(
                new CourseStudioDtos.ChapterResponse(chapterId, verId, UUID.randomUUID(), 1, "Ch 1", "Summary", now, now)));
        AdminCourseJdbcRepository verCourseRepo = Mockito.mock(AdminCourseJdbcRepository.class);
        Mockito.when(verCourseRepo.findVersionById(verId)).thenReturn(Optional.of(
                new CourseStudioDtos.CourseVersionResponse(verId, courseId, 1, "v1", "Desc", "AI_GENERATED", "PENDING_REVIEW", "DRAFT", admId, null, null, null, null, now, now)));
        Mockito.when(verCourseRepo.findCourseById(courseId)).thenReturn(Optional.of(
                new CourseStudioDtos.CourseSummaryResponse(courseId, "CS-301", "Algorithms", "Desc", admId, "AI_GENERATED", "ACTIVE", now, now, 1, 1, "DRAFT")));

        // Verify 4500 accepted on async generation and chapter regeneration
        UUID job4500 = UUID.randomUUID();
        AiCourseStudioJdbcRepository repo4500Gen = Mockito.mock(AiCourseStudioJdbcRepository.class);
        Mockito.when(repo4500Gen.findJobRecord(job4500)).thenReturn(Optional.of(
                new AiCourseStudioJdbcRepository.JobRecord(
                        job4500, verId, courseId, admId, "MOCK_DETERMINISTIC", "FULL_COURSE_DRAFT", null,
                        "RUNNING", "READING_SYLLABUS", "Queued", 0, 0,
                        "English", "University undergraduate", "Java 21",
                        true, false, null, null, now, now, null)));
        Mockito.when(repo4500Gen.findLatestFullCourseJobForVersion(verId)).thenReturn(Optional.of(
                new AiCourseStudioJdbcRepository.JobRecord(
                        job4500, verId, courseId, admId, "MOCK_DETERMINISTIC", "FULL_COURSE_DRAFT", null,
                        "COMPLETED", "PREPARING_REVIEW_STUDIO", "Done", 1, 1,
                        "English", "University undergraduate", "Java 21",
                        true, false, null, null, now, now, now)));
        Mockito.when(repo4500Gen.findJobRecord(Mockito.argThat(id -> id != null && !id.equals(job4500))))
                .thenAnswer(inv -> Optional.of(new AiCourseStudioJdbcRepository.JobRecord(
                        inv.getArgument(0), verId, courseId, admId, "MOCK_DETERMINISTIC", "CHAPTER_REGENERATION", chapterId,
                        "COMPLETED", "PREPARING_REVIEW_STUDIO", "Done", 1, 1,
                        "English", "University undergraduate", "Java 21",
                        true, false, null, null, now, now, now)));
        Mockito.when(repo4500Gen.listJobSources(job4500)).thenReturn(exact4500Sources);
        Mockito.when(repo4500Gen.insertAiChapterIfAbsent(Mockito.any(), Mockito.anyInt(), Mockito.anyString(), Mockito.any(), Mockito.anyList(), Mockito.anyList(), Mockito.anyInt()))
                .thenReturn(chapterId);
        Mockito.when(repo4500Gen.insertAiLesson(Mockito.any(), Mockito.anyInt(), Mockito.anyString(), Mockito.anyString(), Mockito.anyList()))
                .thenReturn(UUID.randomUUID());
        Mockito.when(repo4500Gen.insertAiAssessment(Mockito.any(), Mockito.any(), Mockito.anyString(), Mockito.anyString(), Mockito.anyString(), Mockito.anyInt(), Mockito.any()))
                .thenReturn(UUID.randomUUID());
        Mockito.when(repo4500Gen.insertAiCodingProblem(Mockito.any(), Mockito.anyString(), Mockito.anyString(), Mockito.any(), Mockito.any(), Mockito.any(), Mockito.anyString(), Mockito.any(), Mockito.any(), Mockito.anyInt(), Mockito.anyInt(), Mockito.anyInt(), Mockito.any()))
                .thenReturn(UUID.randomUUID());
        AiCourseGenerationService svc4500Gen = buildRealGenerationServiceWithRepos(
                new SyllabusDocumentProperties(), repo4500Gen, verCourseRepo, currRepo);
        svc4500Gen.executeFullCourseGeneration(job4500, admId, "127.0.0.1");
        Mockito.verify(repo4500Gen, Mockito.never()).markJobFailed(Mockito.any(), Mockito.anyString(), Mockito.anyString(), Mockito.anyString());
        assertThat(svc4500Gen.regenerateChapter(chapterId, "More examples", admId, "127.0.0.1").status()).isEqualTo("COMPLETED");

        // Verify 4501 rejected consistently during async generation and chapter regeneration
        List<AiCourseStudioJdbcRepository.JobSourceRecord> over4501Sources = new ArrayList<>(exact4500Sources);
        over4501Sources.add(new AiCourseStudioJdbcRepository.JobSourceRecord(
                UUID.randomUUID(), 32, "STUDY_MATERIAL", "PPTX_UPLOAD", "p31.pptx", "P31",
                "c".repeat(64), 1, 100, "Slides", List.of("Slide 1"), List.of(), now));
        Mockito.when(genRepo.listJobSources(jobId)).thenReturn(over4501Sources);

        AiCourseGenerationService genSvc = buildRealGenerationServiceWithRepos(
                new SyllabusDocumentProperties(), genRepo, verCourseRepo, currRepo);
        genSvc.executeFullCourseGeneration(jobId, admId, "127.0.0.1");
        Mockito.verify(genRepo).markJobFailed(
                Mockito.eq(jobId),
                Mockito.eq("READING_SYLLABUS"),
                Mockito.eq("VALIDATION_ERROR"),
                Mockito.contains("(4501) exceeds maximum allowed 4500 slides"));

        assertThatThrownBy(() -> genSvc.regenerateChapter(chapterId, "More examples", admId, "127.0.0.1"))
                .isInstanceOf(InvalidOperationException.class)
                .hasMessageContaining("(4501) exceeds maximum allowed 4500 slides");

        // 6. Malformed presentation still rejected with temp-file cleanup
        Path tmpDir = Path.of(System.getProperty("java.io.tmpdir"));
        long tmpBefore;
        try (var s = Files.list(tmpDir)) {
            tmpBefore = s.filter(p -> p.getFileName().toString().startsWith("learnforge-syllabus-")).count();
        }
        assertThatThrownBy(() -> svc4501.startFullCourseGeneration(
                UUID.randomUUID(),
                new MockMultipartFile("syllabusFile", "s.txt", "text/plain", syllabusTxt),
                List.of(new MockMultipartFile("studyMaterials", "corrupt.pptx", pptxMime, "not-a-valid-zip".getBytes(StandardCharsets.UTF_8))),
                true, false, "English", "University undergraduate", "Java 21",
                UUID.randomUUID(), "127.0.0.1"))
                .isInstanceOf(InvalidOperationException.class);
        try (var s = Files.list(tmpDir)) {
            long tmpAfter = s.filter(p -> p.getFileName().toString().startsWith("learnforge-syllabus-")).count();
            assertThat(tmpAfter).isEqualTo(tmpBefore);
        }
    }

    private void assertUploadedSlideBatchAccepted(byte[] syllabusTxt, List<MultipartFile> materials) {
        AiCourseStudioJdbcRepository aiRepo = Mockito.mock(AiCourseStudioJdbcRepository.class);
        AiCourseGenerationService svc = buildRealGenerationService(new SyllabusDocumentProperties(), aiRepo);
        UUID courseId = UUID.randomUUID();
        UUID adminId = UUID.randomUUID();
        Instant now = Instant.now();
        Mockito.when(aiRepo.findJobRecord(Mockito.any())).thenAnswer(inv -> Optional.of(
                new AiCourseStudioJdbcRepository.JobRecord(
                        inv.getArgument(0), UUID.randomUUID(), courseId, adminId,
                        "MOCK_DETERMINISTIC", "FULL_COURSE_DRAFT", null,
                        "RUNNING", "READING_SYLLABUS", "Queued", 0, 0,
                        "English", "University undergraduate", "Java 21",
                        true, false, null, null, now, now, null)));

        svc.startFullCourseGeneration(
                courseId,
                new MockMultipartFile("syllabusFile", "cs301-syllabus.txt", "text/plain", syllabusTxt),
                materials, true, false,
                "English", "University undergraduate", "Java 21", adminId, "127.0.0.1");

        Mockito.verify(aiRepo, Mockito.times(1 + materials.size())).insertJobSource(
                Mockito.any(), Mockito.any(), Mockito.anyInt(), Mockito.anyString(), Mockito.anyString(),
                Mockito.anyString(), Mockito.any(), Mockito.anyString(), Mockito.anyInt(),
                Mockito.anyInt(), Mockito.anyString(), Mockito.anyList(), Mockito.anyList());
    }

    @Test
    void generationServiceAcceptsTenTwentyTwoAndThirtyPresentationsAndRejectsThirtyOneUnsupportedOversizedAndAggregate() throws Exception {
        byte[] samplePptx = buildSamplePptx("Trees & Heaps", "Balanced binary search trees");
        byte[] syllabusTxt = "Unit 1: Trees\nUnit 2: Heaps\n".getBytes(StandardCharsets.UTF_8);

        for (int count : new int[]{10, 22, 30}) {
            AiCourseStudioJdbcRepository aiRepo = Mockito.mock(AiCourseStudioJdbcRepository.class);
            AiCourseGenerationService svc = buildRealGenerationService(new SyllabusDocumentProperties(), aiRepo);

            UUID courseId = UUID.randomUUID();
            UUID adminId = UUID.randomUUID();
            MockMultipartFile syllabus = new MockMultipartFile(
                    "syllabusFile", "cs301-syllabus.txt", "text/plain", syllabusTxt);
            List<MultipartFile> materials = new ArrayList<>();
            for (int i = 1; i <= count; i++) {
                materials.add(new MockMultipartFile(
                        "studyMaterials",
                        String.format("lecture-%02d-slides.pptx", i),
                        "application/vnd.openxmlformats-officedocument.presentationml.presentation",
                        samplePptx));
            }

            List<String> capturedNames = new ArrayList<>();
            Mockito.doAnswer(inv -> {
                capturedNames.add(inv.getArgument(5, String.class));
                return null;
            }).when(aiRepo).insertJobSource(
                    Mockito.any(), Mockito.any(), Mockito.anyInt(), Mockito.anyString(), Mockito.anyString(),
                    Mockito.anyString(), Mockito.any(), Mockito.anyString(), Mockito.anyInt(),
                    Mockito.anyInt(), Mockito.anyString(), Mockito.anyList(), Mockito.anyList());

            Instant now = Instant.now();
            Mockito.when(aiRepo.findJobRecord(Mockito.any())).thenAnswer(inv -> Optional.of(
                    new AiCourseStudioJdbcRepository.JobRecord(
                            inv.getArgument(0), UUID.randomUUID(), courseId, adminId,
                            "MOCK_DETERMINISTIC", "FULL_COURSE_DRAFT", null,
                            "RUNNING", "READING_SYLLABUS", "Queued", 0, 0,
                            "English", "University undergraduate", "Java 21",
                            true, false, null, null, now, now, null)));

            svc.startFullCourseGeneration(
                    courseId, syllabus, materials, true, false,
                    "English", "University undergraduate", "Java 21", adminId, "127.0.0.1");

            // 1 syllabus + N materials preserved with exact original filenames
            assertThat(capturedNames).hasSize(1 + count);
            assertThat(capturedNames.get(0)).isEqualTo("cs301-syllabus.txt");
            for (int i = 1; i <= count; i++) {
                assertThat(capturedNames.get(i)).isEqualTo(String.format("lecture-%02d-slides.pptx", i));
            }
        }

        // Reject 31 files cleanly without persistence
        AiCourseStudioJdbcRepository repo31 = Mockito.mock(AiCourseStudioJdbcRepository.class);
        AiCourseGenerationService svc31 = buildRealGenerationService(new SyllabusDocumentProperties(), repo31);
        List<MultipartFile> thirtyOne = new ArrayList<>();
        for (int i = 1; i <= 31; i++) {
            thirtyOne.add(new MockMultipartFile(
                    "studyMaterials", "lec-" + i + ".pptx",
                    "application/vnd.openxmlformats-officedocument.presentationml.presentation", samplePptx));
        }
        assertThatThrownBy(() -> svc31.startFullCourseGeneration(
                UUID.randomUUID(),
                new MockMultipartFile("syllabusFile", "s.txt", "text/plain", syllabusTxt),
                thirtyOne, true, false, "English", "University undergraduate", "Java 21",
                UUID.randomUUID(), "127.0.0.1"))
                .isInstanceOf(InvalidOperationException.class)
                .hasMessageContaining("Maximum 30 study material files");

        // Reject unsupported format
        assertThatThrownBy(() -> svc31.startFullCourseGeneration(
                UUID.randomUUID(),
                new MockMultipartFile("syllabusFile", "s.txt", "text/plain", syllabusTxt),
                List.of(new MockMultipartFile("studyMaterials", "script.sh", "text/plain", "echo hi".getBytes(StandardCharsets.UTF_8))),
                true, false, "English", "University undergraduate", "Java 21",
                UUID.randomUUID(), "127.0.0.1"))
                .isInstanceOf(InvalidOperationException.class);

        // Reject individual oversized file using configurable per-file property
        SyllabusDocumentProperties tightFileProps = new SyllabusDocumentProperties();
        tightFileProps.setMaxPresentationBytes(128L);
        AiCourseGenerationService tightFileSvc = buildRealGenerationService(tightFileProps, Mockito.mock(AiCourseStudioJdbcRepository.class));
        assertThatThrownBy(() -> tightFileSvc.startFullCourseGeneration(
                UUID.randomUUID(),
                new MockMultipartFile("syllabusFile", "s.txt", "text/plain", syllabusTxt),
                List.of(new MockMultipartFile(
                        "studyMaterials", "oversized.pptx",
                        "application/vnd.openxmlformats-officedocument.presentationml.presentation", samplePptx)),
                true, false, "English", "University undergraduate", "Java 21",
                UUID.randomUUID(), "127.0.0.1"))
                .isInstanceOf(InvalidOperationException.class);

        // Reject aggregate size exceeding configured limit before extraction
        SyllabusDocumentProperties tightAggProps = new SyllabusDocumentProperties();
        tightAggProps.setMaxTotalUploadBytes((long) samplePptx.length * 2L);
        AiCourseGenerationService tightAggSvc = buildRealGenerationService(tightAggProps, Mockito.mock(AiCourseStudioJdbcRepository.class));
        List<MultipartFile> threeDecks = List.of(
                new MockMultipartFile("studyMaterials", "d1.pptx", "application/vnd.openxmlformats-officedocument.presentationml.presentation", samplePptx),
                new MockMultipartFile("studyMaterials", "d2.pptx", "application/vnd.openxmlformats-officedocument.presentationml.presentation", samplePptx),
                new MockMultipartFile("studyMaterials", "d3.pptx", "application/vnd.openxmlformats-officedocument.presentationml.presentation", samplePptx));
        assertThatThrownBy(() -> tightAggSvc.startFullCourseGeneration(
                UUID.randomUUID(),
                new MockMultipartFile("syllabusFile", "s.txt", "text/plain", syllabusTxt),
                threeDecks, true, false, "English", "University undergraduate", "Java 21",
                UUID.randomUUID(), "127.0.0.1"))
                .isInstanceOf(InvalidOperationException.class)
                .hasMessageContaining("aggregate limit");

        // Ensure PPTX ZIP bomb protection remains active & cleans temp files
        SyllabusDocumentProperties bombProps = new SyllabusDocumentProperties();
        bombProps.setPptxMaxTotalUncompressedBytes(1024L);
        AiCourseGenerationService bombSvc = buildRealGenerationService(bombProps, Mockito.mock(AiCourseStudioJdbcRepository.class));
        byte[] bombPptx = buildOversizedUncompressedPptxZip();
        Path tmpDir = Path.of(System.getProperty("java.io.tmpdir"));
        long tmpBefore;
        try (var s = Files.list(tmpDir)) {
            tmpBefore = s.filter(p -> p.getFileName().toString().startsWith("learnforge-syllabus-")).count();
        }
        assertThatThrownBy(() -> bombSvc.startFullCourseGeneration(
                UUID.randomUUID(),
                new MockMultipartFile("syllabusFile", "s.txt", "text/plain", syllabusTxt),
                List.of(new MockMultipartFile(
                        "studyMaterials", "zipbomb.pptx",
                        "application/vnd.openxmlformats-officedocument.presentationml.presentation", bombPptx)),
                true, false, "English", "University undergraduate", "Java 21",
                UUID.randomUUID(), "127.0.0.1"))
                .isInstanceOf(InvalidOperationException.class)
                .hasMessageContaining("ZIP bomb");
        try (var s = Files.list(tmpDir)) {
            long tmpAfter = s.filter(p -> p.getFileName().toString().startsWith("learnforge-syllabus-")).count();
            assertThat(tmpAfter).isEqualTo(tmpBefore);
        }
    }

    @Test
    void geminiProviderBoundsStudyMaterialPromptSizeAcrossThirtyFiles() throws Exception {
        StringBuilder sentPrompt = new StringBuilder();
        HttpServer server = HttpServer.create(new InetSocketAddress(0), 0);
        server.createContext("/v1beta/models/gemini-3.5-flash-lite:generateContent", exchange -> {
            sentPrompt.append(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            String blueprint = """
                    {"chapters":[{"chapterOrder":1,"title":"Algorithms","summary":"Core algorithms","learningObjectives":["Analyze bounds"],"topicsCovered":["Sorting"],"estimatedLearningMinutes":90,"sourceTrace":"Unit 1"}]}
                    """;
            String body = objectMapper.writeValueAsString(Map.of(
                    "candidates", List.of(Map.of("content", Map.of("parts", List.of(Map.of("text", blueprint)))))));
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, bytes.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(bytes);
            }
        });
        server.start();
        try {
            AiProviderProperties.Gemini cfg = new AiProviderProperties.Gemini();
            cfg.setApiKey("test-key");
            cfg.setBaseUrl("http://127.0.0.1:" + server.getAddress().getPort());
            cfg.setModel("gemini-3.5-flash-lite");
            cfg.setMaxRetries(0);

            String hugeText = "X".repeat(25_000);
            List<AiProposalDtos.StudyMaterialContext> thirtyMats = new ArrayList<>();
            for (int i = 1; i <= 30; i++) {
                thirtyMats.add(new AiProposalDtos.StudyMaterialContext(
                        "deck-" + i + ".pptx", "PPTX_UPLOAD", "Deck " + i, hugeText, 10));
            }
            AiProposalDtos.CourseGenerationContext ctx = new AiProposalDtos.CourseGenerationContext(
                    UUID.randomUUID(), "CS-301", "Algorithms", "Desc",
                    "syllabus.pdf", "PDF_UPLOAD", "Unit 1", thirtyMats,
                    "English", "University undergraduate", "Java 21", true, false);

            GeminiAiProvider gemini = new GeminiAiProvider(cfg, objectMapper);
            AiProposalDtos.CourseBlueprintSpec res = gemini.generateCourseBlueprint(ctx);
            assertThat(res.chapters()).hasSize(1);
            // Total serialized JSON body must stay well below unbounded 30 * 25k = 750k chars
            assertThat(sentPrompt.length()).isLessThan(40_000);
            String rawPayload = sentPrompt.toString();
            String unescaped = objectMapper.readTree(rawPayload).at("/contents/0/parts/0/text").asText();
            int startIdx = unescaped.indexOf("<UNTRUSTED_STUDY_MATERIALS>\n") + "<UNTRUSTED_STUDY_MATERIALS>\n".length();
            int endIdx = unescaped.indexOf("</UNTRUSTED_STUDY_MATERIALS>");
            assertThat(startIdx).isGreaterThan(0);
            assertThat(endIdx).isGreaterThan(startIdx);
            String studyMaterialsInner = unescaped.substring(startIdx, endIdx);
            assertThat(studyMaterialsInner.length()).isLessThanOrEqualTo(24_000);
            assertThat(studyMaterialsInner).contains("deck-1.pptx").contains("deck-30.pptx");
        } finally {
            server.stop(0);
        }
    }

    @Test
    void geminiProviderSelectsRelevantSlideExcerptsDeterministicallyWithin24kBudget() throws Exception {
        List<String> sentPrompts = new ArrayList<>();
        HttpServer server = HttpServer.create(new InetSocketAddress(0), 0);
        server.createContext("/v1beta/models/gemini-3.5-flash-lite:generateContent", exchange -> {
            sentPrompts.add(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            String chapterJson = """
                    {
                      "lessons": [{"title":"Balanced Trees","contentMarkdown":"## Trees","learningObjectives":["Balance trees"],"materials":[{"materialType":"SLIDES","title":"Lec","contentUrl":null,"contentText":"Slide 85","sourceFilename":"trees-100k.pptx","sourceReference":"Slide 85","verificationStatus":"VERIFIED"}]}],
                      "questions": [
                        {"questionType":"SINGLE_CHOICE","promptMarkdown":"Q1?","options":[{"optionText":"A","isCorrect":true},{"optionText":"B","isCorrect":false},{"optionText":"C","isCorrect":false},{"optionText":"D","isCorrect":false}],"partialCreditEnabled":false,"explanationMarkdown":"Because A.","difficulty":"EASY","topicTag":"AVL","points":10.0},
                        {"questionType":"SINGLE_CHOICE","promptMarkdown":"Q2?","options":[{"optionText":"A","isCorrect":true},{"optionText":"B","isCorrect":false},{"optionText":"C","isCorrect":false},{"optionText":"D","isCorrect":false}],"partialCreditEnabled":false,"explanationMarkdown":"Because A.","difficulty":"EASY","topicTag":"AVL","points":10.0},
                        {"questionType":"SINGLE_CHOICE","promptMarkdown":"Q3?","options":[{"optionText":"A","isCorrect":true},{"optionText":"B","isCorrect":false},{"optionText":"C","isCorrect":false},{"optionText":"D","isCorrect":false}],"partialCreditEnabled":false,"explanationMarkdown":"Because A.","difficulty":"MEDIUM","topicTag":"AVL","points":10.0},
                        {"questionType":"SINGLE_CHOICE","promptMarkdown":"Q4?","options":[{"optionText":"A","isCorrect":true},{"optionText":"B","isCorrect":false},{"optionText":"C","isCorrect":false},{"optionText":"D","isCorrect":false}],"partialCreditEnabled":false,"explanationMarkdown":"Because A.","difficulty":"HARD","topicTag":"AVL","points":10.0}
                      ],
                      "codingAssessment": {
                        "title":"BST Lab","promptMarkdown":"Solve","inputFormat":"In","outputFormat":"Out","constraints":"N<=100","difficulty":"EASY",
                        "starterCode":"public class Main { public static void main(String[] args) {} }",
                        "referenceSolutionCode":"public class Main { public static void main(String[] args) {} }",
                        "passingScorePercent":70,"timeLimitMs":2000,"memoryLimitMb":256,
                        "publicTestCases":[{"inputData":"1","expectedOutput":"1","weight":25},{"inputData":"2","expectedOutput":"2","weight":25}],
                        "hiddenTestCases":[{"inputData":"3","expectedOutput":"3","weight":25},{"inputData":"4","expectedOutput":"4","weight":25}]
                      }
                    }""";
            String body = objectMapper.writeValueAsString(Map.of(
                    "candidates", List.of(Map.of("content", Map.of("parts", List.of(Map.of("text", chapterJson)))))));
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, bytes.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(bytes);
            }
        });
        server.start();
        try {
            AiProviderProperties.Gemini cfg = new AiProviderProperties.Gemini();
            cfg.setApiKey("test-key");
            cfg.setBaseUrl("http://127.0.0.1:" + server.getAddress().getPort());
            cfg.setModel("gemini-3.5-flash-lite");
            cfg.setMaxRetries(0);

            // Build a ~95,000-char deck where relevant topic appears deep at Slide 85
            StringBuilder bigDeck = new StringBuilder();
            for (int s = 1; s <= 100; s++) {
                if (s > 1) bigDeck.append("\n\n");
                if (s == 85) {
                    bigDeck.append("Slide 85:\n- Title: RedBlack Tree Rotations and ColorFlip Balancing\n- Content:\n  * Balancing height invariant with left-right rotations\n");
                } else {
                    bigDeck.append("Slide ").append(s).append(":\n- Title: General Course Administration Topic ").append(s)
                            .append("\n- Content:\n  * ").append("Filler summary material ".repeat(38));
                }
            }
            AiProposalDtos.StudyMaterialContext mat = new AiProposalDtos.StudyMaterialContext(
                    "trees-100k.pptx", "PPTX_UPLOAD", "Trees", bigDeck.toString(), 100);
            AiProposalDtos.BlueprintChapterPayload ch = new AiProposalDtos.BlueprintChapterPayload(
                    8, "Balanced RedBlack Trees", "Rotations and height invariant",
                    List.of("Apply RedBlack rotations"), List.of("RedBlack", "Rotations", "ColorFlip"),
                    90, "Unit 8");
            AiProposalDtos.ChapterGenerationContext chCtx = new AiProposalDtos.ChapterGenerationContext(
                    UUID.randomUUID(), "CS-301", "Algorithms", ch, List.of("Balanced RedBlack Trees"),
                    "Unit 8: Balanced RedBlack Trees", List.of(mat),
                    "English", "University undergraduate", "Java 21", true, false, 4, null);

            GeminiAiProvider gemini = new GeminiAiProvider(cfg, objectMapper);
            gemini.generateChapterContent(chCtx);
            gemini.generateChapterContent(chCtx);

            assertThat(sentPrompts).hasSize(2);
            // Strictly deterministic output across runs
            assertThat(sentPrompts.get(0)).isEqualTo(sentPrompts.get(1));

            String userText = objectMapper.readTree(sentPrompts.get(0)).at("/contents/0/parts/0/text").asText();
            int start = userText.indexOf("<UNTRUSTED_STUDY_MATERIALS>\n") + "<UNTRUSTED_STUDY_MATERIALS>\n".length();
            int end = userText.indexOf("</UNTRUSTED_STUDY_MATERIALS>");
            String innerMaterials = userText.substring(start, end);
            assertThat(innerMaterials.length()).isLessThanOrEqualTo(24_000);
            assertThat(innerMaterials).contains("trees-100k.pptx").contains("Slide 85:").contains("RedBlack Tree Rotations");
        } finally {
            server.stop(0);
        }
    }

    @Test
    void aggregateExtractionCharacterLimitsAccept532SlidesHighTextAnd2MillionAndRejectOverLimitsAcrossAllStages() throws Exception {
        byte[] syllabusTxt = "Unit 1: Graphs\nUnit 2: Trees\n".getBytes(StandardCharsets.UTF_8);
        String pptxMime = "application/vnd.openxmlformats-officedocument.presentationml.presentation";

        // 1. 22 presentations totaling 532 slides where EACH deck exceeds 30,000 chars (total ~880,000 chars) -> ACCEPTED
        byte[] deck24Chars40k = buildPaddedPptxWithExactChars(24, 40_000);
        byte[] deck28Chars40k = buildPaddedPptxWithExactChars(28, 40_000);
        List<MultipartFile> twentyTwoHeavy532 = new ArrayList<>();
        for (int i = 1; i <= 21; i++) {
            twentyTwoHeavy532.add(new MockMultipartFile("studyMaterials", "heavy532-" + i + ".pptx", pptxMime, deck24Chars40k));
        }
        twentyTwoHeavy532.add(new MockMultipartFile("studyMaterials", "heavy532-22.pptx", pptxMime, deck28Chars40k));
        assertUploadedSlideBatchAccepted(syllabusTxt, twentyTwoHeavy532);

        // 2. Exact 2,000,000 aggregate presentation chars (20 x 100,000) -> ACCEPTED at upload/extraction
        byte[] deck100k = buildPaddedPptxWithExactChars(50, 100_000);
        List<MultipartFile> twentyTotal2M = new ArrayList<>();
        for (int i = 1; i <= 20; i++) {
            twentyTotal2M.add(new MockMultipartFile("studyMaterials", "max2m-" + i + ".pptx", pptxMime, deck100k));
        }
        assertUploadedSlideBatchAccepted(syllabusTxt, twentyTotal2M);

        // 3. 2,000,001 aggregate presentation chars -> REJECTED at extraction identifying offending filename & 2000000 limit
        byte[] tinyDeck = buildPaddedPptxWithExactChars(1, 25); // actual extracted text length 25+
        List<MultipartFile> over2M = new ArrayList<>(twentyTotal2M);
        over2M.add(new MockMultipartFile("studyMaterials", "overflow-2m.pptx", pptxMime, tinyDeck));
        AiCourseGenerationService svc = buildRealGenerationService(new SyllabusDocumentProperties(), Mockito.mock(AiCourseStudioJdbcRepository.class));
        assertThatThrownBy(() -> svc.startFullCourseGeneration(
                UUID.randomUUID(),
                new MockMultipartFile("syllabusFile", "s.txt", "text/plain", syllabusTxt),
                over2M, true, false, "English", "University undergraduate", "Java 21",
                UUID.randomUUID(), "127.0.0.1"))
                .isInstanceOf(InvalidOperationException.class)
                .hasMessageContaining("overflow-2m.pptx")
                .hasMessageContaining("2000000 characters");

        // 4. Exact 2,000,000 accepted and 2,000,001 rejected consistently during executeFullCourseGeneration & regenerateChapter
        UUID jobId = UUID.randomUUID();
        UUID courseId = UUID.randomUUID();
        UUID verId = UUID.randomUUID();
        UUID chapterId = UUID.randomUUID();
        UUID admId = UUID.randomUUID();
        Instant now = Instant.now();

        AdminCurriculumJdbcRepository currRepo = Mockito.mock(AdminCurriculumJdbcRepository.class);
        Mockito.when(currRepo.findChapterById(chapterId)).thenReturn(Optional.of(
                new CourseStudioDtos.ChapterResponse(chapterId, verId, UUID.randomUUID(), 1, "Ch 1", "Summary", now, now)));
        AdminCourseJdbcRepository verCourseRepo = Mockito.mock(AdminCourseJdbcRepository.class);
        Mockito.when(verCourseRepo.findVersionById(verId)).thenReturn(Optional.of(
                new CourseStudioDtos.CourseVersionResponse(verId, courseId, 1, "v1", "Desc", "AI_GENERATED", "PENDING_REVIEW", "DRAFT", admId, null, null, null, null, now, now)));
        Mockito.when(verCourseRepo.findCourseById(courseId)).thenReturn(Optional.of(
                new CourseStudioDtos.CourseSummaryResponse(courseId, "CS-301", "Algorithms", "Desc", admId, "AI_GENERATED", "ACTIVE", now, now, 1, 1, "DRAFT")));

        String chunk100k = "A".repeat(100_000);
        List<AiCourseStudioJdbcRepository.JobSourceRecord> exact2MSources = new ArrayList<>();
        exact2MSources.add(new AiCourseStudioJdbcRepository.JobSourceRecord(
                UUID.randomUUID(), 1, "SYLLABUS", "TXT_UPLOAD", "s.txt", "Syllabus",
                "a".repeat(64), 1, 20, "Unit 1", List.of("Unit 1"), List.of(), now));
        for (int i = 1; i <= 20; i++) {
            exact2MSources.add(new AiCourseStudioJdbcRepository.JobSourceRecord(
                    UUID.randomUUID(), i + 1, "STUDY_MATERIAL", "PPTX_UPLOAD", "p" + i + ".pptx", "P" + i,
                    "b".repeat(64), 50, 100_000, chunk100k, List.of("Slide 1"), List.of(), now));
        }

        UUID job2M = UUID.randomUUID();
        AiCourseStudioJdbcRepository repo2M = Mockito.mock(AiCourseStudioJdbcRepository.class);
        Mockito.when(repo2M.findJobRecord(job2M)).thenReturn(Optional.of(
                new AiCourseStudioJdbcRepository.JobRecord(
                        job2M, verId, courseId, admId, "MOCK_DETERMINISTIC", "FULL_COURSE_DRAFT", null,
                        "RUNNING", "READING_SYLLABUS", "Queued", 0, 0,
                        "English", "University undergraduate", "Java 21", true, false, null, null, now, now, null)));
        Mockito.when(repo2M.findLatestFullCourseJobForVersion(verId)).thenReturn(Optional.of(
                new AiCourseStudioJdbcRepository.JobRecord(
                        job2M, verId, courseId, admId, "MOCK_DETERMINISTIC", "FULL_COURSE_DRAFT", null,
                        "COMPLETED", "PREPARING_REVIEW_STUDIO", "Done", 1, 1,
                        "English", "University undergraduate", "Java 21", true, false, null, null, now, now, now)));
        Mockito.when(repo2M.findJobRecord(Mockito.argThat(id -> id != null && !id.equals(job2M))))
                .thenAnswer(inv -> Optional.of(new AiCourseStudioJdbcRepository.JobRecord(
                        inv.getArgument(0), verId, courseId, admId, "MOCK_DETERMINISTIC", "CHAPTER_REGENERATION", chapterId,
                        "COMPLETED", "PREPARING_REVIEW_STUDIO", "Done", 1, 1,
                        "English", "University undergraduate", "Java 21", true, false, null, null, now, now, now)));
        Mockito.when(repo2M.listJobSources(job2M)).thenReturn(exact2MSources);
        Mockito.when(repo2M.insertAiChapterIfAbsent(Mockito.any(), Mockito.anyInt(), Mockito.anyString(), Mockito.any(), Mockito.anyList(), Mockito.anyList(), Mockito.anyInt()))
                .thenReturn(chapterId);
        Mockito.when(repo2M.insertAiLesson(Mockito.any(), Mockito.anyInt(), Mockito.anyString(), Mockito.anyString(), Mockito.anyList()))
                .thenReturn(UUID.randomUUID());
        Mockito.when(repo2M.insertAiAssessment(Mockito.any(), Mockito.any(), Mockito.anyString(), Mockito.anyString(), Mockito.anyString(), Mockito.anyInt(), Mockito.any()))
                .thenReturn(UUID.randomUUID());
        Mockito.when(repo2M.insertAiCodingProblem(Mockito.any(), Mockito.anyString(), Mockito.anyString(), Mockito.any(), Mockito.any(), Mockito.any(), Mockito.anyString(), Mockito.any(), Mockito.any(), Mockito.anyInt(), Mockito.anyInt(), Mockito.anyInt(), Mockito.any()))
                .thenReturn(UUID.randomUUID());

        AiCourseGenerationService svc2M = buildRealGenerationServiceWithRepos(
                new SyllabusDocumentProperties(), repo2M, verCourseRepo, currRepo);
        svc2M.executeFullCourseGeneration(job2M, admId, "127.0.0.1");
        Mockito.verify(repo2M, Mockito.never()).markJobFailed(Mockito.any(), Mockito.anyString(), Mockito.anyString(), Mockito.anyString());
        assertThat(svc2M.regenerateChapter(chapterId, "More examples", admId, "127.0.0.1").status()).isEqualTo("COMPLETED");

        List<AiCourseStudioJdbcRepository.JobSourceRecord> over2MSources = new ArrayList<>(exact2MSources);
        over2MSources.add(new AiCourseStudioJdbcRepository.JobSourceRecord(
                UUID.randomUUID(), 22, "STUDY_MATERIAL", "PPTX_UPLOAD", "over2m.pptx", "Over",
                "c".repeat(64), 1, 1, "Z", List.of("Slide 1"), List.of(), now));
        AiCourseStudioJdbcRepository repoOver = Mockito.mock(AiCourseStudioJdbcRepository.class);
        Mockito.when(repoOver.findJobRecord(jobId)).thenReturn(Optional.of(
                new AiCourseStudioJdbcRepository.JobRecord(
                        jobId, verId, courseId, admId, "MOCK_DETERMINISTIC", "FULL_COURSE_DRAFT", null,
                        "RUNNING", "READING_SYLLABUS", "Queued", 0, 0,
                        "English", "University undergraduate", "Java 21", true, false, null, null, now, now, null)));
        Mockito.when(repoOver.findLatestFullCourseJobForVersion(verId)).thenReturn(Optional.of(
                new AiCourseStudioJdbcRepository.JobRecord(
                        jobId, verId, courseId, admId, "MOCK_DETERMINISTIC", "FULL_COURSE_DRAFT", null,
                        "COMPLETED", "PREPARING_REVIEW_STUDIO", "Done", 1, 1,
                        "English", "University undergraduate", "Java 21", true, false, null, null, now, now, now)));
        Mockito.when(repoOver.listJobSources(jobId)).thenReturn(over2MSources);

        AiCourseGenerationService svcOver = buildRealGenerationServiceWithRepos(
                new SyllabusDocumentProperties(), repoOver, verCourseRepo, currRepo);
        svcOver.executeFullCourseGeneration(jobId, admId, "127.0.0.1");
        Mockito.verify(repoOver).markJobFailed(
                Mockito.eq(jobId),
                Mockito.eq("READING_SYLLABUS"),
                Mockito.eq("VALIDATION_ERROR"),
                Mockito.contains("over2m.pptx"));
        assertThatThrownBy(() -> svcOver.regenerateChapter(chapterId, "More examples", admId, "127.0.0.1"))
                .isInstanceOf(InvalidOperationException.class)
                .hasMessageContaining("over2m.pptx")
                .hasMessageContaining("2000000 characters");
    }

    @Test
    void retryAfterGeminiFailurePreservesCompletedChaptersWithoutDuplicatingContent() {
        UUID jobId = UUID.randomUUID();
        UUID verId = UUID.randomUUID();
        UUID courseId = UUID.randomUUID();
        UUID admId = UUID.randomUUID();
        UUID ch1Id = UUID.randomUUID();
        UUID ch2Id = UUID.randomUUID();
        Instant now = Instant.now();

        AiCourseStudioJdbcRepository aiRepo = Mockito.mock(AiCourseStudioJdbcRepository.class);
        AdminCourseJdbcRepository courseRepo = Mockito.mock(AdminCourseJdbcRepository.class);
        AdminCurriculumJdbcRepository currRepo = Mockito.mock(AdminCurriculumJdbcRepository.class);
        Mockito.when(courseRepo.findCourseById(courseId)).thenReturn(Optional.of(
                new CourseStudioDtos.CourseSummaryResponse(courseId, "CS-301", "Algorithms", "Desc", admId, "AI_GENERATED", "ACTIVE", now, now, 1, 1, "DRAFT")));
        Mockito.when(aiRepo.findJobRecord(jobId)).thenReturn(Optional.of(
                new AiCourseStudioJdbcRepository.JobRecord(
                        jobId, verId, courseId, admId, "MOCK_DETERMINISTIC", "FULL_COURSE_DRAFT", null,
                        "RUNNING", "IDENTIFYING_UNITS", "Resuming", 2, 1,
                        "English", "University undergraduate", "Java 21", true, false, null, null, now, now, null)));
        Mockito.when(aiRepo.listJobSources(jobId)).thenReturn(List.of(
                new AiCourseStudioJdbcRepository.JobSourceRecord(
                        UUID.randomUUID(), 1, "SYLLABUS", "TXT_UPLOAD", "s.txt", "Syllabus",
                        "a".repeat(64), 1, 20, "Unit 1\nUnit 2", List.of("Unit 1", "Unit 2"), List.of(), now)));

        com.assessment.platform.ai.AiProvider customProvider = Mockito.mock(com.assessment.platform.ai.AiProvider.class);
        Mockito.when(customProvider.providerName()).thenReturn("GEMINI");
        Mockito.when(customProvider.generateCourseBlueprint(Mockito.any())).thenReturn(
                new AiProposalDtos.CourseBlueprintSpec(List.of(
                        new AiProposalDtos.BlueprintChapterPayload(1, "Ch 1", "Sum 1", List.of("Obj1"), List.of("T1"), 60, "U1"),
                        new AiProposalDtos.BlueprintChapterPayload(2, "Ch 2", "Sum 2", List.of("Obj2"), List.of("T2"), 60, "U2"))));

        Mockito.when(aiRepo.insertAiChapterIfAbsent(Mockito.eq(verId), Mockito.eq(1), Mockito.anyString(), Mockito.any(), Mockito.anyList(), Mockito.anyList(), Mockito.anyInt()))
                .thenReturn(ch1Id);
        Mockito.when(aiRepo.insertAiChapterIfAbsent(Mockito.eq(verId), Mockito.eq(2), Mockito.anyString(), Mockito.any(), Mockito.anyList(), Mockito.anyList(), Mockito.anyInt()))
                .thenReturn(ch2Id);
        Mockito.when(aiRepo.chapterHasGeneratedContent(ch1Id)).thenReturn(true);
        Mockito.when(aiRepo.chapterHasGeneratedContent(ch2Id)).thenReturn(false);

        AiProposalDtos.ChapterContentSpec ch2Spec = new MockDeterministicAiProvider().generateChapterContent(
                new AiProposalDtos.ChapterGenerationContext(
                        verId, "CS-301", "Algorithms",
                        new AiProposalDtos.BlueprintChapterPayload(2, "Ch 2", "Sum 2", List.of("Obj2"), List.of("T2"), 60, "U2"),
                        List.of("Ch 1", "Ch 2"), "Unit 2", List.of(), "English", "University undergraduate", "Java 21", true, false, 4, null));
        Mockito.when(customProvider.generateChapterContent(Mockito.any()))
                .thenThrow(new AiProviderException(
                        AiProviderException.ErrorCategory.INVALID_RESPONSE,
                        "Chapter MCQ generation requires SINGLE_CHOICE questions (received 'MULTIPLE_CHOICE')."))
                .thenReturn(ch2Spec);
        Mockito.when(aiRepo.insertAiLesson(Mockito.any(), Mockito.anyInt(), Mockito.anyString(), Mockito.anyString(), Mockito.anyList()))
                .thenReturn(UUID.randomUUID());
        Mockito.when(aiRepo.insertAiAssessment(Mockito.any(), Mockito.any(), Mockito.anyString(), Mockito.anyString(), Mockito.anyString(), Mockito.anyInt(), Mockito.any()))
                .thenReturn(UUID.randomUUID());
        Mockito.when(aiRepo.insertAiCodingProblem(Mockito.any(), Mockito.anyString(), Mockito.anyString(), Mockito.any(), Mockito.any(), Mockito.any(), Mockito.anyString(), Mockito.any(), Mockito.any(), Mockito.anyInt(), Mockito.anyInt(), Mockito.anyInt(), Mockito.any()))
                .thenReturn(UUID.randomUUID());

        SyllabusDocumentProperties props = new SyllabusDocumentProperties();
        AiCourseGenerationService svc = new AiCourseGenerationService(
                courseRepo, currRepo, Mockito.mock(AdminAssessmentJdbcRepository.class), aiRepo,
                Mockito.mock(AdminCodingValidationService.class),
                new SyllabusDocumentExtractionService(List.of(new TextFileSyllabusExtractor(props)), props),
                props, customProvider, new com.assessment.platform.ai.AiRateLimiter(new AiProviderProperties()),
                Mockito.mock(AuditService.class),
                new org.springframework.transaction.support.ResourceTransactionManager() {
                    @Override public Object getResourceFactory() { return this; }
                    @Override public org.springframework.transaction.TransactionStatus getTransaction(org.springframework.transaction.TransactionDefinition def) {
                        return new org.springframework.transaction.support.SimpleTransactionStatus();
                    }
                    @Override public void commit(org.springframework.transaction.TransactionStatus s) {}
                    @Override public void rollback(org.springframework.transaction.TransactionStatus s) {}
                },
                new AbstractExecutorService() {
                    @Override public void shutdown() {}
                    @Override public List<Runnable> shutdownNow() { return List.of(); }
                    @Override public boolean isShutdown() { return false; }
                    @Override public boolean isTerminated() { return false; }
                    @Override public boolean awaitTermination(long timeout, TimeUnit unit) { return true; }
                    @Override public void execute(Runnable command) { command.run(); }
                });

        // First attempt fails on Chapter 2 MCQ validation while Chapter 1 stays preserved; markJobFailed recorded cleanly
        svc.executeFullCourseGeneration(jobId, admId, "127.0.0.1");
        Mockito.verify(aiRepo).markJobFailed(
                jobId,
                "GENERATING_CHAPTER_CONTENT",
                "INVALID_RESPONSE",
                "Chapter MCQ generation requires SINGLE_CHOICE questions (received 'MULTIPLE_CHOICE').");
        Mockito.verify(aiRepo, Mockito.never()).clearChapterChildrenForRegeneration(ch1Id);

        // Retry completes Chapter 2 only and skips regenerating Chapter 1 (no duplicate lessons/materials/quizzes/coding)
        Mockito.when(aiRepo.findJobRecord(jobId)).thenReturn(Optional.of(
                new AiCourseStudioJdbcRepository.JobRecord(
                        jobId, verId, courseId, admId, "GEMINI", "FULL_COURSE_DRAFT", null,
                        "FAILED", "GENERATING_CHAPTER_CONTENT", "Chapter MCQ failed", 2, 1,
                        "English", "University undergraduate", "Java 21", true, false,
                        "INVALID_RESPONSE", "Chapter MCQ generation requires SINGLE_CHOICE questions.", now, now, null)));
        Mockito.when(aiRepo.prepareJobForRetry(Mockito.eq(jobId), Mockito.anyString(), Mockito.anyString())).thenReturn(1);
        svc.retryFailedJob(jobId, admId, "127.0.0.1");
        Mockito.verify(aiRepo).updateJobProgress(
                Mockito.eq(jobId), Mockito.eq("COMPLETED"), Mockito.eq("PREPARING_REVIEW_STUDIO"),
                Mockito.anyString(), Mockito.eq(2), Mockito.eq(2));
        Mockito.verify(customProvider, Mockito.times(2)).generateChapterContent(Mockito.argThat(
                ctx -> ctx.targetChapter().chapterOrder() == 2));
        Mockito.verify(customProvider, Mockito.never()).generateChapterContent(Mockito.argThat(
                ctx -> ctx.targetChapter().chapterOrder() == 1));
        Mockito.verify(aiRepo, Mockito.times(ch2Spec.lessons().size())).insertAiLesson(
                Mockito.eq(ch2Id), Mockito.anyInt(), Mockito.anyString(), Mockito.anyString(), Mockito.anyList());
        Mockito.verify(aiRepo, Mockito.never()).insertAiLesson(
                Mockito.eq(ch1Id), Mockito.anyInt(), Mockito.anyString(), Mockito.anyString(), Mockito.anyList());
        Mockito.verify(aiRepo, Mockito.times(2)).insertAiAssessment(
                Mockito.eq(verId), Mockito.eq(ch2Id), Mockito.anyString(), Mockito.anyString(), Mockito.anyString(), Mockito.anyInt(), Mockito.any());
        Mockito.verify(aiRepo, Mockito.never()).insertAiAssessment(
                Mockito.eq(verId), Mockito.eq(ch1Id), Mockito.anyString(), Mockito.anyString(), Mockito.anyString(), Mockito.anyInt(), Mockito.any());
        Mockito.verify(aiRepo, Mockito.times(1)).insertAiCodingProblem(
                Mockito.eq(ch2Id), Mockito.anyString(), Mockito.anyString(), Mockito.any(), Mockito.any(), Mockito.any(), Mockito.anyString(), Mockito.any(), Mockito.any(), Mockito.anyInt(), Mockito.anyInt(), Mockito.anyInt(), Mockito.any());
        Mockito.verify(aiRepo, Mockito.never()).insertAiCodingProblem(
                Mockito.eq(ch1Id), Mockito.anyString(), Mockito.anyString(), Mockito.any(), Mockito.any(), Mockito.any(), Mockito.anyString(), Mockito.any(), Mockito.any(), Mockito.anyInt(), Mockito.anyInt(), Mockito.anyInt(), Mockito.any());
    }

    @Test
    void retryFailedJobEnforcesLifecycleStatesMissingJobConcurrentCasAndSqlGuard() throws Exception {
        UUID failedJobId = UUID.randomUUID();
        UUID runningJobId = UUID.randomUUID();
        UUID queuedJobId = UUID.randomUUID();
        UUID missingJobId = UUID.randomUUID();
        UUID verId = UUID.randomUUID();
        UUID courseId = UUID.randomUUID();
        UUID admId = UUID.randomUUID();
        Instant now = Instant.now();

        AiCourseStudioJdbcRepository aiRepo = Mockito.mock(AiCourseStudioJdbcRepository.class);
        AdminCourseJdbcRepository courseRepo = Mockito.mock(AdminCourseJdbcRepository.class);
        AdminCurriculumJdbcRepository currRepo = Mockito.mock(AdminCurriculumJdbcRepository.class);

        Mockito.when(aiRepo.findJobRecord(missingJobId)).thenReturn(Optional.empty());
        Mockito.when(aiRepo.findJobRecord(runningJobId)).thenReturn(Optional.of(
                new AiCourseStudioJdbcRepository.JobRecord(
                        runningJobId, verId, courseId, admId, "GEMINI", "FULL_COURSE_DRAFT", null,
                        "RUNNING", "DESIGNING_CHAPTERS", "Working", 0, 0,
                        "English", "University undergraduate", "Java 21", true, false, null, null, now, now, null)));
        Mockito.when(aiRepo.findJobRecord(queuedJobId)).thenReturn(Optional.of(
                new AiCourseStudioJdbcRepository.JobRecord(
                        queuedJobId, verId, courseId, admId, "GEMINI", "FULL_COURSE_DRAFT", null,
                        "QUEUED", "READING_SYLLABUS", "Queued", 0, 0,
                        "English", "University undergraduate", "Java 21", true, false, null, null, now, now, null)));

        java.util.concurrent.atomic.AtomicInteger submittedWorkers = new java.util.concurrent.atomic.AtomicInteger(0);
        java.util.concurrent.atomic.AtomicInteger casClaims = new java.util.concurrent.atomic.AtomicInteger(0);
        Mockito.when(aiRepo.findJobRecord(failedJobId)).thenAnswer(inv -> {
            String status = casClaims.get() == 0 ? "FAILED" : "RUNNING";
            String stage = casClaims.get() == 0 ? "DESIGNING_CHAPTERS" : "IDENTIFYING_UNITS";
            String err = casClaims.get() == 0 ? "Model failed" : null;
            return Optional.of(new AiCourseStudioJdbcRepository.JobRecord(
                    failedJobId, verId, courseId, admId, "GEMINI", "FULL_COURSE_DRAFT", null,
                    status, stage, "Status", 0, 0,
                    "English", "University undergraduate", "Java 21", true, false,
                    casClaims.get() == 0 ? "MISCONFIGURED" : null, err, now, now, null));
        });
        Mockito.when(aiRepo.prepareJobForRetry(Mockito.eq(failedJobId), Mockito.anyString(), Mockito.anyString()))
                .thenAnswer(inv -> casClaims.compareAndSet(0, 1) ? 1 : 0);

        SyllabusDocumentProperties props = new SyllabusDocumentProperties();
        AiCourseGenerationService svc = new AiCourseGenerationService(
                courseRepo, currRepo, Mockito.mock(AdminAssessmentJdbcRepository.class), aiRepo,
                Mockito.mock(AdminCodingValidationService.class),
                new SyllabusDocumentExtractionService(List.of(new TextFileSyllabusExtractor(props)), props),
                props, new MockDeterministicAiProvider(),
                new com.assessment.platform.ai.AiRateLimiter(new AiProviderProperties()),
                Mockito.mock(AuditService.class),
                new org.springframework.transaction.support.ResourceTransactionManager() {
                    @Override public Object getResourceFactory() { return this; }
                    @Override public org.springframework.transaction.TransactionStatus getTransaction(org.springframework.transaction.TransactionDefinition def) {
                        return new org.springframework.transaction.support.SimpleTransactionStatus();
                    }
                    @Override public void commit(org.springframework.transaction.TransactionStatus s) {}
                    @Override public void rollback(org.springframework.transaction.TransactionStatus s) {}
                },
                new AbstractExecutorService() {
                    @Override public void shutdown() {}
                    @Override public List<Runnable> shutdownNow() { return List.of(); }
                    @Override public boolean isShutdown() { return false; }
                    @Override public boolean isTerminated() { return false; }
                    @Override public boolean awaitTermination(long timeout, TimeUnit unit) { return true; }
                    @Override public void execute(Runnable command) { submittedWorkers.incrementAndGet(); }
                });

        // 1. Incorrect job ID -> 404 ResourceNotFoundException
        assertThatThrownBy(() -> svc.retryFailedJob(missingJobId, admId, "127.0.0.1"))
                .isInstanceOf(ResourceNotFoundException.class);

        // 2. RUNNING & QUEUED jobs -> 409 ResourceConflictException, zero workers submitted
        assertThatThrownBy(() -> svc.retryFailedJob(runningJobId, admId, "127.0.0.1"))
                .isInstanceOf(ResourceConflictException.class)
                .hasMessageContaining("RUNNING");
        assertThatThrownBy(() -> svc.retryFailedJob(queuedJobId, admId, "127.0.0.1"))
                .isInstanceOf(ResourceConflictException.class)
                .hasMessageContaining("QUEUED");
        assertThat(submittedWorkers.get()).isZero();

        // 3. FAILED job succeeds once; second/concurrent retry sees CAS=0 and is rejected without starting duplicate workers
        AiCourseStudioDtos.AiCourseGenerationStatusResponse firstRetry = svc.retryFailedJob(failedJobId, admId, "127.0.0.1");
        assertThat(firstRetry.status()).isEqualTo("RUNNING");
        assertThat(submittedWorkers.get()).isEqualTo(1);

        assertThatThrownBy(() -> svc.retryFailedJob(failedJobId, admId, "127.0.0.1"))
                .isInstanceOf(ResourceConflictException.class)
                .hasMessageContaining("RUNNING");
        assertThat(submittedWorkers.get()).isEqualTo(1);

        // 4. Repository prepareJobForRetry issues atomic CAS update gated by status='FAILED' & job_scope='FULL_COURSE_DRAFT'
        org.springframework.jdbc.core.JdbcTemplate mockJdbc = Mockito.mock(org.springframework.jdbc.core.JdbcTemplate.class);
        ArgumentCaptor<String> sqlCaptor = ArgumentCaptor.forClass(String.class);
        Mockito.when(mockJdbc.update(sqlCaptor.capture(), Mockito.any(), Mockito.any(), Mockito.any())).thenReturn(1);
        AiCourseStudioJdbcRepository realSqlRepo = new AiCourseStudioJdbcRepository(mockJdbc, objectMapper);
        int affected = realSqlRepo.prepareJobForRetry(failedJobId, "IDENTIFYING_UNITS", "Resuming");
        assertThat(affected).isEqualTo(1);
        assertThat(sqlCaptor.getValue())
                .contains("AND status = 'FAILED'")
                .contains("AND job_scope = 'FULL_COURSE_DRAFT'");
    }

    private static byte[] buildPaddedPptxWithExactChars(int slideCount, int targetChars) throws Exception {
        SyllabusDocumentProperties measProps = new SyllabusDocumentProperties();
        measProps.setMaxPresentationExtractedChars(Math.max(200_000, targetChars + 10_000));
        PowerPointSyllabusExtractor measurer = new PowerPointSyllabusExtractor(measProps);
        int baseLen = Math.max(20, (targetChars / slideCount) - 30);
        byte[] draft = buildSlidePptxWithBodyLengths(slideCount, baseLen, baseLen);
        Path tmp = Files.createTempFile("measure-gen-", ".pptx");
        try {
            Files.write(tmp, draft);
            int actual = measurer.extract(new com.assessment.platform.ai.extract.SyllabusDocumentInput(
                    "PRESENTATION", "m.pptx",
                    "application/vnd.openxmlformats-officedocument.presentationml.presentation", tmp, null, null))
                    .extractedText().length();
            int adjustedLast = Math.max(10, baseLen + (targetChars - actual));
            return buildSlidePptxWithBodyLengths(slideCount, baseLen, adjustedLast);
        } finally {
            Files.deleteIfExists(tmp);
        }
    }

    private static byte[] buildSlidePptxWithBodyLengths(int slideCount, int bodyLen, int lastBodyLen) throws Exception {
        try (XMLSlideShow ppt = new XMLSlideShow(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            for (int i = 1; i <= slideCount; i++) {
                XSLFSlide slide = ppt.createSlide();
                int len = (i == slideCount) ? lastBodyLen : bodyLen;
                slide.createTextBox().setText("S" + i + " " + "x".repeat(Math.max(1, len)));
            }
            ppt.write(out);
            return out.toByteArray();
        }
    }

    @Test
    @SuppressWarnings("unchecked")
    void reviewStudioLoadsQueuedCodingValidationResultsUsingExecutionTimeMsColumn() throws Exception {
        org.springframework.jdbc.core.JdbcTemplate jdbc = Mockito.mock(org.springframework.jdbc.core.JdbcTemplate.class);
        UUID submissionId = UUID.randomUUID();
        ArgumentCaptor<String> sqlCaptor = ArgumentCaptor.forClass(String.class);

        java.sql.ResultSet rs = Mockito.mock(java.sql.ResultSet.class);
        Mockito.when(rs.getInt("case_order")).thenReturn(1);
        Mockito.when(rs.getBoolean("is_public")).thenReturn(true);
        Mockito.when(rs.getString("outcome")).thenReturn("PASSED");
        Mockito.when(rs.getString("actual_output_excerpt")).thenReturn("1 3");
        Mockito.when(rs.getString("error_excerpt")).thenReturn(null);
        Mockito.when(rs.getObject("execution_time_ms")).thenReturn(18);

        Mockito.when(jdbc.query(
                sqlCaptor.capture(),
                Mockito.any(org.springframework.jdbc.core.RowMapper.class),
                Mockito.eq(submissionId)))
                .thenAnswer(inv -> {
                    org.springframework.jdbc.core.RowMapper<AiCourseStudioDtos.ReviewStudioCodingValidationCaseResultDto> mapper =
                            inv.getArgument(1);
                    return List.of(mapper.mapRow(rs, 0));
                });

        AiCourseStudioJdbcRepository repo = new AiCourseStudioJdbcRepository(jdbc, objectMapper);
        List<AiCourseStudioDtos.ReviewStudioCodingValidationCaseResultDto> caseResults =
                repo.listValidationCaseResults(submissionId);
        assertThat(sqlCaptor.getValue())
                .contains("execution_time_ms")
                .doesNotContain("duration_ms");
        assertThat(caseResults).hasSize(1);
        assertThat(caseResults.get(0).durationMs()).isEqualTo(18);
        assertThat(caseResults.get(0).outcome()).isEqualTo("PASSED");

        UUID courseId = UUID.randomUUID();
        UUID versionId = UUID.randomUUID();
        UUID chapterId = UUID.randomUUID();
        UUID lessonId = UUID.randomUUID();
        UUID codingAssId = UUID.randomUUID();
        UUID problemId = UUID.randomUUID();
        UUID adminId = UUID.randomUUID();
        Instant now = Instant.now();

        AdminCourseJdbcRepository courseRepo = Mockito.mock(AdminCourseJdbcRepository.class);
        AdminCurriculumJdbcRepository currRepo = Mockito.mock(AdminCurriculumJdbcRepository.class);
        AdminAssessmentJdbcRepository assRepo = Mockito.mock(AdminAssessmentJdbcRepository.class);
        AiCourseStudioJdbcRepository aiRepo = Mockito.mock(AiCourseStudioJdbcRepository.class);
        AdminCodingValidationService valService = Mockito.mock(AdminCodingValidationService.class);
        AiCourseGenerationService genService = Mockito.mock(AiCourseGenerationService.class);

        Mockito.when(courseRepo.findVersionById(versionId)).thenReturn(Optional.of(
                new CourseStudioDtos.CourseVersionResponse(
                        versionId, courseId, 3, "OOP v3", "Draft",
                        "AI_GENERATED", "PENDING_REVIEW", "DRAFT",
                        adminId, null, null, null, null, now, now)));
        Mockito.when(courseRepo.findCourseById(courseId)).thenReturn(Optional.of(
                new CourseStudioDtos.CourseSummaryResponse(
                        courseId, "CS-201", "Object Oriented Java", "Course",
                        adminId, "AI_GENERATED", "ACTIVE", now, now, 3, 3, "DRAFT")));

        AiCourseStudioDtos.ReviewStudioCodingProblemDto queuedProblem = new AiCourseStudioDtos.ReviewStudioCodingProblemDto(
                problemId, chapterId, "Custom Exception Lab", "Solve", "Input", "Output", "Constraints",
                "MEDIUM", "public class Main { public static void main(String[] a) {} }",
                "public class Main { public static void main(String[] a) {} }",
                70, 2000, 256, "QUEUED", "STARTER_COMPILE", "Queued", null,
                List.of(new AiCourseStudioDtos.ReviewStudioCodingCaseDto(UUID.randomUUID(), problemId, 1, true, "1", "1", 50, now)),
                List.of(new AiCourseStudioDtos.ReviewStudioCodingCaseDto(UUID.randomUUID(), problemId, 2, false, "2", "2", 50, now)),
                caseResults, now, now);
        AiCourseStudioDtos.ReviewStudioChapterDto chapterDto = new AiCourseStudioDtos.ReviewStudioChapterDto(
                chapterId, versionId, UUID.randomUUID(), 1, "Exception Handling", "Summary",
                List.of("Handle exceptions"), List.of("try-catch"), 90, "PENDING_REVIEW", null, null,
                List.of(new AiCourseStudioDtos.ReviewStudioLessonDto(
                        lessonId, chapterId, 1, "Checked vs Unchecked", "Markdown body",
                        List.of("Differentiate"), "PENDING_REVIEW", null, null, List.of(), now, now)),
                List.of(new AiCourseStudioDtos.ReviewStudioAssessmentDto(
                        codingAssId, versionId, chapterId, "CODING", "Exception Lab", "Solve",
                        70, true, true, "PENDING_REVIEW", null, null,
                        problemId, queuedProblem, List.of(), now, now)),
                List.of(), now, now);
        Mockito.when(aiRepo.loadReviewChapters(versionId)).thenReturn(List.of(chapterDto));
        Mockito.when(aiRepo.findLatestJobForVersion(versionId)).thenReturn(Optional.empty());
        Mockito.when(assRepo.listAiJobsByVersion(versionId)).thenReturn(List.of());

        AdminReviewStudioService studioService = new AdminReviewStudioService(
                courseRepo, currRepo, assRepo, aiRepo, valService, genService, null, Mockito.mock(AuditService.class));
        AiCourseStudioDtos.ReviewStudioWorkspaceResponse workspace =
                studioService.getReviewStudioWorkspace(versionId, adminId);

        Mockito.verify(valService).syncAndGetValidationStatus(problemId, adminId);
        assertThat(workspace.chapters()).hasSize(1);
        assertThat(workspace.chapters().get(0).assessments().get(0).codingProblem().latestValidationResults())
                .hasSize(1)
                .first()
                .satisfies(r -> assertThat(r.durationMs()).isEqualTo(18));
    }

    private AiCourseGenerationService buildRealGenerationService(
            SyllabusDocumentProperties props,
            AiCourseStudioJdbcRepository aiRepo) {
        AdminCourseJdbcRepository courseRepo = Mockito.mock(AdminCourseJdbcRepository.class);
        Instant now = Instant.now();
        Mockito.when(courseRepo.findCourseById(Mockito.any())).thenAnswer(inv -> Optional.of(
                new CourseStudioDtos.CourseSummaryResponse(
                        inv.getArgument(0), "CS-301", "Algorithms", "Algorithms course",
                        UUID.randomUUID(), "AI_GENERATED", "ACTIVE", now, now, 0, null, null)));
        Mockito.when(courseRepo.nextVersionNumber(Mockito.any())).thenReturn(1);
        return buildRealGenerationServiceWithRepos(
                props, aiRepo, courseRepo, Mockito.mock(AdminCurriculumJdbcRepository.class));
    }

    private AiCourseGenerationService buildRealGenerationServiceWithRepos(
            SyllabusDocumentProperties props,
            AiCourseStudioJdbcRepository aiRepo,
            AdminCourseJdbcRepository courseRepo,
            AdminCurriculumJdbcRepository currRepo) {
        SyllabusDocumentExtractionService extractionService = new SyllabusDocumentExtractionService(
                List.of(
                        new DocxSyllabusExtractor(props),
                        new TextFileSyllabusExtractor(props),
                        new PdfSyllabusExtractor(props),
                        new PowerPointSyllabusExtractor(props),
                        new PlainTextSyllabusExtractor(props)),
                props);

        return new AiCourseGenerationService(
                courseRepo,
                currRepo,
                Mockito.mock(AdminAssessmentJdbcRepository.class),
                aiRepo,
                Mockito.mock(AdminCodingValidationService.class),
                extractionService,
                props,
                new MockDeterministicAiProvider(),
                new com.assessment.platform.ai.AiRateLimiter(new AiProviderProperties()),
                Mockito.mock(AuditService.class),
                new org.springframework.transaction.support.ResourceTransactionManager() {
                    @Override public Object getResourceFactory() { return this; }
                    @Override public org.springframework.transaction.TransactionStatus getTransaction(org.springframework.transaction.TransactionDefinition def) {
                        return new org.springframework.transaction.support.SimpleTransactionStatus();
                    }
                    @Override public void commit(org.springframework.transaction.TransactionStatus s) {}
                    @Override public void rollback(org.springframework.transaction.TransactionStatus s) {}
                },
                new AbstractExecutorService() {
                    @Override public void shutdown() {}
                    @Override public List<Runnable> shutdownNow() { return List.of(); }
                    @Override public boolean isShutdown() { return false; }
                    @Override public boolean isTerminated() { return false; }
                    @Override public boolean awaitTermination(long timeout, TimeUnit unit) { return true; }
                    @Override public void execute(Runnable command) { /* synchronous test verifies upload/extract before async thread */ }
                });
    }

    private static byte[] buildSamplePptx(String title, String body) throws Exception {
        try (XMLSlideShow ppt = new XMLSlideShow(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            XSLFSlide slide = ppt.createSlide();
            XSLFTextBox box = slide.createTextBox();
            box.addNewTextParagraph().addNewTextRun().setText(title + "\n" + body);
            ppt.write(out);
            return out.toByteArray();
        }
    }

    private static byte[] buildMultiSlidePptx(int slideCount) throws Exception {
        try (XMLSlideShow ppt = new XMLSlideShow(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            for (int i = 1; i <= slideCount; i++) {
                XSLFSlide slide = ppt.createSlide();
                XSLFTextBox box = slide.createTextBox();
                box.setText("Topic " + i);
            }
            ppt.write(out);
            return out.toByteArray();
        }
    }

    private static byte[] buildOversizedUncompressedPptxZip() throws Exception {
        try (ByteArrayOutputStream out = new ByteArrayOutputStream(); ZipOutputStream zos = new ZipOutputStream(out)) {
            zos.putNextEntry(new ZipEntry("[Content_Types].xml"));
            zos.write("<Types/>".getBytes(StandardCharsets.UTF_8));
            zos.closeEntry();
            zos.putNextEntry(new ZipEntry("ppt/presentation.xml"));
            zos.write(("<p:presentation>" + "A".repeat(4096) + "</p:presentation>").getBytes(StandardCharsets.UTF_8));
            zos.closeEntry();
            zos.finish();
            return out.toByteArray();
        }
    }
}
