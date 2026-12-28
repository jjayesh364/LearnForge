package com.assessment.platform;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.assessment.platform.ai.AiProposalDtos;
import com.assessment.platform.ai.AiProposalValidator;
import com.assessment.platform.ai.AiProvider;
import com.assessment.platform.ai.AiProviderException;
import com.assessment.platform.ai.AiProviderProperties;
import com.assessment.platform.ai.AiRateLimiter;
import com.assessment.platform.ai.GeminiAiProvider;
import com.assessment.platform.ai.extract.SyllabusDocumentExtractionService;
import com.assessment.platform.ai.extract.SyllabusDocumentProperties;
import com.assessment.platform.audit.AuditService;
import com.assessment.platform.dto.CourseStudioDtos;
import com.assessment.platform.exception.ResourceConflictException;
import com.assessment.platform.repository.AdminAssessmentJdbcRepository;
import com.assessment.platform.repository.AdminCourseJdbcRepository;
import com.assessment.platform.repository.AdminCurriculumJdbcRepository;
import com.assessment.platform.repository.AiCourseStudioJdbcRepository;
import com.assessment.platform.service.AdminCodingValidationService;
import com.assessment.platform.service.AiCourseGenerationService;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.math.BigDecimal;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.SimpleTransactionStatus;

class AiCourseReliabilityTests {

    private static PlatformTransactionManager noopTxManager() {
        return new PlatformTransactionManager() {
            @Override
            public TransactionStatus getTransaction(TransactionDefinition definition) {
                return new SimpleTransactionStatus();
            }

            @Override
            public void commit(TransactionStatus status) {
            }

            @Override
            public void rollback(TransactionStatus status) {
            }
        };
    }

    private static AiCourseStudioJdbcRepository.JobRecord sampleJob(UUID jobId, UUID versionId, UUID courseId, String status) {
        Instant now = Instant.now();
        return new AiCourseStudioJdbcRepository.JobRecord(
                jobId,
                versionId,
                courseId,
                UUID.randomUUID(),
                "GEMINI",
                "FULL_COURSE_DRAFT",
                null,
                status,
                "GENERATING_LESSONS",
                "Generating Chapter 1 of 2...",
                2,
                0,
                "English",
                "University undergraduate",
                "Java 21",
                true,
                false,
                null,
                null,
                now.minusSeconds(600),
                now.minusSeconds(600),
                null);
    }

    @Test
    void defaultAiPropertiesUse90SecondRequestTimeoutAnd300SecondStaleThreshold() {
        AiProviderProperties props = new AiProviderProperties();
        assertThat(props.getStaleJobTimeoutSeconds()).isEqualTo(300);
        assertThat(props.getGemini().getRequestTimeoutMs()).isEqualTo(90_000);
        assertThat(props.getGemini().getMaxRetries()).isEqualTo(4);
        assertThat(props.getGemini().getRetryBackoffMs()).isEqualTo(2000L);
    }

    @Test
    void geminiRestClientEnforcesSocketReadTimeoutOnStalledResponse() throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            byte[] headersOnly = "{\"candidates\":[".getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, 10_000);
            exchange.getResponseBody().write(headersOnly);
            exchange.getResponseBody().flush();
            try {
                Thread.sleep(3000);
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            }
            exchange.close();
        });
        server.start();
        try {
            AiProviderProperties.Gemini cfg = new AiProviderProperties.Gemini();
            cfg.setApiKey("test-key");
            cfg.setBaseUrl("http://127.0.0.1:" + server.getAddress().getPort());
            cfg.setConnectTimeoutMs(1000);
            cfg.setRequestTimeoutMs(1000);
            cfg.setMaxRetries(0);

            GeminiAiProvider provider = new GeminiAiProvider(cfg, new ObjectMapper());
            AiProposalDtos.AiGenerationContext ctx = new AiProposalDtos.AiGenerationContext(
                    UUID.randomUUID(), "CSC2104", "OOP", "SYLLABUS_TEXT", "OOP", "Classes and objects", 1);

            assertThatThrownBy(() -> provider.generateCourseProposals(ctx))
                    .isInstanceOf(AiProviderException.class)
                    .satisfies(ex -> assertThat(((AiProviderException) ex).getCategory())
                            .isEqualTo(AiProviderException.ErrorCategory.TIMEOUT));
        } finally {
            server.stop(0);
        }
    }

    @Test
    void retryFailedJobAllowsStaleRunningJobAndRejectsConcurrentActiveRetry() {
        AdminCourseJdbcRepository courseRepo = mock(AdminCourseJdbcRepository.class);
        AdminCurriculumJdbcRepository curriculumRepo = mock(AdminCurriculumJdbcRepository.class);
        AdminAssessmentJdbcRepository assessmentRepo = mock(AdminAssessmentJdbcRepository.class);
        AiCourseStudioJdbcRepository aiStudioRepo = mock(AiCourseStudioJdbcRepository.class);
        AdminCodingValidationService codingVal = mock(AdminCodingValidationService.class);
        SyllabusDocumentExtractionService extraction = mock(SyllabusDocumentExtractionService.class);
        AiProvider aiProvider = mock(AiProvider.class);
        AuditService auditService = mock(AuditService.class);
        ExecutorService inlineDirect = mock(ExecutorService.class);

        AiCourseGenerationService service = new AiCourseGenerationService(
                courseRepo, curriculumRepo, assessmentRepo, aiStudioRepo, codingVal,
                extraction, new SyllabusDocumentProperties(), aiProvider,
                new AiRateLimiter(10, 60, 60, 100, Clock.fixed(Instant.parse("2026-12-28T16:00:00Z"), ZoneOffset.UTC)),
                auditService, noopTxManager(), inlineDirect);

        UUID jobId = UUID.randomUUID();
        UUID versionId = UUID.randomUUID();
        UUID courseId = UUID.randomUUID();
        UUID adminId = UUID.randomUUID();

        when(aiStudioRepo.findJobRecord(jobId))
                .thenReturn(Optional.of(sampleJob(jobId, versionId, courseId, "RUNNING")));
        when(aiStudioRepo.listJobSources(jobId)).thenReturn(List.of());
        when(aiStudioRepo.prepareStaleRunningJobForRetry(eq(jobId), anyString(), anyString(), eq(300)))
                .thenReturn(1)
                .thenReturn(0);

        service.retryFailedJob(jobId, adminId, "127.0.0.1");
        verify(inlineDirect, times(1)).submit(any(Runnable.class));

        assertThatThrownBy(() -> service.retryFailedJob(jobId, adminId, "127.0.0.1"))
                .isInstanceOf(ResourceConflictException.class);
    }

    @Test
    void resumeSkipsCompletedChaptersAndOnlyGeneratesIncompleteChapters() {
        AdminCourseJdbcRepository courseRepo = mock(AdminCourseJdbcRepository.class);
        AdminCurriculumJdbcRepository curriculumRepo = mock(AdminCurriculumJdbcRepository.class);
        AdminAssessmentJdbcRepository assessmentRepo = mock(AdminAssessmentJdbcRepository.class);
        AiCourseStudioJdbcRepository aiStudioRepo = mock(AiCourseStudioJdbcRepository.class);
        AdminCodingValidationService codingVal = mock(AdminCodingValidationService.class);
        SyllabusDocumentExtractionService extraction = mock(SyllabusDocumentExtractionService.class);
        AiProvider aiProvider = mock(AiProvider.class);
        AuditService auditService = mock(AuditService.class);

        AiCourseGenerationService service = new AiCourseGenerationService(
                courseRepo, curriculumRepo, assessmentRepo, aiStudioRepo, codingVal,
                extraction, new SyllabusDocumentProperties(), aiProvider,
                new AiRateLimiter(10, 60, 60, 100, Clock.fixed(Instant.parse("2026-12-28T16:00:00Z"), ZoneOffset.UTC)),
                auditService, noopTxManager(), mock(ExecutorService.class));

        UUID jobId = UUID.randomUUID();
        UUID versionId = UUID.randomUUID();
        UUID courseId = UUID.randomUUID();
        UUID adminId = UUID.randomUUID();
        UUID ch1Id = UUID.randomUUID();
        UUID ch2Id = UUID.randomUUID();

        when(aiStudioRepo.findJobRecord(jobId)).thenReturn(Optional.of(sampleJob(jobId, versionId, courseId, "RUNNING")));
        when(aiStudioRepo.listJobSources(jobId)).thenReturn(List.of(
                new AiCourseStudioJdbcRepository.JobSourceRecord(
                        UUID.randomUUID(), 1, "SYLLABUS", "PDF_UPLOAD", "syllabus.pdf",
                        "CSC2104", "sha", 2, 100, "Unit 1\nUnit 2", List.of(), List.of(), Instant.now())));
        when(courseRepo.findCourseById(courseId)).thenReturn(Optional.of(
                new CourseStudioDtos.CourseSummaryResponse(
                        courseId, "CSC2104", "OOP", "Desc", adminId, "AI_GENERATED", "ACTIVE",
                        Instant.now(), Instant.now(), 1, 1, "DRAFT")));

        AiProposalDtos.CourseBlueprintSpec blueprint = new AiProposalDtos.CourseBlueprintSpec(
                List.of(
                        new AiProposalDtos.BlueprintChapterPayload(1, "Ch 1", "Sum 1", List.of("Obj 1"), List.of("T1"), 60, "U1"),
                        new AiProposalDtos.BlueprintChapterPayload(2, "Ch 2", "Sum 2", List.of("Obj 2"), List.of("T2"), 60, "U2")));
        when(aiProvider.generateCourseBlueprint(any())).thenReturn(blueprint);
        when(aiStudioRepo.insertAiChapterIfAbsent(eq(versionId), eq(1), any(), any(), any(), any(), anyInt())).thenReturn(ch1Id);
        when(aiStudioRepo.insertAiChapterIfAbsent(eq(versionId), eq(2), any(), any(), any(), any(), anyInt())).thenReturn(ch2Id);
        when(aiStudioRepo.chapterHasGeneratedContent(ch1Id)).thenReturn(true);
        when(aiStudioRepo.chapterHasGeneratedContent(ch2Id)).thenReturn(false);

        AiProposalDtos.ChapterContentSpec ch2Content = new AiProposalDtos.ChapterContentSpec(
                List.of(new AiProposalDtos.RichLessonPayload("L1", "Content", List.of("Obj"), List.of())),
                List.of(new AiProposalDtos.McqProposalPayload(
                        "SINGLE_CHOICE", "Q?",
                        List.of(
                                new AiProposalDtos.McqOptionPayload("A", true),
                                new AiProposalDtos.McqOptionPayload("B", false),
                                new AiProposalDtos.McqOptionPayload("C", false),
                                new AiProposalDtos.McqOptionPayload("D", false)),
                        false, "Exp", "EASY", "OOP", BigDecimal.TEN)),
                new AiProposalDtos.RichCodingAssessmentPayload(
                        "Lab", "Prompt", "In", "Out", "Constraints", "MEDIUM",
                        "public class Main { public static void main(String[] args) {} }",
                        "public class Main { public static void main(String[] args) {} }",
                        70, 2000, 256,
                        List.of(new AiProposalDtos.CodingTestCasePayload("1", "1", 50)),
                        List.of(new AiProposalDtos.CodingTestCasePayload("2", "2", 50))));
        when(aiProvider.generateChapterContent(any())).thenReturn(ch2Content);
        when(aiStudioRepo.insertAiLesson(eq(ch2Id), anyInt(), any(), any(), any())).thenReturn(UUID.randomUUID());
        when(aiStudioRepo.insertAiAssessment(eq(versionId), eq(ch2Id), any(), any(), any(), anyInt(), any())).thenReturn(UUID.randomUUID());
        when(aiStudioRepo.insertAiCodingProblem(eq(ch2Id), any(), any(), any(), any(), any(), any(), any(), any(), anyInt(), anyInt(), anyInt(), any()))
                .thenReturn(UUID.randomUUID());

        service.executeFullCourseGeneration(jobId, adminId, "127.0.0.1");

        verify(aiProvider, times(1)).generateChapterContent(any());
        verify(aiStudioRepo, never()).insertAiLesson(eq(ch1Id), anyInt(), any(), any(), any());
        verify(aiStudioRepo).updateJobProgress(eq(jobId), eq("COMPLETED"), eq("PREPARING_REVIEW_STUDIO"), anyString(), eq(2), eq(2));
    }

    @Test
    void jdkCompilerModuleAndValidatorAstClassesAreAvailableAtRuntime() throws Exception {
        assertThat(Class.forName("com.sun.source.tree.Tree")).isNotNull();
        assertThat(javax.tools.ToolProvider.getSystemJavaCompiler()).isNotNull();

        AiProposalDtos.RichCodingAssessmentPayload valid = new AiProposalDtos.RichCodingAssessmentPayload(
                "Sum Two Numbers",
                "Read two integers A and B from standard input and print their sum.",
                "Two space-separated integers A and B.",
                "Single integer representing A + B.",
                "-1000 <= A, B <= 1000",
                "EASY",
                "import java.util.*;\npublic class Main {\n    public static void main(String[] args) {\n        // TODO\n    }\n}",
                "import java.util.*;\npublic class Main {\n    public static void main(String[] args) {\n        Scanner sc = new Scanner(System.in);\n        System.out.println(sc.nextInt() + sc.nextInt());\n    }\n}",
                70,
                2000,
                256,
                List.of(
                        new AiProposalDtos.CodingTestCasePayload("2 3", "5", 25),
                        new AiProposalDtos.CodingTestCasePayload("0 0", "0", 25)),
                List.of(
                        new AiProposalDtos.CodingTestCasePayload("-5 10", "5", 25),
                        new AiProposalDtos.CodingTestCasePayload("100 200", "300", 25)));

        AiProposalDtos.RichCodingAssessmentPayload validated = AiProposalValidator.validateRichCodingAssessment(valid);
        assertThat(validated.title()).isEqualTo("Sum Two Numbers");
    }

    @Test
    void exponentialBackoffAndJitterAreBoundedAndHonorRetryAfter() {
        for (int attempt = 0; attempt <= 5; attempt++) {
            long delay = GeminiAiProvider.calculateBackoffMs(2000L, attempt, null);
            long minExpected = Math.min(20_000L, 2000L * (1L << Math.min(attempt, 4)));
            assertThat(delay).isBetween(minExpected, 20_000L);
        }
        assertThat(GeminiAiProvider.calculateBackoffMs(2000L, 0, 5L)).isEqualTo(5000L);
        assertThat(GeminiAiProvider.calculateBackoffMs(2000L, 0, 45L)).isEqualTo(30_000L);
        assertThat(GeminiAiProvider.calculateBackoffMs(2000L, 0, 0L)).isBetween(2000L, 2500L);
    }

    @Test
    void geminiRetries503WithInvalidOrValidRetryAfterAndTransient429() throws Exception {
        ObjectMapper mapper = new ObjectMapper();
        String okBundle = mapper.writeValueAsString(java.util.Map.of(
                "candidates", List.of(java.util.Map.of(
                        "content", java.util.Map.of(
                                "parts", List.of(java.util.Map.of("text",
                                        "{\"chapters\":[{\"title\":\"Ch1\",\"chapterOrder\":1,\"summary\":\"Sum\",\"learningObjectives\":[\"Obj\"]}]}")))))));

        AtomicInteger calls = new AtomicInteger(0);
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            int n = calls.incrementAndGet();
            if (n == 1) {
                exchange.getResponseHeaders().add("Retry-After", "not-a-number");
                exchange.sendResponseHeaders(503, -1);
            } else if (n == 2) {
                exchange.getResponseHeaders().add("Retry-After", "1");
                exchange.sendResponseHeaders(429, -1);
            } else {
                byte[] resp = okBundle.getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().add("Content-Type", "application/json");
                exchange.sendResponseHeaders(200, resp.length);
                try (OutputStream os = exchange.getResponseBody()) {
                    os.write(resp);
                }
            }
            exchange.close();
        });
        server.start();
        try {
            AiProviderProperties.Gemini cfg = new AiProviderProperties.Gemini();
            cfg.setApiKey("test-key");
            cfg.setBaseUrl("http://127.0.0.1:" + server.getAddress().getPort());
            cfg.setMaxRetries(4);
            cfg.setRetryBackoffMs(20L);

            GeminiAiProvider provider = new GeminiAiProvider(cfg, mapper);
            AiProposalDtos.CourseProposalSpec res = provider.generateCourseProposals(
                    new AiProposalDtos.AiGenerationContext(UUID.randomUUID(), "CSC2104", "OOP", "SYLLABUS_TEXT", "OOP", "OOP", 1));
            assertThat(calls.get()).isEqualTo(3);
            assertThat(res.chapters()).hasSize(1);
        } finally {
            server.stop(0);
        }
    }

    @Test
    void resumeReusesExistingPersistedBlueprintAndSkipsCompletedChaptersWithoutDuplicating() {
        AdminCourseJdbcRepository courseRepo = mock(AdminCourseJdbcRepository.class);
        AdminCurriculumJdbcRepository curriculumRepo = mock(AdminCurriculumJdbcRepository.class);
        AdminAssessmentJdbcRepository assessmentRepo = mock(AdminAssessmentJdbcRepository.class);
        AiCourseStudioJdbcRepository aiStudioRepo = mock(AiCourseStudioJdbcRepository.class);
        AdminCodingValidationService codingVal = mock(AdminCodingValidationService.class);
        SyllabusDocumentExtractionService extraction = mock(SyllabusDocumentExtractionService.class);
        AiProvider aiProvider = mock(AiProvider.class);
        AuditService auditService = mock(AuditService.class);

        AiCourseGenerationService service = new AiCourseGenerationService(
                courseRepo, curriculumRepo, assessmentRepo, aiStudioRepo, codingVal,
                extraction, new SyllabusDocumentProperties(), aiProvider,
                new AiRateLimiter(10, 60, 60, 100, Clock.fixed(Instant.parse("2026-12-28T18:00:00Z"), ZoneOffset.UTC)),
                auditService, noopTxManager(), mock(ExecutorService.class));

        UUID jobId = UUID.randomUUID();
        UUID versionId = UUID.randomUUID();
        UUID courseId = UUID.randomUUID();
        UUID adminId = UUID.randomUUID();
        UUID ch1Id = UUID.randomUUID();
        UUID ch2Id = UUID.randomUUID();

        when(aiStudioRepo.findJobRecord(jobId)).thenReturn(Optional.of(sampleJob(jobId, versionId, courseId, "RUNNING")));
        when(aiStudioRepo.listJobSources(jobId)).thenReturn(List.of(
                new AiCourseStudioJdbcRepository.JobSourceRecord(
                        UUID.randomUUID(), 1, "SYLLABUS", "PDF_UPLOAD", "syllabus.pdf",
                        "CSC2104", "sha", 2, 100, "Unit 1\nUnit 2", List.of(), List.of(), Instant.now())));
        when(courseRepo.findCourseById(courseId)).thenReturn(Optional.of(
                new CourseStudioDtos.CourseSummaryResponse(
                        courseId, "CSC2104", "OOP", "Desc", adminId, "AI_GENERATED", "ACTIVE",
                        Instant.now(), Instant.now(), 1, 1, "DRAFT")));
        when(aiStudioRepo.listPersistedBlueprintChapters(versionId)).thenReturn(List.of(
                new AiCourseStudioJdbcRepository.PersistedBlueprintChapter(
                        ch1Id, 1, "Persisted Ch 1", "Orig Sum 1",
                        List.of("Orig Obj 1"), List.of("Orig Topic 1"), 45),
                new AiCourseStudioJdbcRepository.PersistedBlueprintChapter(
                        ch2Id, 2, "Persisted Ch 2", "Orig Sum 2",
                        List.of("Orig Obj 2A", "Orig Obj 2B"), List.of("Orig Topic 2A", "Orig Topic 2B"), 120)));
        when(aiStudioRepo.chapterHasGeneratedContent(ch1Id)).thenReturn(true);
        when(aiStudioRepo.chapterHasGeneratedContent(ch2Id)).thenReturn(false);

        AiProposalDtos.ChapterContentSpec ch2Content = new AiProposalDtos.ChapterContentSpec(
                List.of(new AiProposalDtos.RichLessonPayload("L1", "Content", List.of("Obj"), List.of())),
                List.of(new AiProposalDtos.McqProposalPayload(
                        "SINGLE_CHOICE", "Q?",
                        List.of(
                                new AiProposalDtos.McqOptionPayload("A", true),
                                new AiProposalDtos.McqOptionPayload("B", false),
                                new AiProposalDtos.McqOptionPayload("C", false),
                                new AiProposalDtos.McqOptionPayload("D", false)),
                        false, "Exp", "EASY", "OOP", BigDecimal.TEN)),
                new AiProposalDtos.RichCodingAssessmentPayload(
                        "Lab", "Prompt", "In", "Out", "Constraints", "MEDIUM",
                        "public class Main { public static void main(String[] args) {} }",
                        "public class Main { public static void main(String[] args) {} }",
                        70, 2000, 256,
                        List.of(new AiProposalDtos.CodingTestCasePayload("1", "1", 50)),
                        List.of(new AiProposalDtos.CodingTestCasePayload("2", "2", 50))));
        when(aiProvider.generateChapterContent(any())).thenReturn(ch2Content);
        when(aiStudioRepo.insertAiLesson(eq(ch2Id), anyInt(), any(), any(), any())).thenReturn(UUID.randomUUID());
        when(aiStudioRepo.insertAiAssessment(eq(versionId), eq(ch2Id), any(), any(), any(), anyInt(), any())).thenReturn(UUID.randomUUID());
        when(aiStudioRepo.insertAiCodingProblem(eq(ch2Id), any(), any(), any(), any(), any(), any(), any(), any(), anyInt(), anyInt(), anyInt(), any()))
                .thenReturn(UUID.randomUUID());

        service.executeFullCourseGeneration(jobId, adminId, "127.0.0.1");

        verify(aiProvider, never()).generateCourseBlueprint(any());
        verify(aiStudioRepo, never()).insertAiChapterIfAbsent(any(), anyInt(), any(), any(), any(), any(), anyInt());
        org.mockito.ArgumentCaptor<AiProposalDtos.ChapterGenerationContext> ctxCaptor =
                org.mockito.ArgumentCaptor.forClass(AiProposalDtos.ChapterGenerationContext.class);
        verify(aiProvider, times(1)).generateChapterContent(ctxCaptor.capture());
        AiProposalDtos.BlueprintChapterPayload usedCh2 = ctxCaptor.getValue().targetChapter();
        assertThat(usedCh2.title()).isEqualTo("Persisted Ch 2");
        assertThat(usedCh2.summary()).isEqualTo("Orig Sum 2");
        assertThat(usedCh2.learningObjectives()).containsExactly("Orig Obj 2A", "Orig Obj 2B");
        assertThat(usedCh2.topicsCovered()).containsExactly("Orig Topic 2A", "Orig Topic 2B");
        assertThat(usedCh2.estimatedLearningMinutes()).isEqualTo(120);
        verify(aiStudioRepo, never()).insertAiLesson(eq(ch1Id), anyInt(), any(), any(), any());
        verify(aiStudioRepo).updateJobProgress(eq(jobId), eq("COMPLETED"), eq("PREPARING_REVIEW_STUDIO"), anyString(), eq(2), eq(2));
    }
}
