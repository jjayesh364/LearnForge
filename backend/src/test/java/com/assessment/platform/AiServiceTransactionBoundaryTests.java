package com.assessment.platform;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.assessment.platform.ai.AiProposalDtos;
import com.assessment.platform.ai.AiProvider;
import com.assessment.platform.ai.AiProviderException;
import com.assessment.platform.ai.AiRateLimiter;
import com.assessment.platform.ai.MockDeterministicAiProvider;
import com.assessment.platform.ai.extract.PdfSyllabusExtractor;
import com.assessment.platform.ai.extract.PlainTextSyllabusExtractor;
import com.assessment.platform.ai.extract.PowerPointSyllabusExtractor;
import com.assessment.platform.ai.extract.SyllabusDocumentExtractionService;
import com.assessment.platform.ai.extract.SyllabusDocumentProperties;
import java.io.ByteArrayOutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.apache.poi.xslf.usermodel.XMLSlideShow;
import org.apache.poi.xslf.usermodel.XSLFSlide;
import org.springframework.mock.web.MockMultipartFile;
import com.assessment.platform.audit.AuditAction;
import com.assessment.platform.audit.AuditService;
import com.assessment.platform.dto.CourseStudioDtos;
import com.assessment.platform.repository.AdminAssessmentJdbcRepository;
import com.assessment.platform.repository.AdminCourseJdbcRepository;
import com.assessment.platform.repository.AdminCurriculumJdbcRepository;
import com.assessment.platform.service.AdminAssessmentService;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.transaction.support.TransactionSynchronizationManager;

class AiServiceTransactionBoundaryTests {

    @Test
    void providerCallExecutesStrictlyOutsideDatabaseTransactionsAndFailureMarksJobFailed() {
        AdminCourseJdbcRepository courseRepo = mock(AdminCourseJdbcRepository.class);
        AdminCurriculumJdbcRepository curriculumRepo = mock(AdminCurriculumJdbcRepository.class);
        AdminAssessmentJdbcRepository assessmentRepo = mock(AdminAssessmentJdbcRepository.class);
        AuditService auditService = mock(AuditService.class);
        ObjectMapper mapper = new ObjectMapper();
        AiRateLimiter limiter = new AiRateLimiter(10, 60, 60, 64, Clock.systemUTC());

        UUID courseId = UUID.randomUUID();
        UUID versionId = UUID.randomUUID();
        UUID adminId = UUID.randomUUID();
        Instant now = Instant.now(Clock.systemUTC());

        CourseStudioDtos.CourseVersionResponse draftVersion = new CourseStudioDtos.CourseVersionResponse(
                versionId, courseId, 1, "v1", "desc", "AI_GENERATED", "PENDING_REVIEW",
                "DRAFT", adminId, null, null, null, null, now, now);
        CourseStudioDtos.CourseSummaryResponse course = new CourseStudioDtos.CourseSummaryResponse(
                courseId, "CS-201", "Algorithms", "desc", adminId, "AI_GENERATED", "ACTIVE",
                now, now, 1, 1, "DRAFT");

        when(courseRepo.findVersionById(versionId)).thenReturn(Optional.of(draftVersion));
        when(courseRepo.findCourseById(courseId)).thenReturn(Optional.of(course));
        when(curriculumRepo.listChapters(versionId)).thenReturn(List.of());

        List<String> txEvents = new ArrayList<>();
        AtomicBoolean providerSawActiveTx = new AtomicBoolean(true);

        PlatformTransactionManager txManager = new PlatformTransactionManager() {
            @Override
            public TransactionStatus getTransaction(TransactionDefinition definition) {
                txEvents.add("TX_BEGIN");
                TransactionSynchronizationManager.setActualTransactionActive(true);
                return new SimpleTransactionStatus();
            }

            @Override
            public void commit(TransactionStatus status) {
                TransactionSynchronizationManager.setActualTransactionActive(false);
                txEvents.add("TX_COMMIT");
            }

            @Override
            public void rollback(TransactionStatus status) {
                TransactionSynchronizationManager.setActualTransactionActive(false);
                txEvents.add("TX_ROLLBACK");
            }
        };

        MockDeterministicAiProvider delegate = new MockDeterministicAiProvider();
        AiProvider spyProvider = new AiProvider() {
            @Override
            public String providerName() {
                return "GEMINI";
            }

            @Override
            public AiProposalDtos.CourseProposalSpec generateCourseProposals(AiProposalDtos.AiGenerationContext context) {
                return delegate.generateCourseProposals(context);
            }

            @Override
            public AiProposalDtos.LessonProposalSpec generateLessonProposals(AiProposalDtos.AiGenerationContext context) {
                return delegate.generateLessonProposals(context);
            }

            @Override
            public AiProposalDtos.McqProposalSet generateMcqQuestions(AiProposalDtos.AiGenerationContext context) {
                return delegate.generateMcqQuestions(context);
            }

            @Override
            public AiProposalDtos.CodingProposalSpec generateCodingAssessment(AiProposalDtos.AiGenerationContext context) {
                return delegate.generateCodingAssessment(context);
            }

            @Override
            public AiProposalDtos.GeneratedProposalBundle generateCurriculumBundle(AiProposalDtos.AiGenerationContext context) {
                providerSawActiveTx.set(TransactionSynchronizationManager.isActualTransactionActive());
                txEvents.add("PROVIDER_CALL");
                return delegate.generateCurriculumBundle(context);
            }
        };

        when(assessmentRepo.findAiJobById(any())).thenReturn(Optional.of(new CourseStudioDtos.AiJobResponse(
                UUID.randomUUID(), versionId, adminId, "GEMINI", "SYLLABUS_TEXT", null,
                "Trees", "AVL trees", "abc", "GENERATED_PENDING_REVIEW", now, now, List.of())));

        SyllabusDocumentProperties docProps = new SyllabusDocumentProperties();
        SyllabusDocumentExtractionService extractionService = new SyllabusDocumentExtractionService(
                List.of(new PlainTextSyllabusExtractor(docProps)), docProps);

        AdminAssessmentService service = new AdminAssessmentService(
                courseRepo, curriculumRepo, assessmentRepo, auditService, mapper,
                spyProvider, limiter, extractionService, txManager);

        service.createAiGenerationJob(
                versionId,
                new CourseStudioDtos.CreateAiGenerationJobRequest("SYLLABUS_TEXT", "Trees", "AVL trees"),
                adminId,
                "127.0.0.1");

        // TX1 commits PENDING BEFORE provider HTTP call runs; TX2 begins AFTER provider call finishes
        assertThat(providerSawActiveTx.get()).isFalse();
        assertThat(txEvents).containsExactly("TX_BEGIN", "TX_COMMIT", "PROVIDER_CALL", "TX_BEGIN", "TX_COMMIT");
        verify(assessmentRepo).insertAiJob(any(), eq(versionId), eq(adminId), eq("GEMINI"),
                eq("SYLLABUS_TEXT"), eq(null), eq("Trees"), eq("AVL trees"), any(), eq("PENDING"));
        verify(assessmentRepo).updateAiJobStatus(any(), eq("GENERATED_PENDING_REVIEW"));

        // Failure case: provider throws QUOTA_EXCEEDED -> TX2 marks job FAILED & audits cleanly
        txEvents.clear();
        AiProvider failingProvider = new AiProvider() {
            @Override
            public String providerName() {
                return "GEMINI";
            }

            @Override
            public AiProposalDtos.CourseProposalSpec generateCourseProposals(AiProposalDtos.AiGenerationContext context) {
                throw new AiProviderException(AiProviderException.ErrorCategory.QUOTA_EXCEEDED, "Quota reached");
            }

            @Override
            public AiProposalDtos.LessonProposalSpec generateLessonProposals(AiProposalDtos.AiGenerationContext context) {
                throw new AiProviderException(AiProviderException.ErrorCategory.QUOTA_EXCEEDED, "Quota reached");
            }

            @Override
            public AiProposalDtos.McqProposalSet generateMcqQuestions(AiProposalDtos.AiGenerationContext context) {
                throw new AiProviderException(AiProviderException.ErrorCategory.QUOTA_EXCEEDED, "Quota reached");
            }

            @Override
            public AiProposalDtos.CodingProposalSpec generateCodingAssessment(AiProposalDtos.AiGenerationContext context) {
                throw new AiProviderException(AiProviderException.ErrorCategory.QUOTA_EXCEEDED, "Quota reached");
            }
        };

        AdminAssessmentService failingService = new AdminAssessmentService(
                courseRepo, curriculumRepo, assessmentRepo, auditService, mapper,
                failingProvider, limiter, extractionService, txManager);

        assertThatThrownBy(() -> failingService.createAiGenerationJob(
                versionId,
                new CourseStudioDtos.CreateAiGenerationJobRequest("SYLLABUS_TEXT", "Trees", "AVL trees"),
                adminId,
                "127.0.0.1"))
                .isInstanceOf(AiProviderException.class);

        verify(assessmentRepo).updateAiJobStatus(any(), eq("FAILED"));
        verify(auditService).recordEvent(eq(adminId), eq(AuditAction.AI_GENERATION_JOB_FAILED),
                eq("AI_GENERATION_JOB"), any(), any(), eq("127.0.0.1"));
    }

    @Test
    void multipartPdfUploadMarksJobFailedOnProviderErrorAndDeletesTempFiles() throws Exception {
        AdminCourseJdbcRepository courseRepo = mock(AdminCourseJdbcRepository.class);
        AdminCurriculumJdbcRepository curriculumRepo = mock(AdminCurriculumJdbcRepository.class);
        AdminAssessmentJdbcRepository assessmentRepo = mock(AdminAssessmentJdbcRepository.class);
        AuditService auditService = mock(AuditService.class);
        ObjectMapper mapper = new ObjectMapper();
        AiRateLimiter limiter = new AiRateLimiter(10, 60, 60, 64, Clock.systemUTC());

        UUID courseId = UUID.randomUUID();
        UUID versionId = UUID.randomUUID();
        UUID adminId = UUID.randomUUID();
        Instant now = Instant.now(Clock.systemUTC());

        when(courseRepo.findVersionById(versionId)).thenReturn(Optional.of(new CourseStudioDtos.CourseVersionResponse(
                versionId, courseId, 1, "v1", "desc", "AI_GENERATED", "PENDING_REVIEW",
                "DRAFT", adminId, null, null, null, null, now, now)));
        when(courseRepo.findCourseById(courseId)).thenReturn(Optional.of(new CourseStudioDtos.CourseSummaryResponse(
                courseId, "CS-202", "Systems", "desc", adminId, "AI_GENERATED", "ACTIVE",
                now, now, 1, 1, "DRAFT")));
        when(curriculumRepo.listChapters(versionId)).thenReturn(List.of());

        PlatformTransactionManager txManager = new PlatformTransactionManager() {
            @Override
            public TransactionStatus getTransaction(TransactionDefinition definition) {
                return new SimpleTransactionStatus();
            }
            @Override
            public void commit(TransactionStatus status) {}
            @Override
            public void rollback(TransactionStatus status) {}
        };

        AiProvider failingProvider = new AiProvider() {
            @Override
            public String providerName() { return "GEMINI"; }
            @Override
            public AiProposalDtos.CourseProposalSpec generateCourseProposals(AiProposalDtos.AiGenerationContext context) {
                throw new AiProviderException(AiProviderException.ErrorCategory.PROVIDER_UNAVAILABLE, "Upstream 503");
            }
            @Override
            public AiProposalDtos.LessonProposalSpec generateLessonProposals(AiProposalDtos.AiGenerationContext context) {
                throw new AiProviderException(AiProviderException.ErrorCategory.PROVIDER_UNAVAILABLE, "Upstream 503");
            }
            @Override
            public AiProposalDtos.McqProposalSet generateMcqQuestions(AiProposalDtos.AiGenerationContext context) {
                throw new AiProviderException(AiProviderException.ErrorCategory.PROVIDER_UNAVAILABLE, "Upstream 503");
            }
            @Override
            public AiProposalDtos.CodingProposalSpec generateCodingAssessment(AiProposalDtos.AiGenerationContext context) {
                throw new AiProviderException(AiProviderException.ErrorCategory.PROVIDER_UNAVAILABLE, "Upstream 503");
            }
        };

        SyllabusDocumentProperties props = new SyllabusDocumentProperties();
        SyllabusDocumentExtractionService extractionService = new SyllabusDocumentExtractionService(
                List.of(new PdfSyllabusExtractor(props)), props);
        AdminAssessmentService service = new AdminAssessmentService(
                courseRepo, curriculumRepo, assessmentRepo, auditService, mapper,
                failingProvider, limiter, extractionService, txManager);

        byte[] pdfBytes;
        try (PDDocument doc = new PDDocument(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            PDPage page = new PDPage();
            doc.addPage(page);
            try (PDPageContentStream cs = new PDPageContentStream(doc, page)) {
                cs.beginText();
                cs.setFont(new PDType1Font(Standard14Fonts.FontName.HELVETICA), 12);
                cs.newLineAtOffset(50, 700);
                cs.showText("CS-202 Kernel Scheduling Syllabus");
                cs.endText();
            }
            doc.save(out);
            pdfBytes = out.toByteArray();
        }
        MockMultipartFile pdf = new MockMultipartFile("file", "kernel.pdf", "application/pdf", pdfBytes);

        Path sysTmp = Path.of(System.getProperty("java.io.tmpdir"));
        long before;
        try (var s = Files.list(sysTmp)) {
            before = s.filter(p -> p.getFileName().toString().startsWith("learnforge-syllabus-")).count();
        }

        assertThatThrownBy(() -> service.createAiGenerationJobFromPdf(versionId, pdf, null, adminId, "127.0.0.1"))
                .isInstanceOf(AiProviderException.class);

        verify(assessmentRepo).insertAiJob(any(), eq(versionId), eq(adminId), eq("GEMINI"),
                eq("PDF_UPLOAD"), eq("kernel.pdf"), eq("kernel.pdf"), any(), any(), eq("PENDING"));
        verify(assessmentRepo).updateAiJobStatus(any(), eq("FAILED"));

        long after;
        try (var s = Files.list(sysTmp)) {
            after = s.filter(p -> p.getFileName().toString().startsWith("learnforge-syllabus-")).count();
        }
        assertThat(after).isEqualTo(before);
    }

    @Test
    void multipartPptxUploadPersistsPptxUploadSourceTypeAndAuditsCorrectSourceType() throws Exception {
        AdminCourseJdbcRepository courseRepo = mock(AdminCourseJdbcRepository.class);
        AdminCurriculumJdbcRepository curriculumRepo = mock(AdminCurriculumJdbcRepository.class);
        AdminAssessmentJdbcRepository assessmentRepo = mock(AdminAssessmentJdbcRepository.class);
        AuditService auditService = mock(AuditService.class);
        ObjectMapper mapper = new ObjectMapper();
        AiRateLimiter limiter = new AiRateLimiter(10, 60, 60, 64, Clock.systemUTC());

        UUID courseId = UUID.randomUUID();
        UUID versionId = UUID.randomUUID();
        UUID adminId = UUID.randomUUID();
        Instant now = Instant.now(Clock.systemUTC());

        when(courseRepo.findVersionById(versionId)).thenReturn(Optional.of(new CourseStudioDtos.CourseVersionResponse(
                versionId, courseId, 1, "v1", "desc", "AI_GENERATED", "PENDING_REVIEW",
                "DRAFT", adminId, null, null, null, null, now, now)));
        when(courseRepo.findCourseById(courseId)).thenReturn(Optional.of(new CourseStudioDtos.CourseSummaryResponse(
                courseId, "CS-305", "Compilers", "desc", adminId, "AI_GENERATED", "ACTIVE",
                now, now, 1, 1, "DRAFT")));
        when(curriculumRepo.listChapters(versionId)).thenReturn(List.of());
        when(assessmentRepo.findAiJobById(any())).thenReturn(Optional.of(new CourseStudioDtos.AiJobResponse(
                UUID.randomUUID(), versionId, adminId, "MOCK_DETERMINISTIC", "PPTX_UPLOAD", "lexing.pptx",
                "[PPTX] lexing.pptx", "Slide 1:\nLexical Analysis", "sha", "GENERATED_PENDING_REVIEW", now, now, List.of())));

        PlatformTransactionManager txManager = new PlatformTransactionManager() {
            @Override
            public TransactionStatus getTransaction(TransactionDefinition definition) {
                return new SimpleTransactionStatus();
            }
            @Override
            public void commit(TransactionStatus status) {}
            @Override
            public void rollback(TransactionStatus status) {}
        };

        SyllabusDocumentProperties props = new SyllabusDocumentProperties();
        SyllabusDocumentExtractionService extractionService = new SyllabusDocumentExtractionService(
                List.of(new PowerPointSyllabusExtractor(props)), props);
        AdminAssessmentService service = new AdminAssessmentService(
                courseRepo, curriculumRepo, assessmentRepo, auditService, mapper,
                new MockDeterministicAiProvider(), limiter, extractionService, txManager);

        byte[] pptxBytes;
        try (XMLSlideShow ppt = new XMLSlideShow(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            XSLFSlide s1 = ppt.createSlide();
            s1.createTextBox().setText("Lexical Analysis and DFAs");
            ppt.write(out);
            pptxBytes = out.toByteArray();
        }
        MockMultipartFile pptx = new MockMultipartFile(
                "file",
                "../lexing.pptx",
                "application/vnd.openxmlformats-officedocument.presentationml.presentation",
                pptxBytes);

        CourseStudioDtos.AiUploadJobResponse response = service.createAiGenerationJobFromPresentation(
                versionId, pptx, null, adminId, "127.0.0.1");

        assertThat(response.detectedSourceType()).isEqualTo("PPTX_UPLOAD");
        assertThat(response.sanitizedFilename()).isEqualTo("lexing.pptx");
        assertThat(response.job().sourceType()).isEqualTo("PPTX_UPLOAD");
        verify(assessmentRepo).insertAiJob(any(), eq(versionId), eq(adminId), eq("MOCK_DETERMINISTIC"),
                eq("PPTX_UPLOAD"), eq("lexing.pptx"), eq("[PPTX] lexing.pptx"), any(), any(), eq("PENDING"));
        verify(auditService).recordEvent(eq(adminId), eq(AuditAction.AI_GENERATION_JOB_CREATED),
                eq("AI_GENERATION_JOB"), any(),
                org.mockito.ArgumentMatchers.argThat(m ->
                        "PPTX_UPLOAD".equals(m.get("sourceType"))
                        && "PPTX_UPLOAD".equals(m.get("documentSourceType"))
                        && "lexing.pptx".equals(m.get("sanitizedFilename"))),
                eq("127.0.0.1"));
    }
}
