package com.assessment.platform.service;

import com.assessment.platform.ai.AiProposalDtos;
import com.assessment.platform.ai.AiProvider;
import com.assessment.platform.ai.AiProviderException;
import com.assessment.platform.ai.AiRateLimitExceededException;
import com.assessment.platform.ai.AiRateLimiter;
import com.assessment.platform.ai.extract.ExtractedSyllabusDocument;
import com.assessment.platform.ai.extract.SyllabusDocumentExtractionService;
import com.assessment.platform.ai.extract.SyllabusDocumentProperties;
import com.assessment.platform.ai.extract.SyllabusUploadSecuritySupport;
import com.assessment.platform.audit.AuditAction;
import com.assessment.platform.audit.AuditService;
import com.assessment.platform.dto.AiCourseStudioDtos;
import com.assessment.platform.dto.CourseStudioDtos;
import com.assessment.platform.exception.InvalidOperationException;
import com.assessment.platform.exception.ResourceConflictException;
import com.assessment.platform.exception.ResourceNotFoundException;
import com.assessment.platform.repository.AdminAssessmentJdbcRepository;
import com.assessment.platform.repository.AdminCourseJdbcRepository;
import com.assessment.platform.repository.AdminCurriculumJdbcRepository;
import com.assessment.platform.repository.AiCourseStudioJdbcRepository;
import jakarta.annotation.PreDestroy;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.multipart.MultipartFile;

@Service
public class AiCourseGenerationService {

    private static final Logger log = LoggerFactory.getLogger(AiCourseGenerationService.class);
    private static final int DEFAULT_MCQ_COUNT_PER_CHAPTER = 10;
    private static final String ONLINE_LIMITATION_NOTICE =
            "Live external web crawling is disabled in this environment; online learning materials are limited to "
                    + "authoritative official documentation references and marked NEEDS_REVIEW for Admin verification.";

    private final AdminCourseJdbcRepository courseRepository;
    private final AdminCurriculumJdbcRepository curriculumRepository;
    private final AdminAssessmentJdbcRepository assessmentRepository;
    private final AiCourseStudioJdbcRepository aiStudioRepository;
    private final AdminCodingValidationService codingValidationService;
    private final SyllabusDocumentExtractionService extractionService;
    private final SyllabusDocumentProperties uploadProperties;
    private final AiProvider aiProvider;
    private final AiRateLimiter aiRateLimiter;
    private final AuditService auditService;
    private final TransactionTemplate requiresNewTx;
    private final ExecutorService executorService;
    private final Set<UUID> inFlightJobIds = ConcurrentHashMap.newKeySet();

    @Value("${app.ai.stale-job-timeout-seconds:300}")
    private int staleJobTimeoutSeconds = 300;

    @Autowired
    public AiCourseGenerationService(
            AdminCourseJdbcRepository courseRepository,
            AdminCurriculumJdbcRepository curriculumRepository,
            AdminAssessmentJdbcRepository assessmentRepository,
            AiCourseStudioJdbcRepository aiStudioRepository,
            AdminCodingValidationService codingValidationService,
            SyllabusDocumentExtractionService extractionService,
            SyllabusDocumentProperties uploadProperties,
            AiProvider aiProvider,
            AiRateLimiter aiRateLimiter,
            AuditService auditService,
            PlatformTransactionManager transactionManager) {
        this(
                courseRepository,
                curriculumRepository,
                assessmentRepository,
                aiStudioRepository,
                codingValidationService,
                extractionService,
                uploadProperties,
                aiProvider,
                aiRateLimiter,
                auditService,
                transactionManager,
                createDefaultExecutor());
    }

    public AiCourseGenerationService(
            AdminCourseJdbcRepository courseRepository,
            AdminCurriculumJdbcRepository curriculumRepository,
            AdminAssessmentJdbcRepository assessmentRepository,
            AiCourseStudioJdbcRepository aiStudioRepository,
            AdminCodingValidationService codingValidationService,
            SyllabusDocumentExtractionService extractionService,
            SyllabusDocumentProperties uploadProperties,
            AiProvider aiProvider,
            AiRateLimiter aiRateLimiter,
            AuditService auditService,
            PlatformTransactionManager transactionManager,
            ExecutorService executorService) {
        this.courseRepository = courseRepository;
        this.curriculumRepository = curriculumRepository;
        this.assessmentRepository = assessmentRepository;
        this.aiStudioRepository = aiStudioRepository;
        this.codingValidationService = codingValidationService;
        this.extractionService = extractionService;
        this.uploadProperties = uploadProperties;
        this.aiProvider = aiProvider;
        this.aiRateLimiter = aiRateLimiter;
        this.auditService = auditService;
        TransactionTemplate tx = new TransactionTemplate(transactionManager);
        tx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        this.requiresNewTx = tx;
        this.executorService = executorService;
    }

    private static ExecutorService createDefaultExecutor() {
        AtomicInteger counter = new AtomicInteger(1);
        return Executors.newFixedThreadPool(2, runnable -> {
            Thread t = new Thread(runnable, "ai-course-gen-" + counter.getAndIncrement());
            t.setDaemon(true);
            return t;
        });
    }

    @EventListener(ApplicationReadyEvent.class)
    public void recoverOrphanedJobsOnStartup() {
        if (aiStudioRepository == null || requiresNewTx == null) {
            return;
        }
        try {
            Integer marked = requiresNewTx.execute(st ->
                    aiStudioRepository.markOrphanedRunningJobsFailed(
                            "Previous generation was interrupted by a server restart; click Retry to resume remaining chapters."));
            if (marked != null && marked > 0) {
                log.warn("Recovered orphaned RUNNING AI course generation jobs on startup count={}", marked);
            }
        } catch (DataAccessException ex) {
            log.debug("Skipping orphaned AI job startup cleanup: {}", ex.getClass().getSimpleName());
        }
    }

    @PreDestroy
    public void shutdownExecutor() {
        executorService.shutdownNow();
        if (aiStudioRepository == null || requiresNewTx == null) {
            return;
        }
        for (UUID jobId : List.copyOf(inFlightJobIds)) {
            try {
                requiresNewTx.executeWithoutResult(st ->
                        aiStudioRepository.markJobFailed(
                                jobId,
                                "INTERRUPTED",
                                "SERVER_RESTART",
                                "Generation interrupted by server shutdown; click Retry to resume remaining chapters."));
            } catch (Exception ex) {
                log.debug("Failed to mark in-flight AI job FAILED on shutdown jobId={}", jobId, ex);
            }
        }
    }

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
        CourseStudioDtos.CourseSummaryResponse course = courseRepository.findCourseById(courseId)
                .orElseThrow(() -> new ResourceNotFoundException("Course not found."));
        if (!"ACTIVE".equals(course.status())) {
            throw new InvalidOperationException("Cannot generate content for an archived course.");
        }

        checkRateLimit(courseId, adminUserId, ipAddress);

        if (syllabusFile == null || syllabusFile.isEmpty()) {
            throw new InvalidOperationException("Please upload a non-empty syllabus document (.pdf, .docx, or .txt).");
        }
        List<MultipartFile> nonEmptyMaterials = studyMaterialFiles == null
                ? List.of()
                : studyMaterialFiles.stream().filter(f -> f != null && !f.isEmpty()).toList();
        if (nonEmptyMaterials.size() > uploadProperties.getMaxStudyMaterialFiles()) {
            throw new InvalidOperationException(
                    "Maximum " + uploadProperties.getMaxStudyMaterialFiles() + " study material files may be uploaded per generation.");
        }
        long totalUploadBytes = syllabusFile.getSize();
        for (MultipartFile matFile : nonEmptyMaterials) {
            totalUploadBytes += Math.max(0L, matFile.getSize());
        }
        if (totalUploadBytes > uploadProperties.getMaxTotalUploadBytes()) {
            long maxTotalMb = Math.max(1L, uploadProperties.getMaxTotalUploadBytes() / (1024L * 1024L));
            throw new InvalidOperationException(
                    "Total upload size exceeds the maximum aggregate limit of " + maxTotalMb + " MB across syllabus and study materials.");
        }

        ExtractedSyllabusDocument syllabusDoc = extractionService.extractSyllabusUpload(syllabusFile, course.title() + " Syllabus");

        List<ExtractedSyllabusDocument> materialDocs = new ArrayList<>();
        int totalPresentationSlides = 0;
        long totalPresentationExtractedChars = 0L;
        long totalExtractedChars = syllabusDoc.extractedText() != null ? syllabusDoc.extractedText().length() : 0L;
        if (totalExtractedChars > uploadProperties.getMaxTotalExtractedChars()) {
            throw new InvalidOperationException(
                    "Total extracted syllabus and study-material length for '" + syllabusDoc.sanitizedFilename()
                            + "' (" + totalExtractedChars + " characters) exceeds maximum allowed "
                            + uploadProperties.getMaxTotalExtractedChars() + " characters.");
        }
        int presentationCount = 0;
        for (MultipartFile matFile : nonEmptyMaterials) {
            // Sequential extraction keeps only one active POI workbook in memory and cleans temp files per iteration.
            ExtractedSyllabusDocument matDoc = extractionService.extractStudyMaterialUpload(matFile, null);
            int docChars = matDoc.extractedText() != null ? matDoc.extractedText().length() : 0;
            totalExtractedChars += docChars;
            if (isPresentationSourceType(matDoc.sourceType())) {
                presentationCount++;
                totalPresentationSlides += matDoc.unitCount();
                totalPresentationExtractedChars += docChars;
                log.info(
                        "AI course presentation counted phase=EXTRACTION courseId={} index={} filename={} sourceType={} slideCount={} aggregateSlideCount={} maxAggregateSlides={} extractedChars={} aggregatePresentationChars={} maxAggregatePresentationChars={} totalExtractedChars={} maxTotalExtractedChars={}",
                        courseId,
                        presentationCount,
                        matDoc.sanitizedFilename(),
                        matDoc.sourceType(),
                        matDoc.unitCount(),
                        totalPresentationSlides,
                        uploadProperties.getMaxTotalPresentationSlides(),
                        docChars,
                        totalPresentationExtractedChars,
                        uploadProperties.getMaxTotalPresentationExtractedChars(),
                        totalExtractedChars,
                        uploadProperties.getMaxTotalExtractedChars());
                if (totalPresentationSlides > uploadProperties.getMaxTotalPresentationSlides()) {
                    throw new InvalidOperationException(
                            "Total presentation slide count after '" + matDoc.sanitizedFilename()
                                    + "' (" + totalPresentationSlides
                                    + ") exceeds maximum allowed "
                                    + uploadProperties.getMaxTotalPresentationSlides()
                                    + " slides per course generation.");
                }
                if (totalPresentationExtractedChars > uploadProperties.getMaxTotalPresentationExtractedChars()) {
                    throw new InvalidOperationException(
                            "Total extracted presentation text after '" + matDoc.sanitizedFilename()
                                    + "' (" + totalPresentationExtractedChars
                                    + " characters) exceeds maximum allowed "
                                    + uploadProperties.getMaxTotalPresentationExtractedChars()
                                    + " characters across presentations.");
                }
            }
            if (totalExtractedChars > uploadProperties.getMaxTotalExtractedChars()) {
                throw new InvalidOperationException(
                        "Total extracted syllabus and study-material text after '" + matDoc.sanitizedFilename()
                                + "' (" + totalExtractedChars
                                + " characters) exceeds maximum allowed "
                                + uploadProperties.getMaxTotalExtractedChars()
                                + " characters.");
            }
            materialDocs.add(matDoc);
        }
        if (presentationCount > 0 || !materialDocs.isEmpty()) {
            log.info(
                    "AI course aggregate extraction summary phase=EXTRACTION courseId={} presentationCount={} aggregateSlideCount={} maxAggregateSlides={} aggregatePresentationChars={} maxAggregatePresentationChars={} totalExtractedChars={} maxTotalExtractedChars={}",
                    courseId,
                    presentationCount,
                    totalPresentationSlides,
                    uploadProperties.getMaxTotalPresentationSlides(),
                    totalPresentationExtractedChars,
                    uploadProperties.getMaxTotalPresentationExtractedChars(),
                    totalExtractedChars,
                    uploadProperties.getMaxTotalExtractedChars());
        }

        String lang = normalizeOrDefault(courseLanguage, "English", 50);
        String difficulty = normalizeOrDefault(difficultyLevel, "University undergraduate", 60);
        String progLang = normalizeOrDefault(programmingLanguage, "Java 21", 30);
        boolean effectiveUseUploaded = useUploadedDocuments && !materialDocs.isEmpty();

        UUID versionId = UUID.randomUUID();
        UUID jobId = UUID.randomUUID();

        requiresNewTx.executeWithoutResult(status -> {
            int nextVersionNum = courseRepository.nextVersionNumber(courseId);
            String versionTitle = truncate(course.title() + " (AI Draft v" + nextVersionNum + ")", 255);
            courseRepository.insertVersion(
                    versionId,
                    courseId,
                    nextVersionNum,
                    versionTitle,
                    course.description(),
                    "AI_GENERATED",
                    "PENDING_REVIEW",
                    adminUserId);

            String primarySourceType = materialDocs.isEmpty() ? syllabusDoc.sourceType() : "MULTI_SOURCE_COURSE";
            aiStudioRepository.insertCourseGenerationJob(
                    jobId,
                    versionId,
                    adminUserId,
                    aiProvider.providerName(),
                    "FULL_COURSE_DRAFT",
                    null,
                    primarySourceType,
                    syllabusDoc.sanitizedFilename(),
                    truncate(course.code() + " — " + course.title(), 255),
                    syllabusDoc.extractedText(),
                    syllabusDoc.sha256Hex(),
                    lang,
                    difficulty,
                    progLang,
                    effectiveUseUploaded,
                    useOnlineMaterials,
                    "READING_SYLLABUS",
                    "Extracted syllabus (" + syllabusDoc.sanitizedFilename() + ") and "
                            + materialDocs.size() + " study material file(s).");

            int order = 1;
            aiStudioRepository.insertJobSource(
                    UUID.randomUUID(),
                    jobId,
                    order++,
                    "SYLLABUS",
                    syllabusDoc.sourceType(),
                    syllabusDoc.sanitizedFilename(),
                    syllabusDoc.documentTitle(),
                    syllabusDoc.sha256Hex(),
                    syllabusDoc.unitCount(),
                    syllabusDoc.extractedText().length(),
                    syllabusDoc.extractedText(),
                    syllabusDoc.unitBoundaries(),
                    syllabusDoc.warnings());

            for (ExtractedSyllabusDocument mat : materialDocs) {
                aiStudioRepository.insertJobSource(
                        UUID.randomUUID(),
                        jobId,
                        order++,
                        "STUDY_MATERIAL",
                        mat.sourceType(),
                        mat.sanitizedFilename(),
                        mat.documentTitle(),
                        mat.sha256Hex(),
                        mat.unitCount(),
                        mat.extractedText().length(),
                        mat.extractedText(),
                        mat.unitBoundaries(),
                        mat.warnings());
            }

            auditService.recordEvent(
                    adminUserId,
                    AuditAction.AI_COURSE_GENERATION_STARTED,
                    "AI_GENERATION_JOB",
                    jobId.toString(),
                    Map.of(
                            "courseId", courseId.toString(),
                            "courseVersionId", versionId.toString(),
                            "studyMaterialCount", materialDocs.size(),
                            "useOnlineMaterials", useOnlineMaterials),
                    ipAddress);
        });

        AiCourseStudioDtos.AiCourseGenerationStatusResponse started = getJobStatus(jobId);
        executorService.submit(() -> executeFullCourseGeneration(jobId, adminUserId, ipAddress));
        return started;
    }

    public AiCourseStudioDtos.AiCourseGenerationStatusResponse retryFailedJob(
            UUID jobId,
            UUID adminUserId,
            String ipAddress) {
        AiCourseStudioDtos.AiCourseGenerationStatusResponse current = getJobStatus(jobId);
        if (!"FULL_COURSE_DRAFT".equals(current.jobScope())) {
            throw new ResourceConflictException(
                    "Only full course generation jobs can be retried (job scope is " + current.jobScope() + ").");
        }
        if (!"FAILED".equals(current.status()) && !"RUNNING".equals(current.status())) {
            throw new ResourceConflictException(
                    "Only FAILED or stale RUNNING course generation jobs can be retried (current status is "
                            + current.status() + ").");
        }
        if (inFlightJobIds.contains(jobId)) {
            throw new ResourceConflictException(
                    "Course generation job is currently executing in this backend instance.");
        }
        checkRateLimit(current.courseId(), adminUserId, ipAddress);
        Integer updated = requiresNewTx.execute(status -> "FAILED".equals(current.status())
                ? aiStudioRepository.prepareJobForRetry(
                        jobId,
                        "IDENTIFYING_UNITS",
                        "Resuming course generation cleanly...")
                : aiStudioRepository.prepareStaleRunningJobForRetry(
                        jobId,
                        "IDENTIFYING_UNITS",
                        "Resuming course generation cleanly...",
                        staleJobTimeoutSeconds));
        if (updated == null || updated != 1) {
            AiCourseStudioDtos.AiCourseGenerationStatusResponse latest = getJobStatus(jobId);
            String reason = "RUNNING".equals(latest.status())
                    ? "Course generation job is still RUNNING (retry is allowed if no progress occurs for "
                            + staleJobTimeoutSeconds + "s)."
                    : "Course generation job could not be retried because its current status is "
                            + latest.status() + ".";
            throw new ResourceConflictException(reason);
        }
        AiCourseStudioDtos.AiCourseGenerationStatusResponse prepared = getJobStatus(jobId);
        executorService.submit(() -> executeFullCourseGeneration(jobId, adminUserId, ipAddress));
        return prepared;
    }

    public AiCourseStudioDtos.AiCourseGenerationStatusResponse regenerateChapter(
            UUID chapterId,
            String feedback,
            UUID adminUserId,
            String ipAddress) {
        CourseStudioDtos.ChapterResponse chapter = curriculumRepository.findChapterById(chapterId)
                .orElseThrow(() -> new ResourceNotFoundException("Chapter not found."));
        CourseStudioDtos.CourseVersionResponse version = courseRepository.findVersionById(chapter.courseVersionId())
                .orElseThrow(() -> new ResourceNotFoundException("Course version not found."));
        StudioValidationSupport.requireDraftVersion(version);
        CourseStudioDtos.CourseSummaryResponse course = courseRepository.findCourseById(version.courseId())
                .orElseThrow(() -> new ResourceNotFoundException("Course not found."));

        checkRateLimit(course.id(), adminUserId, ipAddress);

        AiCourseStudioJdbcRepository.JobRecord baseJob = aiStudioRepository
                .findLatestFullCourseJobForVersion(version.id())
                .orElse(null);

        List<AiCourseStudioJdbcRepository.JobSourceRecord> sources = baseJob != null
                ? aiStudioRepository.listJobSources(baseJob.id())
                : List.of();
        AiCourseStudioJdbcRepository.JobSourceRecord syllabusSrc = sources.stream()
                .filter(s -> "SYLLABUS".equals(s.sourceRole()))
                .findFirst()
                .orElse(null);
        List<AiProposalDtos.StudyMaterialContext> matContexts = toStudyMaterialContexts(sources);
        validateAggregateExtractionLimits("CHAPTER_REGENERATION", chapterId, syllabusSrc, matContexts);

        String syllabusText = syllabusSrc != null
                ? syllabusSrc.extractedText()
                : (chapter.title() + "\n" + (chapter.summary() != null ? chapter.summary() : ""));
        String lang = baseJob != null ? baseJob.courseLanguage() : "English";
        String diff = baseJob != null ? baseJob.difficultyLevel() : "University undergraduate";
        String progLang = baseJob != null ? baseJob.programmingLanguage() : "Java 21";
        boolean useDocs = baseJob == null || baseJob.useUploadedDocuments();
        boolean useOnline = baseJob != null && baseJob.useOnlineMaterials();

        UUID regenJobId = UUID.randomUUID();
        requiresNewTx.executeWithoutResult(st -> {
            aiStudioRepository.insertCourseGenerationJob(
                    regenJobId,
                    version.id(),
                    adminUserId,
                    aiProvider.providerName(),
                    "CHAPTER_REGENERATION",
                    chapterId,
                    "SYLLABUS_TEXT",
                    syllabusSrc != null ? syllabusSrc.sanitizedFilename() : null,
                    truncate("Regenerate Ch " + chapter.chapterOrder() + ": " + chapter.title(), 255),
                    syllabusText,
                    AdminAssessmentService.sha256Hex(syllabusText),
                    lang,
                    diff,
                    progLang,
                    useDocs,
                    useOnline,
                    "GENERATING_LESSONS",
                    "Regenerating Chapter " + chapter.chapterOrder() + " content...");
        });

        try {
            List<String> allTitles = curriculumRepository.listChapters(version.id()).stream()
                    .map(CourseStudioDtos.ChapterResponse::title)
                    .toList();
            AiProposalDtos.BlueprintChapterPayload blueprint = new AiProposalDtos.BlueprintChapterPayload(
                    chapter.chapterOrder(),
                    chapter.title(),
                    chapter.summary() != null ? chapter.summary() : chapter.title(),
                    List.of("Understand and apply " + chapter.title()),
                    List.of(chapter.title()),
                    90,
                    "Chapter " + chapter.chapterOrder());
            AiProposalDtos.ChapterGenerationContext chCtx = new AiProposalDtos.ChapterGenerationContext(
                    version.id(),
                    course.code(),
                    course.title(),
                    blueprint,
                    allTitles,
                    syllabusText,
                    matContexts,
                    lang,
                    diff,
                    progLang,
                    useDocs,
                    useOnline,
                    DEFAULT_MCQ_COUNT_PER_CHAPTER,
                    feedback);

            AiProposalDtos.ChapterContentSpec generated = aiProvider.generateChapterContent(chCtx);

            UUID codingProblemId = requiresNewTx.execute(st -> {
                StudioValidationSupport.requireDraftVersion(courseRepository.findVersionById(version.id()).orElseThrow());
                aiStudioRepository.clearChapterChildrenForRegeneration(chapterId);
                UUID probId = persistGeneratedChapterChildren(version.id(), chapterId, generated, adminUserId);
                aiStudioRepository.updateJobProgress(
                        regenJobId,
                        "COMPLETED",
                        "PREPARING_REVIEW_STUDIO",
                        "Regenerated Chapter " + chapter.chapterOrder() + " successfully.",
                        1,
                        1);
                auditService.recordEvent(
                        adminUserId,
                        AuditAction.AI_CHAPTER_REGENERATED,
                        "CHAPTER",
                        chapterId.toString(),
                        Map.of("jobId", regenJobId.toString(), "courseVersionId", version.id().toString()),
                        ipAddress);
                return probId;
            });

            if (codingProblemId != null) {
                codingValidationService.tryAutoEnqueue(codingProblemId, adminUserId);
            }
            return getJobStatus(regenJobId);
        } catch (AiProviderException ex) {
            requiresNewTx.executeWithoutResult(st ->
                    aiStudioRepository.markJobFailed(regenJobId, "GENERATING_LESSONS", ex.getCategory().name(), ex.getMessage()));
            throw ex;
        } catch (RuntimeException ex) {
            requiresNewTx.executeWithoutResult(st ->
                    aiStudioRepository.markJobFailed(regenJobId, "GENERATING_LESSONS", "UNEXPECTED_ERROR",
                            "Chapter regeneration failed: " + ex.getMessage()));
            throw new AiProviderException(
                    AiProviderException.ErrorCategory.PROVIDER_UNAVAILABLE,
                    "Chapter regeneration failed unexpectedly.");
        }
    }

    public AiCourseStudioDtos.AiCourseGenerationStatusResponse getJobStatus(UUID jobId) {
        AiCourseStudioJdbcRepository.JobRecord job = aiStudioRepository.findJobRecord(jobId)
                .orElseThrow(() -> new ResourceNotFoundException("AI generation job not found."));
        List<AiCourseStudioDtos.AiGenerationJobSourceResponse> sources = aiStudioRepository.listJobSourceSummaries(jobId).stream()
                .map(s -> new AiCourseStudioDtos.AiGenerationJobSourceResponse(
                        s.id(),
                        s.sourceOrder(),
                        s.sourceRole(),
                        s.sourceType(),
                        s.sanitizedFilename(),
                        s.sourceTitle(),
                        s.fileSha256(),
                        s.unitCount(),
                        s.extractedCharCount(),
                        s.unitBoundaries(),
                        s.warnings(),
                        s.createdAt()))
                .toList();
        return new AiCourseStudioDtos.AiCourseGenerationStatusResponse(
                job.id(),
                job.courseId(),
                job.targetCourseVersionId(),
                job.jobScope(),
                job.targetChapterId(),
                job.status(),
                job.currentStage(),
                job.stageMessage(),
                job.chaptersPlanned(),
                job.chaptersCompleted(),
                job.courseLanguage(),
                job.difficultyLevel(),
                job.programmingLanguage(),
                job.useUploadedDocuments(),
                job.useOnlineMaterials(),
                job.providerName(),
                job.errorCategory(),
                job.errorMessage(),
                job.useOnlineMaterials() ? ONLINE_LIMITATION_NOTICE : null,
                sources,
                job.createdAt(),
                job.updatedAt(),
                job.completedAt());
    }

    public void executeFullCourseGeneration(UUID jobId, UUID adminUserId, String ipAddress) {
        if (!inFlightJobIds.add(jobId)) {
            log.warn("Skipping duplicate AI course generation execution jobId={}", jobId);
            return;
        }
        String activeStage = "READING_SYLLABUS";
        try {
            AiCourseStudioJdbcRepository.JobRecord job = aiStudioRepository.findJobRecord(jobId)
                    .orElseThrow(() -> new ResourceNotFoundException("Job not found."));
            List<AiCourseStudioJdbcRepository.JobSourceRecord> sources = aiStudioRepository.listJobSources(jobId);
            AiCourseStudioJdbcRepository.JobSourceRecord syllabusSrc = sources.stream()
                    .filter(s -> "SYLLABUS".equals(s.sourceRole()))
                    .findFirst()
                    .orElseThrow(() -> new IllegalStateException("Syllabus source missing for job " + jobId));
            CourseStudioDtos.CourseSummaryResponse course = courseRepository.findCourseById(job.courseId())
                    .orElseThrow(() -> new ResourceNotFoundException("Course not found."));
            List<AiProposalDtos.StudyMaterialContext> matContexts = toStudyMaterialContexts(sources);
            validateAggregateExtractionLimits("GENERATION", jobId, syllabusSrc, matContexts);

            activeStage = "DESIGNING_CHAPTERS";
            requiresNewTx.executeWithoutResult(st ->
                    aiStudioRepository.updateJobProgress(
                            jobId, "RUNNING", "DESIGNING_CHAPTERS",
                            "Analyzing syllabus units and designing ordered chapter structure...", null, null));

            AiProposalDtos.CourseGenerationContext blueprintCtx = new AiProposalDtos.CourseGenerationContext(
                    job.targetCourseVersionId(),
                    course.code(),
                    course.title(),
                    course.description(),
                    syllabusSrc.sanitizedFilename(),
                    syllabusSrc.sourceType(),
                    syllabusSrc.extractedText(),
                    matContexts,
                    job.courseLanguage(),
                    job.difficultyLevel(),
                    job.programmingLanguage(),
                    job.useUploadedDocuments(),
                    job.useOnlineMaterials());

            List<AiCourseStudioJdbcRepository.PersistedBlueprintChapter> existingChapters =
                    aiStudioRepository.listPersistedBlueprintChapters(job.targetCourseVersionId());
            final AiProposalDtos.CourseBlueprintSpec blueprint;
            final List<UUID> chapterIds;
            final int planned;

            if (existingChapters != null && !existingChapters.isEmpty()) {
                List<AiCourseStudioJdbcRepository.PersistedBlueprintChapter> orderedExisting = existingChapters.stream()
                        .sorted(java.util.Comparator.comparingInt(AiCourseStudioJdbcRepository.PersistedBlueprintChapter::chapterOrder))
                        .toList();
                List<AiProposalDtos.BlueprintChapterPayload> reusedPayloads = new ArrayList<>(orderedExisting.size());
                List<UUID> reusedIds = new ArrayList<>(orderedExisting.size());
                for (AiCourseStudioJdbcRepository.PersistedBlueprintChapter existing : orderedExisting) {
                    reusedIds.add(existing.id());
                    reusedPayloads.add(new AiProposalDtos.BlueprintChapterPayload(
                            existing.chapterOrder(),
                            existing.title(),
                            existing.summary(),
                            existing.learningObjectives(),
                            existing.topicsCovered(),
                            existing.estimatedLearningMinutes(),
                            "Chapter " + existing.chapterOrder()));
                }
                blueprint = new AiProposalDtos.CourseBlueprintSpec(reusedPayloads);
                chapterIds = reusedIds;
                planned = reusedPayloads.size();
                log.info("Reusing existing persisted chapter blueprint jobId={} courseVersionId={} chapters={}",
                        jobId, job.targetCourseVersionId(), planned);
                requiresNewTx.executeWithoutResult(st -> aiStudioRepository.updateJobProgress(
                        jobId, "RUNNING", "GENERATING_LESSONS",
                        "Reusing persisted " + planned + "-chapter blueprint and resuming incomplete chapters...",
                        planned, 0));
            } else {
                log.info("AI course blueprint generation started jobId={} courseId={}", jobId, course.id());
                long blueprintStartMs = System.currentTimeMillis();
                blueprint = aiProvider.generateCourseBlueprint(blueprintCtx);
                planned = blueprint.chapters().size();
                log.info("AI course blueprint generation completed jobId={} chaptersPlanned={} elapsedMs={}",
                        jobId, planned, System.currentTimeMillis() - blueprintStartMs);

                chapterIds = requiresNewTx.execute(st -> {
                    List<UUID> ids = new ArrayList<>();
                    for (AiProposalDtos.BlueprintChapterPayload ch : blueprint.chapters()) {
                        ids.add(aiStudioRepository.insertAiChapterIfAbsent(
                                job.targetCourseVersionId(),
                                ch.chapterOrder(),
                                ch.title(),
                                ch.summary(),
                                ch.learningObjectives(),
                                ch.topicsCovered(),
                                ch.estimatedLearningMinutes()));
                    }
                    aiStudioRepository.updateJobProgress(
                            jobId, "RUNNING", "GENERATING_LESSONS",
                            "Structured " + planned + " chapters. Generating lessons, quizzes, and coding labs...",
                            planned, 0);
                    return ids;
                });
            }

            List<String> allTitles = blueprint.chapters().stream()
                    .map(AiProposalDtos.BlueprintChapterPayload::title)
                    .toList();
            List<UUID> codingProblemIdsToValidate = new ArrayList<>();

            for (int i = 0; i < blueprint.chapters().size(); i++) {
                AiProposalDtos.BlueprintChapterPayload ch = blueprint.chapters().get(i);
                UUID chapterId = chapterIds.get(i);

                boolean alreadyDone = Boolean.TRUE.equals(requiresNewTx.execute(st ->
                        aiStudioRepository.chapterHasGeneratedContent(chapterId)));
                if (alreadyDone) {
                    int completedCount = i + 1;
                    requiresNewTx.executeWithoutResult(st -> aiStudioRepository.updateJobProgress(
                            jobId, "RUNNING", "GENERATING_LESSONS",
                            "Chapter " + completedCount + " of " + planned + " already preserved; continuing...",
                            planned, completedCount));
                    continue;
                }

                activeStage = "GENERATING_CHAPTER_CONTENT";
                final int currentIdx = i + 1;
                final int completedBefore = i;
                requiresNewTx.executeWithoutResult(st -> aiStudioRepository.updateJobProgress(
                        jobId, "RUNNING", "GENERATING_LESSONS",
                        "Generating lessons, materials, MCQ quiz, and Java 21 coding lab for Chapter "
                                + currentIdx + " of " + planned + " (" + ch.title() + ")...",
                        planned, completedBefore));

                AiProposalDtos.ChapterGenerationContext chCtx = new AiProposalDtos.ChapterGenerationContext(
                        job.targetCourseVersionId(),
                        course.code(),
                        course.title(),
                        ch,
                        allTitles,
                        syllabusSrc.extractedText(),
                        matContexts,
                        job.courseLanguage(),
                        job.difficultyLevel(),
                        job.programmingLanguage(),
                        job.useUploadedDocuments(),
                        job.useOnlineMaterials(),
                        DEFAULT_MCQ_COUNT_PER_CHAPTER,
                        null);

                log.info("AI chapter generation started jobId={} chapterOrder={}/{} chapterId={} title={}",
                        jobId, currentIdx, planned, chapterId, ch.title());
                long chapterStartMs = System.currentTimeMillis();
                AiProposalDtos.ChapterContentSpec content = aiProvider.generateChapterContent(chCtx);
                log.info("AI chapter generation completed jobId={} chapterOrder={}/{} chapterId={} elapsedMs={}",
                        jobId, currentIdx, planned, chapterId, System.currentTimeMillis() - chapterStartMs);

                activeStage = "VALIDATING_GENERATED_CONTENT";
                UUID probId = requiresNewTx.execute(st -> {
                    UUID createdProbId = persistGeneratedChapterChildren(
                            job.targetCourseVersionId(), chapterId, content, adminUserId);
                    aiStudioRepository.updateJobProgress(
                            jobId, "RUNNING", "CREATING_ASSESSMENTS",
                            "Saved Chapter " + currentIdx + " of " + planned + " draft content.",
                            planned, currentIdx);
                    return createdProbId;
                });
                if (probId != null) {
                    codingProblemIdsToValidate.add(probId);
                }
            }

            activeStage = "VALIDATING_WITH_WORKER";
            requiresNewTx.executeWithoutResult(st -> aiStudioRepository.updateJobProgress(
                    jobId, "RUNNING", "VALIDATING_WITH_WORKER",
                    "Enqueueing generated Java 21 coding assessments for isolated execution-worker validation...",
                    planned, planned));

            for (UUID probId : codingProblemIdsToValidate) {
                codingValidationService.tryAutoEnqueue(probId, adminUserId);
            }

            activeStage = "PREPARING_REVIEW_STUDIO";
            requiresNewTx.executeWithoutResult(st -> {
                aiStudioRepository.updateJobProgress(
                        jobId, "COMPLETED", "PREPARING_REVIEW_STUDIO",
                        "Draft course ready for Admin review (" + planned + " chapters generated).",
                        planned, planned);
                auditService.recordEvent(
                        adminUserId,
                        AuditAction.AI_COURSE_GENERATION_COMPLETED,
                        "AI_GENERATION_JOB",
                        jobId.toString(),
                        Map.of(
                                "courseVersionId", job.targetCourseVersionId().toString(),
                                "chaptersGenerated", planned,
                                "provider", job.providerName()),
                        ipAddress);
            });
        } catch (InvalidOperationException ex) {
            log.warn("AI course generation validation rejected jobId={} stage={} message={}",
                    jobId, activeStage, ex.getMessage());
            final String failStage = activeStage;
            requiresNewTx.executeWithoutResult(st ->
                    aiStudioRepository.markJobFailed(jobId, failStage, "VALIDATION_ERROR", ex.getMessage()));
            auditService.recordEvent(
                    adminUserId,
                    AuditAction.AI_GENERATION_JOB_FAILED,
                    "AI_GENERATION_JOB",
                    jobId.toString(),
                    Map.of("stage", failStage, "category", "VALIDATION_ERROR"),
                    ipAddress);
        } catch (AiProviderException ex) {
            log.warn("AI course generation failed jobId={} stage={} category={} message={}",
                    jobId, activeStage, ex.getCategory(), ex.getMessage());
            final String failStage = activeStage;
            requiresNewTx.executeWithoutResult(st ->
                    aiStudioRepository.markJobFailed(jobId, failStage, ex.getCategory().name(), ex.getMessage()));
            auditService.recordEvent(
                    adminUserId,
                    AuditAction.AI_GENERATION_JOB_FAILED,
                    "AI_GENERATION_JOB",
                    jobId.toString(),
                    Map.of("stage", failStage, "category", ex.getCategory().name()),
                    ipAddress);
        } catch (VirtualMachineError fatal) {
            log.error("Fatal JVM error during AI course generation jobId={} stage={}", jobId, activeStage, fatal);
            throw fatal;
        } catch (Throwable ex) {
            log.warn("Unexpected AI course generation failure jobId={} stage={}", jobId, activeStage, ex);
            final String failStage = activeStage;
            requiresNewTx.executeWithoutResult(st ->
                    aiStudioRepository.markJobFailed(
                            jobId, failStage, "GENERATION_ERROR",
                            ex.getMessage() != null ? ex.getMessage() : "Course generation failed unexpectedly."));
            auditService.recordEvent(
                    adminUserId,
                    AuditAction.AI_GENERATION_JOB_FAILED,
                    "AI_GENERATION_JOB",
                    jobId.toString(),
                    Map.of("stage", failStage, "category", "UNEXPECTED_ERROR"),
                    ipAddress);
        } finally {
            inFlightJobIds.remove(jobId);
        }
    }

    private UUID persistGeneratedChapterChildren(
            UUID versionId,
            UUID chapterId,
            AiProposalDtos.ChapterContentSpec content,
            UUID adminUserId) {
        int lessonOrder = 1;
        for (AiProposalDtos.RichLessonPayload lesson : content.lessons()) {
            UUID lessonId = aiStudioRepository.insertAiLesson(
                    chapterId,
                    lessonOrder++,
                    lesson.title(),
                    lesson.contentMarkdown(),
                    lesson.learningObjectives());
            if (lesson.materials() != null) {
                int matOrder = 1;
                for (AiProposalDtos.RichMaterialPayload mat : lesson.materials()) {
                    aiStudioRepository.insertMaterialWithProvenance(
                            lessonId,
                            matOrder++,
                            mat.materialType(),
                            mat.title(),
                            mat.contentUrl(),
                            mat.contentText(),
                            mat.sourceFilename(),
                            mat.sourceReference(),
                            mat.verificationStatus());
                }
            }
        }

        UUID quizId = aiStudioRepository.insertAiAssessment(
                versionId,
                chapterId,
                "QUIZ",
                "Chapter Quiz",
                "Answer every multiple-choice question below. Passing this quiz is required alongside the Java 21 coding lab.",
                70,
                null);
        int qOrder = 1;
        for (AiProposalDtos.McqProposalPayload q : content.questions()) {
            UUID qId = UUID.randomUUID();
            String fullExp = "[" + q.difficulty() + "] " + q.explanationMarkdown();
            assessmentRepository.insertQuestion(
                    qId,
                    quizId,
                    qOrder++,
                    "SINGLE_CHOICE",
                    q.promptMarkdown(),
                    q.points() != null ? q.points() : new BigDecimal("10.00"),
                    fullExp,
                    true);
            for (int i = 0; i < q.options().size(); i++) {
                AiProposalDtos.McqOptionPayload opt = q.options().get(i);
                assessmentRepository.insertOption(
                        UUID.randomUUID(),
                        qId,
                        i + 1,
                        opt.optionText(),
                        Boolean.TRUE.equals(opt.isCorrect()),
                        true);
            }
        }

        AiProposalDtos.RichCodingAssessmentPayload coding = content.codingAssessment();
        var spec = CodingProblemSpecification.inferAndValidate(
                coding.title(), coding.promptMarkdown(), coding.inputFormat(), coding.outputFormat(), coding.constraints());
        List<CodingAssessmentQualityService.TestCaseInput> rawCases = new ArrayList<>();
        coding.publicTestCases().forEach(tc -> rawCases.add(new CodingAssessmentQualityService.TestCaseInput(
                true, tc.inputData(), tc.expectedOutput(), tc.weight())));
        coding.hiddenTestCases().forEach(tc -> rawCases.add(new CodingAssessmentQualityService.TestCaseInput(
                false, tc.inputData(), tc.expectedOutput(), tc.weight())));
        List<CodingAssessmentQualityService.TestCaseInput> verifiedCases = CodingProblemOracleEngine.deriveExpectedOutputsIfSupported(
                spec, coding.title(), coding.promptMarkdown(), coding.outputFormat(), rawCases);

        UUID probId = aiStudioRepository.insertAiCodingProblem(
                chapterId,
                coding.title(),
                coding.promptMarkdown(),
                coding.inputFormat(),
                coding.outputFormat(),
                coding.constraints(),
                coding.difficulty(),
                coding.starterCode(),
                coding.referenceSolutionCode(),
                coding.passingScorePercent(),
                coding.timeLimitMs(),
                coding.memoryLimitMb(),
                adminUserId);

        int caseOrder = 1;
        for (CodingAssessmentQualityService.TestCaseInput tc : verifiedCases) {
            assessmentRepository.insertTestCase(
                    UUID.randomUUID(), probId, caseOrder++, tc.isPublic(), tc.inputData(), tc.expectedOutput(), tc.weight());
        }

        aiStudioRepository.insertAiAssessment(
                versionId,
                chapterId,
                "CODING",
                coding.title(),
                coding.promptMarkdown(),
                coding.passingScorePercent(),
                probId);
        return probId;
    }

    private static boolean isPresentationSourceType(String sourceType) {
        return "PPTX_UPLOAD".equalsIgnoreCase(sourceType) || "PPT_UPLOAD".equalsIgnoreCase(sourceType);
    }

    private void validateAggregateExtractionLimits(
            String phase,
            UUID targetId,
            AiCourseStudioJdbcRepository.JobSourceRecord syllabusSrc,
            List<AiProposalDtos.StudyMaterialContext> materials) {
        long totalExtractedChars = syllabusSrc != null && syllabusSrc.extractedText() != null
                ? syllabusSrc.extractedText().length()
                : 0L;
        if (syllabusSrc != null && totalExtractedChars > uploadProperties.getMaxTotalExtractedChars()) {
            String safeSyllabus = SyllabusUploadSecuritySupport.sanitizeFilename(
                    syllabusSrc.sanitizedFilename(), "syllabus");
            throw new InvalidOperationException(
                    "Total extracted syllabus and study-material length for '" + safeSyllabus
                            + "' (" + totalExtractedChars + " characters) exceeds maximum allowed "
                            + uploadProperties.getMaxTotalExtractedChars() + " characters.");
        }
        if (materials == null || materials.isEmpty()) {
            return;
        }
        int totalSlides = 0;
        long totalPresentationChars = 0L;
        int presentationCount = 0;
        for (AiProposalDtos.StudyMaterialContext mat : materials) {
            int docChars = mat.extractedText() != null ? mat.extractedText().length() : 0;
            totalExtractedChars += docChars;
            String safeFilename = SyllabusUploadSecuritySupport.sanitizeFilename(
                    mat.filename(), "study-material");
            if (isPresentationSourceType(mat.sourceType())) {
                presentationCount++;
                int slides = Math.max(0, mat.unitCount());
                totalSlides += slides;
                totalPresentationChars += docChars;
                log.info(
                        "AI course presentation counted phase={} targetId={} index={} filename={} sourceType={} slideCount={} aggregateSlideCount={} maxAggregateSlides={} extractedChars={} aggregatePresentationChars={} maxAggregatePresentationChars={} totalExtractedChars={} maxTotalExtractedChars={}",
                        phase,
                        targetId,
                        presentationCount,
                        safeFilename,
                        mat.sourceType(),
                        slides,
                        totalSlides,
                        uploadProperties.getMaxTotalPresentationSlides(),
                        docChars,
                        totalPresentationChars,
                        uploadProperties.getMaxTotalPresentationExtractedChars(),
                        totalExtractedChars,
                        uploadProperties.getMaxTotalExtractedChars());
                if (totalSlides > uploadProperties.getMaxTotalPresentationSlides()) {
                    throw new InvalidOperationException(
                            "Total presentation slide count after '" + safeFilename + "' (" + totalSlides
                                    + ") exceeds maximum allowed "
                                    + uploadProperties.getMaxTotalPresentationSlides()
                                    + " slides per course generation.");
                }
                if (totalPresentationChars > uploadProperties.getMaxTotalPresentationExtractedChars()) {
                    throw new InvalidOperationException(
                            "Total extracted presentation text after '" + safeFilename + "' ("
                                    + totalPresentationChars + " characters) exceeds maximum allowed "
                                    + uploadProperties.getMaxTotalPresentationExtractedChars()
                                    + " characters across presentations.");
                }
            }
            if (totalExtractedChars > uploadProperties.getMaxTotalExtractedChars()) {
                throw new InvalidOperationException(
                        "Total extracted syllabus and study-material text after '" + safeFilename + "' ("
                                + totalExtractedChars + " characters) exceeds maximum allowed "
                                + uploadProperties.getMaxTotalExtractedChars() + " characters.");
            }
        }
        if (presentationCount > 0 || !materials.isEmpty()) {
            log.info(
                    "AI course aggregate extraction summary phase={} targetId={} presentationCount={} aggregateSlideCount={} maxAggregateSlides={} aggregatePresentationChars={} maxAggregatePresentationChars={} totalExtractedChars={} maxTotalExtractedChars={}",
                    phase,
                    targetId,
                    presentationCount,
                    totalSlides,
                    uploadProperties.getMaxTotalPresentationSlides(),
                    totalPresentationChars,
                    uploadProperties.getMaxTotalPresentationExtractedChars(),
                    totalExtractedChars,
                    uploadProperties.getMaxTotalExtractedChars());
        }
    }

    private static List<AiProposalDtos.StudyMaterialContext> toStudyMaterialContexts(
            List<AiCourseStudioJdbcRepository.JobSourceRecord> sources) {
        return sources.stream()
                .filter(s -> "STUDY_MATERIAL".equals(s.sourceRole()))
                .map(s -> new AiProposalDtos.StudyMaterialContext(
                        s.sanitizedFilename(),
                        s.sourceType(),
                        s.sourceTitle(),
                        s.extractedText(),
                        s.unitCount()))
                .toList();
    }

    private void checkRateLimit(UUID entityId, UUID adminUserId, String ipAddress) {
        try {
            aiRateLimiter.checkAndConsume(adminUserId, ipAddress);
        } catch (AiRateLimitExceededException ex) {
            auditService.recordEvent(
                    adminUserId,
                    AuditAction.AI_RATE_LIMITED,
                    "AI_GENERATION_JOB",
                    entityId.toString(),
                    Map.of("retryAfterSeconds", ex.getRetryAfterSeconds()),
                    ipAddress);
            throw ex;
        }
    }

    private static String normalizeOrDefault(String raw, String fallback, int maxLen) {
        if (raw == null || raw.isBlank()) {
            return fallback;
        }
        String trimmed = raw.trim();
        return trimmed.length() <= maxLen ? trimmed : trimmed.substring(0, maxLen);
    }

    private static String truncate(String raw, int max) {
        if (raw == null) return null;
        return raw.length() <= max ? raw : raw.substring(0, max);
    }
}
