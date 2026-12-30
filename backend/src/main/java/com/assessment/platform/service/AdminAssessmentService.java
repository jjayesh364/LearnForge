package com.assessment.platform.service;

import com.assessment.platform.ai.AiProposalDtos;
import com.assessment.platform.ai.AiProposalValidator;
import com.assessment.platform.ai.AiProvider;
import com.assessment.platform.ai.AiProviderException;
import com.assessment.platform.ai.AiRateLimitExceededException;
import com.assessment.platform.ai.AiRateLimiter;
import com.assessment.platform.ai.extract.ExtractedSyllabusDocument;
import com.assessment.platform.ai.extract.SyllabusDocumentExtractionService;
import com.assessment.platform.audit.AuditAction;
import com.assessment.platform.audit.AuditService;
import com.assessment.platform.dto.ControlPlaneDtos;
import com.assessment.platform.dto.CourseStudioDtos;
import com.assessment.platform.exception.InvalidOperationException;
import com.assessment.platform.exception.ResourceNotFoundException;
import com.assessment.platform.repository.AdminAssessmentJdbcRepository;
import com.assessment.platform.repository.AdminCourseJdbcRepository;
import com.assessment.platform.repository.AdminCurriculumJdbcRepository;
import com.assessment.platform.repository.AdminOfferingAndGroupJdbcRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.multipart.MultipartFile;

@Service
public class AdminAssessmentService {

    private final AdminCourseJdbcRepository courseRepository;
    private final AdminCurriculumJdbcRepository curriculumRepository;
    private JdbcTemplate adminJdbcTemplate;

    @Autowired(required = false)
    public void setAdminJdbcTemplate(@Qualifier("jdbcTemplate") JdbcTemplate adminJdbcTemplate) {
        this.adminJdbcTemplate = adminJdbcTemplate;
    }
    private final AdminAssessmentJdbcRepository assessmentRepository;
    private final AuditService auditService;
    private final ObjectMapper objectMapper;
    private final AiProvider aiProvider;
    private final AiRateLimiter aiRateLimiter;
    private final SyllabusDocumentExtractionService extractionService;
    private final TransactionTemplate requiresNewTx;

    public AdminAssessmentService(
            AdminCourseJdbcRepository courseRepository,
            AdminCurriculumJdbcRepository curriculumRepository,
            AdminAssessmentJdbcRepository assessmentRepository,
            AuditService auditService,
            ObjectMapper objectMapper,
            AiProvider aiProvider,
            AiRateLimiter aiRateLimiter,
            SyllabusDocumentExtractionService extractionService,
            PlatformTransactionManager transactionManager) {
        this.courseRepository = courseRepository;
        this.curriculumRepository = curriculumRepository;
        this.assessmentRepository = assessmentRepository;
        this.auditService = auditService;
        this.objectMapper = objectMapper;
        this.aiProvider = aiProvider;
        this.aiRateLimiter = aiRateLimiter;
        this.extractionService = extractionService;
        TransactionTemplate tx = new TransactionTemplate(transactionManager);
        tx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        this.requiresNewTx = tx;
    }

    @Transactional(readOnly = true)
    public List<CourseStudioDtos.AssessmentResponse> listAssessmentsByChapter(UUID chapterId) {
        requireChapter(chapterId);
        return assessmentRepository.listAssessmentsByChapter(chapterId);
    }

    @Transactional(readOnly = true)
    public CourseStudioDtos.AssessmentResponse getAssessment(UUID assessmentId) {
        return assessmentRepository.findAssessmentById(assessmentId)
                .orElseThrow(() -> new ResourceNotFoundException("Assessment not found."));
    }

    @Transactional
    public CourseStudioDtos.AssessmentResponse createAssessment(
            UUID chapterId,
            CourseStudioDtos.CreateAssessmentRequest request,
            UUID adminUserId,
            String ipAddress) {
        CourseStudioDtos.ChapterResponse chapter = requireChapter(chapterId);
        StudioValidationSupport.requireDraftVersion(requireVersion(chapter.courseVersionId()));

        String type = request.assessmentType();
        if (!"QUIZ".equals(type) && !"CODING".equals(type)) {
            throw new InvalidOperationException("Assessment type must be QUIZ or CODING.");
        }

        UUID codingProblemId = null;
        if ("CODING".equals(type)) {
            CourseStudioDtos.UpsertCodingProblemRequest cp = request.codingProblem();
            if (cp == null) {
                throw new InvalidOperationException("CODING assessment requires codingProblem metadata.");
            }
            codingProblemId = UUID.randomUUID();
            assessmentRepository.insertCodingProblem(
                    codingProblemId,
                    chapterId,
                    cp.title(),
                    cp.promptMarkdown(),
                    cp.starterCode(),
                    cp.passingScorePercent(),
                    cp.timeLimitMs() != null ? cp.timeLimitMs() : 2000,
                    cp.memoryLimitMb() != null ? cp.memoryLimitMb() : 256,
                    adminUserId);
        } else if (request.codingProblem() != null) {
            throw new InvalidOperationException("QUIZ assessment cannot attach a codingProblem.");
        }

        UUID assessmentId = UUID.randomUUID();
        CourseStudioDtos.AssessmentResponse created = assessmentRepository.insertAssessment(
                assessmentId,
                chapter.courseVersionId(),
                chapterId,
                type,
                request.title(),
                request.instructionsMarkdown(),
                request.passingScorePercent(),
                request.isRequired() == null || request.isRequired(),
                request.isActive() == null || request.isActive(),
                codingProblemId);

        auditService.recordEvent(
                adminUserId,
                AuditAction.ASSESSMENT_UPDATED,
                "ASSESSMENT",
                assessmentId.toString(),
                Map.of("operation", "CREATE", "assessmentType", type),
                ipAddress);
        return created;
    }

    @Transactional
    public CourseStudioDtos.AssessmentResponse updateAssessment(
            UUID assessmentId,
            CourseStudioDtos.UpdateAssessmentRequest request,
            UUID adminUserId,
            String ipAddress) {
        CourseStudioDtos.AssessmentResponse existing = getAssessment(assessmentId);
        StudioValidationSupport.requireDraftVersion(requireVersion(existing.courseVersionId()));
        CourseStudioDtos.AssessmentResponse updated = assessmentRepository.updateAssessment(
                assessmentId,
                request.title(),
                request.instructionsMarkdown(),
                request.passingScorePercent(),
                request.isRequired(),
                request.isActive());

        auditService.recordEvent(
                adminUserId,
                AuditAction.ASSESSMENT_UPDATED,
                "ASSESSMENT",
                assessmentId.toString(),
                Map.of("operation", "UPDATE"),
                ipAddress);
        return updated;
    }

    @Transactional
    public void deleteAssessment(UUID assessmentId, UUID adminUserId, String ipAddress) {
        CourseStudioDtos.AssessmentResponse existing = getAssessment(assessmentId);
        StudioValidationSupport.requireDraftVersion(requireVersion(existing.courseVersionId()));
        assessmentRepository.deleteAssessment(assessmentId);
        if (existing.codingProblemId() != null) {
            assessmentRepository.deleteCodingProblem(existing.codingProblemId());
        }

        auditService.recordEvent(
                adminUserId,
                AuditAction.ASSESSMENT_UPDATED,
                "ASSESSMENT",
                assessmentId.toString(),
                Map.of("operation", "DELETE"),
                ipAddress);
    }

    @Transactional
    public CourseStudioDtos.CodingProblemResponse updateCodingProblem(
            UUID problemId,
            CourseStudioDtos.UpsertCodingProblemRequest request,
            UUID adminUserId,
            String ipAddress) {
        UUID versionId = assessmentRepository.findVersionIdByProblemId(problemId)
                .orElseThrow(() -> new ResourceNotFoundException("Coding problem not found."));
        StudioValidationSupport.requireDraftVersion(requireVersion(versionId));
        CourseStudioDtos.CodingProblemResponse updated = assessmentRepository.updateCodingProblem(
                problemId,
                request.title(),
                request.promptMarkdown(),
                request.starterCode(),
                request.passingScorePercent(),
                request.timeLimitMs() != null ? request.timeLimitMs() : 2000,
                request.memoryLimitMb() != null ? request.memoryLimitMb() : 256);

        auditService.recordEvent(
                adminUserId,
                AuditAction.ASSESSMENT_UPDATED,
                "CODING_PROBLEM",
                problemId.toString(),
                Map.of("operation", "UPDATE"),
                ipAddress);
        return updated;
    }

    @Transactional
    public CourseStudioDtos.CodingTestCaseResponse createTestCase(
            UUID problemId,
            CourseStudioDtos.UpsertCodingTestCaseRequest request,
            UUID adminUserId,
            String ipAddress) {
        UUID versionId = assessmentRepository.findVersionIdByProblemId(problemId)
                .orElseThrow(() -> new ResourceNotFoundException("Coding problem not found."));
        StudioValidationSupport.requireDraftVersion(requireVersion(versionId));
        int order = request.caseOrder() != null
                ? request.caseOrder()
                : assessmentRepository.nextTestCaseOrder(problemId);
        int weight = request.weight() != null ? request.weight() : 10;
        CourseStudioDtos.CodingTestCaseResponse created = assessmentRepository.insertTestCase(
                UUID.randomUUID(),
                problemId,
                order,
                request.isPublic(),
                request.inputData(),
                request.expectedOutput(),
                weight);

        auditService.recordEvent(
                adminUserId,
                AuditAction.ASSESSMENT_UPDATED,
                "CODING_TEST_CASE",
                created.id().toString(),
                Map.of("operation", "CREATE", "problemId", problemId.toString()),
                ipAddress);
        return created;
    }

    @Transactional
    public CourseStudioDtos.CodingTestCaseResponse updateTestCase(
            UUID testCaseId,
            CourseStudioDtos.UpsertCodingTestCaseRequest request,
            UUID adminUserId,
            String ipAddress) {
        UUID versionId = assessmentRepository.findVersionIdByTestCaseId(testCaseId)
                .orElseThrow(() -> new ResourceNotFoundException("Coding test case not found."));
        StudioValidationSupport.requireDraftVersion(requireVersion(versionId));
        int weight = request.weight() != null ? request.weight() : 10;
        CourseStudioDtos.CodingTestCaseResponse updated = assessmentRepository.updateTestCase(
                testCaseId,
                request.isPublic(),
                request.inputData(),
                request.expectedOutput(),
                weight);

        auditService.recordEvent(
                adminUserId,
                AuditAction.ASSESSMENT_UPDATED,
                "CODING_TEST_CASE",
                testCaseId.toString(),
                Map.of("operation", "UPDATE"),
                ipAddress);
        return updated;
    }

    @Transactional
    public void deleteTestCase(UUID testCaseId, UUID adminUserId, String ipAddress) {
        UUID versionId = assessmentRepository.findVersionIdByTestCaseId(testCaseId)
                .orElseThrow(() -> new ResourceNotFoundException("Coding test case not found."));
        StudioValidationSupport.requireDraftVersion(requireVersion(versionId));
        assessmentRepository.deleteTestCase(testCaseId);

        auditService.recordEvent(
                adminUserId,
                AuditAction.ASSESSMENT_UPDATED,
                "CODING_TEST_CASE",
                testCaseId.toString(),
                Map.of("operation", "DELETE"),
                ipAddress);
    }

    @Transactional(readOnly = true)
    public List<CourseStudioDtos.AiJobResponse> listAiJobs(UUID versionId) {
        requireVersion(versionId);
        return assessmentRepository.listAiJobsByVersion(versionId);
    }

    /**
     * Three-phase transaction boundary:
     * 1) Short TX1 creates the PENDING AI generation job and releases the DB connection.
     * 2) Provider HTTP call & strict response validation execute outside any DB transaction.
     * 3) Short TX2 persists validated proposals (GENERATED_PENDING_REVIEW) or records sanitized failure (FAILED).
     */
    public CourseStudioDtos.AiJobResponse createAiGenerationJob(
            UUID versionId,
            CourseStudioDtos.CreateAiGenerationJobRequest request,
            UUID adminUserId,
            String ipAddress) {
        checkAiRateLimit(versionId, adminUserId, ipAddress);
        String dbSourceType = StudioValidationSupport.validateAiSourceType(request.sourceType());
        ExtractedSyllabusDocument doc = extractionService.extractPlainText(request.sourceTitle(), request.sourceText());
        return runAiGenerationPipeline(versionId, dbSourceType, doc, adminUserId, ipAddress);
    }

    public CourseStudioDtos.AiUploadJobResponse createAiGenerationJobFromPdf(
            UUID versionId,
            MultipartFile file,
            String sourceTitle,
            UUID adminUserId,
            String ipAddress) {
        checkAiRateLimit(versionId, adminUserId, ipAddress);
        ensureDraftVersionExists(versionId);
        ExtractedSyllabusDocument extracted = extractionService.extractPdfUpload(file, sourceTitle);
        String dbSourceType = StudioValidationSupport.validateAiSourceType(extracted.sourceType());
        CourseStudioDtos.AiJobResponse job = runAiGenerationPipeline(
                versionId, dbSourceType, extracted, adminUserId, ipAddress);
        return toUploadResponse(job, extracted);
    }

    public CourseStudioDtos.AiUploadJobResponse createAiGenerationJobFromPresentation(
            UUID versionId,
            MultipartFile file,
            String sourceTitle,
            UUID adminUserId,
            String ipAddress) {
        checkAiRateLimit(versionId, adminUserId, ipAddress);
        ensureDraftVersionExists(versionId);
        ExtractedSyllabusDocument extracted = extractionService.extractPresentationUpload(file, sourceTitle);
        String dbSourceType = StudioValidationSupport.validateAiSourceType(extracted.sourceType());
        CourseStudioDtos.AiJobResponse job = runAiGenerationPipeline(
                versionId, dbSourceType, extracted, adminUserId, ipAddress);
        return toUploadResponse(job, extracted);
    }

    private void checkAiRateLimit(UUID versionId, UUID adminUserId, String ipAddress) {
        try {
            aiRateLimiter.checkAndConsume(adminUserId, ipAddress);
        } catch (AiRateLimitExceededException ex) {
            auditService.recordEvent(
                    adminUserId,
                    AuditAction.AI_RATE_LIMITED,
                    "AI_GENERATION_JOB",
                    versionId.toString(),
                    Map.of("retryAfterSeconds", ex.getRetryAfterSeconds()),
                    ipAddress);
            throw ex;
        }
    }

    private void ensureDraftVersionExists(UUID versionId) {
        requiresNewTx.executeWithoutResult(status ->
                StudioValidationSupport.requireDraftVersion(requireVersion(versionId)));
    }

    private static CourseStudioDtos.AiUploadJobResponse toUploadResponse(
            CourseStudioDtos.AiJobResponse job,
            ExtractedSyllabusDocument extracted) {
        return new CourseStudioDtos.AiUploadJobResponse(
                job,
                extracted.sourceType(),
                extracted.sanitizedFilename(),
                extracted.documentTitle(),
                extracted.unitCount(),
                extracted.extractedText().length(),
                extracted.unitBoundaries(),
                extracted.extractionMetadata(),
                extracted.warnings());
    }

    private CourseStudioDtos.AiJobResponse runAiGenerationPipeline(
            UUID versionId,
            String dbSourceType,
            ExtractedSyllabusDocument doc,
            UUID adminUserId,
            String ipAddress) {
        UUID jobId = UUID.randomUUID();
        String providerName = aiProvider.providerName();
        String storedTitle = formatDbSourceTitle(doc);

        AiProposalDtos.AiGenerationContext generationContext = requiresNewTx.execute(status -> {
            CourseStudioDtos.CourseVersionResponse version = requireVersion(versionId);
            StudioValidationSupport.requireDraftVersion(version);
            CourseStudioDtos.CourseSummaryResponse course = courseRepository.findCourseById(version.courseId())
                    .orElseThrow(() -> new ResourceNotFoundException("Course not found."));
            int existingChapters = curriculumRepository.listChapters(versionId).size();
            String storedSanitizedFilename = "SYLLABUS_TEXT".equals(doc.sourceType())
                    ? null
                    : doc.sanitizedFilename();
            assessmentRepository.insertAiJob(
                    jobId,
                    versionId,
                    adminUserId,
                    providerName,
                    dbSourceType,
                    storedSanitizedFilename,
                    storedTitle,
                    doc.extractedText(),
                    doc.sha256Hex(),
                    "PENDING");
            return new AiProposalDtos.AiGenerationContext(
                    versionId,
                    course.code(),
                    course.title(),
                    doc.sourceType(),
                    storedTitle,
                    doc.extractedText(),
                    existingChapters);
        });

        List<AiProposalDtos.ValidatedProposalRecord> validatedRecords;
        try {
            AiProposalDtos.GeneratedProposalBundle bundle = aiProvider.generateCurriculumBundle(generationContext);
            validatedRecords = AiProposalValidator.toValidatedProposalRecords(bundle, generationContext, objectMapper);
            if (validatedRecords.isEmpty()) {
                throw new AiProviderException(
                        AiProviderException.ErrorCategory.INVALID_RESPONSE,
                        "AI provider returned zero curriculum proposals.");
            }
        } catch (AiProviderException ex) {
            recordAiJobFailure(jobId, adminUserId, providerName, ex.getCategory().name(), ipAddress);
            throw ex;
        } catch (RuntimeException ex) {
            recordAiJobFailure(jobId, adminUserId, providerName, "UNEXPECTED_ERROR", ipAddress);
            throw new AiProviderException(
                    AiProviderException.ErrorCategory.PROVIDER_UNAVAILABLE,
                    "AI generation failed unexpectedly.");
        }

        return requiresNewTx.execute(status -> {
            StudioValidationSupport.requireDraftVersion(requireVersion(versionId));
            for (int i = 0; i < validatedRecords.size(); i++) {
                AiProposalDtos.ValidatedProposalRecord spec = validatedRecords.get(i);
                assessmentRepository.insertProposal(
                        UUID.randomUUID(),
                        jobId,
                        spec.proposalType(),
                        i + 1,
                        spec.payloadJson(),
                        spec.sourceTrace());
            }
            assessmentRepository.updateAiJobStatus(jobId, "GENERATED_PENDING_REVIEW");
            Map<String, Object> auditDetails = new LinkedHashMap<>();
            auditDetails.put("courseVersionId", versionId.toString());
            auditDetails.put("provider", providerName);
            auditDetails.put("sourceType", dbSourceType);
            auditDetails.put("documentSourceType", doc.sourceType());
            auditDetails.put("sanitizedFilename", doc.sanitizedFilename());
            auditDetails.put("unitCount", doc.unitCount());
            auditDetails.put("proposalCount", validatedRecords.size());
            auditService.recordEvent(
                    adminUserId,
                    AuditAction.AI_GENERATION_JOB_CREATED,
                    "AI_GENERATION_JOB",
                    jobId.toString(),
                    auditDetails,
                    ipAddress);
            return assessmentRepository.findAiJobById(jobId).orElseThrow();
        });
    }

    private static String formatDbSourceTitle(ExtractedSyllabusDocument doc) {
        String raw = doc.documentTitle() != null && !doc.documentTitle().isBlank()
                ? doc.documentTitle().trim()
                : doc.sanitizedFilename();
        if ("PPTX_UPLOAD".equals(doc.sourceType()) || "PPT_UPLOAD".equals(doc.sourceType())) {
            String prefix = "[" + doc.sourceType().replace("_UPLOAD", "") + "] ";
            if (!raw.startsWith(prefix)) {
                raw = prefix + raw;
            }
        }
        return raw.length() <= 255 ? raw : raw.substring(0, 255);
    }

    private void recordAiJobFailure(
            UUID jobId,
            UUID adminUserId,
            String providerName,
            String failureCategory,
            String ipAddress) {
        requiresNewTx.executeWithoutResult(status -> assessmentRepository.updateAiJobStatus(jobId, "FAILED"));
        auditService.recordEvent(
                adminUserId,
                AuditAction.AI_GENERATION_JOB_FAILED,
                "AI_GENERATION_JOB",
                jobId.toString(),
                Map.of("provider", providerName, "failureCategory", failureCategory),
                ipAddress);
    }

    private static final java.util.Set<String> ADMIN_RESOLVABLE_PROPOSAL_STATUSES =
            java.util.Set.of("PENDING", "FACULTY_ACCEPTED", "FACULTY_EDITED", "FACULTY_REJECTED");

    @Transactional(readOnly = true)
    public List<CourseStudioDtos.AiProposalReviewHistoryResponse> listAiProposalHistory(UUID proposalId) {
        assessmentRepository.findProposalById(proposalId)
                .orElseThrow(() -> new ResourceNotFoundException("AI proposal not found."));
        return assessmentRepository.listProposalReviewHistory(proposalId);
    }

    @Transactional
    public CourseStudioDtos.AiProposalResponse reviewAiProposal(
            UUID proposalId,
            CourseStudioDtos.ReviewAiProposalRequest request,
            UUID adminUserId,
            String ipAddress) {
        CourseStudioDtos.AiProposalResponse proposal = assessmentRepository.findProposalById(proposalId)
                .orElseThrow(() -> new ResourceNotFoundException("AI proposal not found."));
        CourseStudioDtos.AiJobResponse job = assessmentRepository.findAiJobById(proposal.jobId())
                .orElseThrow(() -> new ResourceNotFoundException("AI generation job not found."));
        StudioValidationSupport.requireDraftVersion(requireVersion(job.targetCourseVersionId()));

        if (!ADMIN_RESOLVABLE_PROPOSAL_STATUSES.contains(proposal.reviewStatus())) {
            throw new InvalidOperationException("AI proposal has already been finally resolved.");
        }
        if (request.expectedUpdatedAt() != null && !request.expectedUpdatedAt().equals(proposal.updatedAt())) {
            throw new com.assessment.platform.exception.ResourceConflictException(
                    "AI proposal was modified concurrently; refresh and retry.");
        }

        String decision = request.decision();
        if (!"ACCEPTED".equals(decision) && !"EDITED_ACCEPTED".equals(decision) && !"REJECTED".equals(decision)) {
            throw new InvalidOperationException("Decision must be ACCEPTED, EDITED_ACCEPTED, or REJECTED.");
        }
        String basePayloadJson = proposal.editedPayloadJson() != null && !proposal.editedPayloadJson().isBlank()
                ? proposal.editedPayloadJson()
                : proposal.proposedPayloadJson();
        String effectivePayloadJson = basePayloadJson;
        if ("EDITED_ACCEPTED".equals(decision)) {
            if (request.editedPayloadJson() == null || request.editedPayloadJson().isBlank()) {
                throw new InvalidOperationException("EDITED_ACCEPTED requires editedPayloadJson.");
            }
            effectivePayloadJson = request.editedPayloadJson().trim();
        }

        UUID appliedId = null;
        if (!"REJECTED".equals(decision)) {
            AiProposalValidator.validateForProposalReview(proposal.proposalType(), effectivePayloadJson, objectMapper);
            appliedId = applyProposalToDraft(
                    job.targetCourseVersionId(),
                    proposal.proposalType(),
                    effectivePayloadJson,
                    request.targetChapterId(),
                    adminUserId);
        }

        CourseStudioDtos.AiProposalResponse reviewed = assessmentRepository.reviewProposal(
                proposalId,
                decision,
                "EDITED_ACCEPTED".equals(decision) ? effectivePayloadJson : null,
                appliedId,
                proposal.reviewStatus(),
                proposal.updatedAt(),
                adminUserId,
                request.reviewNotes());

        List<CourseStudioDtos.AiProposalResponse> allProposals = assessmentRepository.listProposalsByJob(job.id());
        boolean anyUnresolved = allProposals.stream()
                .anyMatch(p -> ADMIN_RESOLVABLE_PROPOSAL_STATUSES.contains(p.reviewStatus()));
        assessmentRepository.updateAiJobStatus(job.id(), anyUnresolved ? "PARTIALLY_REVIEWED" : "COMPLETED");

        auditService.recordEvent(
                adminUserId,
                AuditAction.AI_PROPOSAL_REVIEWED,
                "AI_GENERATION_PROPOSAL",
                proposalId.toString(),
                Map.of(
                        "actorRole", "ADMIN",
                        "previousStatus", proposal.reviewStatus(),
                        "decision", decision,
                        "jobId", job.id().toString()),
                ipAddress);
        return reviewed;
    }

    @Transactional
    public ControlPlaneDtos.AttemptAdjustmentResponse adjustAttemptScore(
            UUID attemptId,
            ControlPlaneDtos.AttemptAdjustmentRequest request,
            UUID adminUserId,
            String ipAddress) {
        AdminAssessmentJdbcRepository.AttemptScoreSnapshot snapshot = assessmentRepository
                .findAttemptSnapshot(attemptId)
                .orElseThrow(() -> new ResourceNotFoundException("Assessment attempt not found."));
        if (!"SUBMITTED".equals(snapshot.status())) {
            throw new InvalidOperationException("Only SUBMITTED attempts can be adjusted.");
        }

        ControlPlaneDtos.AttemptAdjustmentResponse created = assessmentRepository.insertAttemptAdjustment(
                attemptId,
                snapshot.scorePercent(),
                request.newScorePercent(),
                snapshot.passed(),
                request.newPassed(),
                request.adjustmentReason(),
                adminUserId);

        auditService.recordEvent(
                adminUserId,
                AuditAction.ATTEMPT_SCORE_ADJUSTED,
                "ASSESSMENT_ATTEMPT",
                attemptId.toString(),
                Map.of(
                        "previousScorePercent", snapshot.scorePercent(),
                        "newScorePercent", request.newScorePercent(),
                        "newPassed", request.newPassed()),
                ipAddress);
        return created;
    }

    @Transactional(readOnly = true)
    public List<ControlPlaneDtos.AttemptAdjustmentResponse> listAttemptAdjustments(UUID attemptId) {
        assessmentRepository.findAttemptSnapshot(attemptId)
                .orElseThrow(() -> new ResourceNotFoundException("Assessment attempt not found."));
        return assessmentRepository.listAttemptAdjustments(attemptId);
    }

    @Transactional(readOnly = true)
    public List<ControlPlaneDtos.AdminAttemptLookupResponse> listSubmittedAttemptsForOfferingByRegistrationNumber(
            UUID offeringId,
            String registrationNumber) {
        if (adminJdbcTemplate == null) {
            throw new IllegalStateException("Admin lookup datasource is not configured.");
        }
        UUID studentId = AdminOfferingAndGroupJdbcRepository.resolveActiveStudentIdByRegistrationNumber(
                adminJdbcTemplate, registrationNumber);
        return assessmentRepository.listSubmittedAttemptsForOfferingByStudent(offeringId, studentId);
    }

    private UUID applyProposalToDraft(
            UUID versionId,
            String proposalType,
            String payloadJson,
            UUID targetChapterId,
            UUID actorUserId) {
        return switch (proposalType) {
            case "CHAPTER_OUTLINE" -> {
                AiProposalDtos.ChapterProposalPayload chapter =
                        AiProposalValidator.parseAndValidateSingleChapter(payloadJson, objectMapper);
                StringBuilder summaryBuilder = new StringBuilder(chapter.summary());
                if (chapter.learningObjectives() != null && !chapter.learningObjectives().isEmpty()) {
                    summaryBuilder.append("\n\nLearning Objectives:\n");
                    for (String obj : chapter.learningObjectives()) {
                        summaryBuilder.append("- ").append(obj).append('\n');
                    }
                }
                int nextOrder = curriculumRepository.nextChapterOrder(versionId);
                yield curriculumRepository.insertChapter(
                        UUID.randomUUID(),
                        versionId,
                        UUID.randomUUID(),
                        nextOrder,
                        chapter.title(),
                        summaryBuilder.toString().trim()).id();
            }
            case "LESSON_OUTLINE" -> {
                UUID chapterId = resolveTargetChapterId(versionId, targetChapterId);
                AiProposalDtos.LessonProposalPayload lesson =
                        AiProposalValidator.parseAndValidateSingleLesson(payloadJson, objectMapper);
                StringBuilder markdown = new StringBuilder(lesson.contentMarkdown());
                if (lesson.learningObjectives() != null && !lesson.learningObjectives().isEmpty()) {
                    markdown.append("\n\n## Learning Objectives\n\n");
                    for (String obj : lesson.learningObjectives()) {
                        markdown.append("- ").append(obj).append('\n');
                    }
                }
                int nextOrder = curriculumRepository.nextLessonOrder(chapterId);
                UUID lessonId = curriculumRepository.insertLesson(
                        UUID.randomUUID(),
                        chapterId,
                        nextOrder,
                        lesson.title(),
                        markdown.toString().trim()).id();
                if (lesson.suggestedMaterials() != null && !lesson.suggestedMaterials().isEmpty()) {
                    int matOrder = curriculumRepository.nextMaterialOrder(lessonId);
                    for (AiProposalDtos.SuggestedMaterialPayload mat : lesson.suggestedMaterials()) {
                        curriculumRepository.insertMaterial(
                                UUID.randomUUID(),
                                lessonId,
                                matOrder++,
                                mat.materialType(),
                                mat.title(),
                                mat.contentUrl(),
                                mat.contentText());
                    }
                }
                yield lessonId;
            }
            case "MCQ_QUESTION" -> {
                UUID chapterId = resolveTargetChapterId(versionId, targetChapterId);
                AiProposalDtos.McqProposalPayload mcq =
                        AiProposalValidator.parseAndValidateSingleMcq(payloadJson, objectMapper);
                UUID quizId = assessmentRepository.listAssessmentsByChapter(chapterId).stream()
                        .filter(a -> "QUIZ".equals(a.assessmentType()) && a.isActive())
                        .map(CourseStudioDtos.AssessmentResponse::id)
                        .findFirst()
                        .orElseGet(() -> assessmentRepository.insertAssessment(
                                UUID.randomUUID(), versionId, chapterId, "QUIZ",
                                "Chapter Quiz", "Answer all questions.", 70, true, true, null).id());

                UUID qId = UUID.randomUUID();
                int qOrder = assessmentRepository.nextQuestionOrder(quizId);
                String fullExplanation = "[" + mcq.difficulty() + " · " + mcq.topicTag()
                        + ("MULTIPLE_CHOICE".equals(mcq.questionType())
                                ? " · partialCredit=" + mcq.partialCreditEnabled()
                                : "")
                        + "] " + mcq.explanationMarkdown();
                assessmentRepository.insertQuestion(
                        qId,
                        quizId,
                        qOrder,
                        mcq.questionType(),
                        mcq.promptMarkdown(),
                        mcq.points(),
                        fullExplanation,
                        true);

                for (int i = 0; i < mcq.options().size(); i++) {
                    AiProposalDtos.McqOptionPayload opt = mcq.options().get(i);
                    assessmentRepository.insertOption(
                            UUID.randomUUID(),
                            qId,
                            i + 1,
                            opt.optionText(),
                            Boolean.TRUE.equals(opt.isCorrect()),
                            true);
                }
                yield qId;
            }
            case "CODING_PROBLEM" -> {
                UUID chapterId = resolveTargetChapterId(versionId, targetChapterId);
                AiProposalDtos.CodingProposalPayload coding =
                        AiProposalValidator.parseAndValidateSingleCoding(payloadJson, objectMapper);
                UUID probId = UUID.randomUUID();
                String fullPrompt = coding.promptMarkdown()
                        + "\n\n### Input Format\n" + coding.inputFormat()
                        + "\n\n### Output Format\n" + coding.outputFormat()
                        + "\n\n### Constraints\n" + coding.constraints();

                assessmentRepository.insertCodingProblem(
                        probId,
                        chapterId,
                        coding.title(),
                        fullPrompt,
                        coding.starterCode(),
                        coding.passingScorePercent(),
                        coding.timeLimitMs(),
                        coding.memoryLimitMb(),
                        actorUserId);

                int caseOrder = 1;
                for (AiProposalDtos.CodingTestCasePayload tc : coding.publicTestCases()) {
                    assessmentRepository.insertTestCase(
                            UUID.randomUUID(),
                            probId,
                            caseOrder++,
                            true,
                            tc.inputData(),
                            tc.expectedOutput(),
                            tc.weight());
                }
                for (AiProposalDtos.CodingTestCasePayload tc : coding.hiddenTestCases()) {
                    assessmentRepository.insertTestCase(
                            UUID.randomUUID(),
                            probId,
                            caseOrder++,
                            false,
                            tc.inputData(),
                            tc.expectedOutput(),
                            tc.weight());
                }
                assessmentRepository.insertAssessment(
                        UUID.randomUUID(),
                        versionId,
                        chapterId,
                        "CODING",
                        coding.title(),
                        fullPrompt,
                        coding.passingScorePercent(),
                        true,
                        true,
                        probId);
                yield probId;
            }
            default -> throw new InvalidOperationException("Unsupported AI proposal type.");
        };
    }

    private UUID resolveTargetChapterId(UUID versionId, UUID targetChapterId) {
        if (targetChapterId != null) {
            CourseStudioDtos.ChapterResponse chapter = requireChapter(targetChapterId);
            if (!versionId.equals(chapter.courseVersionId())) {
                throw new InvalidOperationException("Target chapter belongs to a different course version.");
            }
            return targetChapterId;
        }
        return curriculumRepository.listChapters(versionId).stream()
                .map(CourseStudioDtos.ChapterResponse::id)
                .findFirst()
                .orElseThrow(() -> new InvalidOperationException(
                        "Create or accept a chapter before applying lesson or assessment proposals."));
    }

    public static String sha256Hex(String input) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest((input == null ? "" : input).getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 unavailable", ex);
        }
    }

    private CourseStudioDtos.ChapterResponse requireChapter(UUID chapterId) {
        return curriculumRepository.findChapterById(chapterId)
                .orElseThrow(() -> new ResourceNotFoundException("Chapter not found."));
    }

    private CourseStudioDtos.CourseVersionResponse requireVersion(UUID versionId) {
        return courseRepository.findVersionById(versionId)
                .orElseThrow(() -> new ResourceNotFoundException("Course version not found."));
    }
}
