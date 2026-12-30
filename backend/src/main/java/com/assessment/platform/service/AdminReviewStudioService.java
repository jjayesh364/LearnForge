package com.assessment.platform.service;

import com.assessment.platform.ai.AiProposalValidator;
import com.assessment.platform.audit.AuditAction;
import com.assessment.platform.audit.AuditService;
import com.assessment.platform.dto.AiCourseStudioDtos;
import com.assessment.platform.dto.CourseStudioDtos;
import com.assessment.platform.exception.InvalidOperationException;
import com.assessment.platform.exception.ResourceNotFoundException;
import com.assessment.platform.repository.AdminAssessmentJdbcRepository;
import com.assessment.platform.repository.AdminCourseJdbcRepository;
import com.assessment.platform.repository.AdminCurriculumJdbcRepository;
import com.assessment.platform.repository.AiCourseStudioJdbcRepository;
import com.assessment.platform.repository.CodingAssessmentRepairJdbcRepository;
import jakarta.annotation.PreDestroy;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class AdminReviewStudioService {

    private static final Logger log = LoggerFactory.getLogger(AdminReviewStudioService.class);

    private static final Set<String> CHAPTER_REVIEW_STATUSES = Set.of(
            "PENDING_REVIEW", "REVIEWED", "CHANGES_REQUIRED", "APPROVED");
    private static final Set<String> ITEM_REVIEW_STATUSES = Set.of(
            "PENDING_REVIEW", "APPROVED", "CHANGES_REQUIRED");
    private static final Set<String> DIFFICULTIES = Set.of("EASY", "MEDIUM", "HARD");
    private static final Set<String> UNRESOLVED_PROPOSAL_STATUSES = Set.of(
            "PENDING", "FACULTY_ACCEPTED", "FACULTY_EDITED", "FACULTY_REJECTED");

    private final AdminCourseJdbcRepository courseRepository;
    private final AdminCurriculumJdbcRepository curriculumRepository;
    private final AdminAssessmentJdbcRepository assessmentRepository;
    private final AiCourseStudioJdbcRepository aiStudioRepository;
    private final AdminCodingValidationService codingValidationService;
    private final AiCourseGenerationService aiGenerationService;
    private final AdminCourseVersionService versionService;
    private final AuditService auditService;
    private final CodingAssessmentRepairJdbcRepository repairRepository;
    private static final int VALIDATION_SYNC_THREADS = 2;
    private static final int VALIDATION_SYNC_QUEUE_CAPACITY = 32;
    private static final long VALIDATION_SYNC_SHUTDOWN_TIMEOUT_SECONDS = 5L;

    private final Set<UUID> inFlightValidationSyncs = ConcurrentHashMap.newKeySet();
    private final ExecutorService validationSyncExecutor;
    private final long shutdownTimeoutSeconds;

    private static ExecutorService createDefaultValidationSyncExecutor(int queueCapacity) {
        AtomicInteger threadNumber = new AtomicInteger(0);
        return new ThreadPoolExecutor(
                VALIDATION_SYNC_THREADS,
                VALIDATION_SYNC_THREADS,
                0L,
                TimeUnit.MILLISECONDS,
                new ArrayBlockingQueue<>(Math.max(1, queueCapacity)),
                runnable -> {
                    Thread t = new Thread(runnable, "review-studio-val-sync-" + threadNumber.incrementAndGet());
                    t.setDaemon(true);
                    return t;
                },
                new ThreadPoolExecutor.AbortPolicy());
    }

    @PreDestroy
    public void shutdownValidationSyncExecutor() {
        validationSyncExecutor.shutdown();
        try {
            if (!validationSyncExecutor.awaitTermination(shutdownTimeoutSeconds, TimeUnit.SECONDS)) {
                List<Runnable> dropped = validationSyncExecutor.shutdownNow();
                if (!dropped.isEmpty()) {
                    log.warn("Forced shutdown of Review Studio validation sync executor; droppedTasks={}", dropped.size());
                }
                if (!validationSyncExecutor.awaitTermination(1, TimeUnit.SECONDS)) {
                    log.warn("Review Studio validation sync executor did not terminate cleanly");
                }
            }
        } catch (InterruptedException ex) {
            validationSyncExecutor.shutdownNow();
            Thread.currentThread().interrupt();
        } finally {
            inFlightValidationSyncs.clear();
        }
    }

    public int inFlightValidationSyncCount() {
        return inFlightValidationSyncs.size();
    }

    public boolean isValidationSyncInFlight(UUID problemId) {
        return inFlightValidationSyncs.contains(problemId);
    }

    public AdminReviewStudioService(
            AdminCourseJdbcRepository courseRepository,
            AdminCurriculumJdbcRepository curriculumRepository,
            AdminAssessmentJdbcRepository assessmentRepository,
            AiCourseStudioJdbcRepository aiStudioRepository,
            AdminCodingValidationService codingValidationService,
            AiCourseGenerationService aiGenerationService,
            AdminCourseVersionService versionService,
            AuditService auditService) {
        this(courseRepository, curriculumRepository, assessmentRepository, aiStudioRepository,
                codingValidationService, aiGenerationService, versionService, auditService, null);
    }

    @Autowired
    public AdminReviewStudioService(
            AdminCourseJdbcRepository courseRepository,
            AdminCurriculumJdbcRepository curriculumRepository,
            AdminAssessmentJdbcRepository assessmentRepository,
            AiCourseStudioJdbcRepository aiStudioRepository,
            AdminCodingValidationService codingValidationService,
            AiCourseGenerationService aiGenerationService,
            AdminCourseVersionService versionService,
            AuditService auditService,
            CodingAssessmentRepairJdbcRepository repairRepository) {
        this(courseRepository, curriculumRepository, assessmentRepository, aiStudioRepository,
                codingValidationService, aiGenerationService, versionService, auditService,
                repairRepository, createDefaultValidationSyncExecutor(VALIDATION_SYNC_QUEUE_CAPACITY),
                VALIDATION_SYNC_SHUTDOWN_TIMEOUT_SECONDS);
    }

    public AdminReviewStudioService(
            AdminCourseJdbcRepository courseRepository,
            AdminCurriculumJdbcRepository curriculumRepository,
            AdminAssessmentJdbcRepository assessmentRepository,
            AiCourseStudioJdbcRepository aiStudioRepository,
            AdminCodingValidationService codingValidationService,
            AiCourseGenerationService aiGenerationService,
            AdminCourseVersionService versionService,
            AuditService auditService,
            CodingAssessmentRepairJdbcRepository repairRepository,
            ExecutorService validationSyncExecutor,
            long shutdownTimeoutSeconds) {
        this.courseRepository = courseRepository;
        this.curriculumRepository = curriculumRepository;
        this.assessmentRepository = assessmentRepository;
        this.aiStudioRepository = aiStudioRepository;
        this.codingValidationService = codingValidationService;
        this.aiGenerationService = aiGenerationService;
        this.versionService = versionService;
        this.auditService = auditService;
        this.repairRepository = repairRepository;
        this.validationSyncExecutor = validationSyncExecutor;
        this.shutdownTimeoutSeconds = Math.max(0L, shutdownTimeoutSeconds);
    }

    @Transactional
    public AiCourseStudioDtos.ReviewStudioWorkspaceResponse getReviewStudioWorkspace(
            UUID versionId,
            UUID adminUserId) {
        long startMs = System.currentTimeMillis();
        CourseStudioDtos.CourseVersionResponse version = courseRepository.findVersionById(versionId)
                .orElseThrow(() -> new ResourceNotFoundException("Course version not found."));
        CourseStudioDtos.CourseSummaryResponse course = courseRepository.findCourseById(version.courseId())
                .orElseThrow(() -> new ResourceNotFoundException("Course not found."));

        // Load batched review chapters once and return immediately without blocking on coding validation sync.
        List<AiCourseStudioDtos.ReviewStudioChapterDto> rawChapters = aiStudioRepository.loadReviewChapters(versionId);
        Set<UUID> pendingProblemIds = new LinkedHashSet<>();
        for (AiCourseStudioDtos.ReviewStudioChapterDto ch : rawChapters) {
            for (AiCourseStudioDtos.ReviewStudioAssessmentDto a : ch.assessments()) {
                if ("CODING".equals(a.assessmentType())
                        && a.codingProblem() != null
                        && ("QUEUED".equals(a.codingProblem().validationStatus())
                                || a.codingProblem().workerUnavailable())) {
                    pendingProblemIds.add(a.codingProblem().id());
                }
            }
        }
        int scheduledSyncCount = scheduleAsyncValidationSync(pendingProblemIds, adminUserId);

        List<AiCourseStudioDtos.ReviewStudioChapterDto> enrichedChapters = new ArrayList<>(rawChapters.size());
        for (AiCourseStudioDtos.ReviewStudioChapterDto ch : rawChapters) {
            List<String> chWarnings = computeChapterWarnings(ch);
            enrichedChapters.add(new AiCourseStudioDtos.ReviewStudioChapterDto(
                    ch.id(), ch.courseVersionId(), ch.lineageId(), ch.chapterOrder(),
                    ch.title(), ch.summary(), ch.learningObjectives(), ch.topicsCovered(),
                    ch.estimatedLearningMinutes(), ch.reviewStatus(), ch.reviewNotes(),
                    ch.reviewedAt(), ch.lessons(), ch.assessments(), chWarnings,
                    ch.createdAt(), ch.updatedAt()));
        }

        AiCourseStudioDtos.AiCourseGenerationStatusResponse latestJob = aiStudioRepository
                .findLatestJobForVersion(versionId)
                .map(j -> aiGenerationService.getJobStatus(j.id()))
                .orElse(null);

        AiCourseStudioDtos.ReviewStudioSummaryCountsDto summary = computeSummaryCounts(enrichedChapters);
        AiCourseStudioDtos.PublicationChecklistDto checklist = computePublicationChecklist(
                versionId, version, enrichedChapters);

        log.info("Loaded Review Studio workspace versionId={} chapters={} asyncValidationSyncScheduled={} elapsedMs={}",
                versionId, enrichedChapters.size(), scheduledSyncCount, System.currentTimeMillis() - startMs);

        return new AiCourseStudioDtos.ReviewStudioWorkspaceResponse(
                course, version, latestJob, summary, checklist, enrichedChapters);
    }

    private int scheduleAsyncValidationSync(Set<UUID> problemIds, UUID adminUserId) {
        if (problemIds == null || problemIds.isEmpty()) {
            return 0;
        }
        int scheduledCount = 0;
        List<UUID> rejectedProblemIds = new ArrayList<>();
        String rejectionReason = null;

        for (UUID problemId : problemIds) {
            if (!inFlightValidationSyncs.add(problemId)) {
                continue;
            }
            try {
                validationSyncExecutor.execute(() -> {
                    try {
                        codingValidationService.syncAndGetValidationStatus(problemId, adminUserId);
                    } catch (Exception ex) {
                        log.warn("Async coding validation sync failed for problemId={}: {}", problemId, ex.getMessage());
                    } finally {
                        inFlightValidationSyncs.remove(problemId);
                    }
                });
                scheduledCount++;
            } catch (RejectedExecutionException ex) {
                inFlightValidationSyncs.remove(problemId);
                rejectedProblemIds.add(problemId);
                rejectionReason = ex.getMessage();
            } catch (RuntimeException | Error ex) {
                inFlightValidationSyncs.remove(problemId);
                throw ex;
            }
        }

        if (!rejectedProblemIds.isEmpty()) {
            log.warn("Rejected async coding validation sync tasks problemIds={} reason={}",
                    rejectedProblemIds, rejectionReason);
        }
        return scheduledCount;
    }

    @Transactional
    public AiCourseStudioDtos.ReviewStudioChapterDto saveChapterReview(
            UUID chapterId,
            AiCourseStudioDtos.UpdateChapterReviewRequest request,
            UUID adminUserId,
            String ipAddress) {
        CourseStudioDtos.ChapterResponse chapter = curriculumRepository.findChapterById(chapterId)
                .orElseThrow(() -> new ResourceNotFoundException("Chapter not found."));
        CourseStudioDtos.CourseVersionResponse version = requireDraftVersion(chapter.courseVersionId());
        if (!CHAPTER_REVIEW_STATUSES.contains(request.reviewStatus())) {
            throw new InvalidOperationException(
                    "Chapter reviewStatus must be PENDING_REVIEW, REVIEWED, CHANGES_REQUIRED, or APPROVED.");
        }
        if ("APPROVED".equals(request.reviewStatus())) {
            List<AiCourseStudioDtos.ReviewStudioChapterDto> list = aiStudioRepository.loadReviewChapters(version.id());
            AiCourseStudioDtos.ReviewStudioChapterDto current = list.stream()
                    .filter(c -> c.id().equals(chapterId))
                    .findFirst()
                    .orElseThrow();
            boolean anyLessonPending = current.lessons().stream()
                    .anyMatch(l -> !"APPROVED".equals(l.reviewStatus()));
            if (anyLessonPending) {
                throw new InvalidOperationException(
                        "Approve every lesson in Chapter " + chapter.chapterOrder() + " before approving the chapter.");
            }
            boolean anyAssessmentPending = current.assessments().stream()
                    .filter(a -> a.isRequired() && a.isActive())
                    .anyMatch(a -> !"APPROVED".equals(a.reviewStatus()));
            if (anyAssessmentPending) {
                throw new InvalidOperationException(
                        "Approve the chapter quiz and Java 21 coding assessment before approving the chapter.");
            }
        }
        aiStudioRepository.updateChapterReview(
                chapterId,
                request.title(),
                request.summary(),
                request.learningObjectives(),
                request.topicsCovered(),
                request.estimatedLearningMinutes(),
                request.reviewStatus(),
                request.reviewNotes(),
                adminUserId);
        auditService.recordEvent(
                adminUserId,
                AuditAction.COURSE_REVIEW_UPDATED,
                "CHAPTER",
                chapterId.toString(),
                Map.of("reviewStatus", request.reviewStatus()),
                ipAddress);
        return aiStudioRepository.loadReviewChapters(version.id()).stream()
                .filter(c -> c.id().equals(chapterId))
                .findFirst()
                .orElseThrow();
    }

    @Transactional
    public AiCourseStudioDtos.ReviewStudioLessonDto saveLessonReview(
            UUID lessonId,
            AiCourseStudioDtos.UpdateLessonReviewRequest request,
            UUID adminUserId,
            String ipAddress) {
        CourseStudioDtos.LessonResponse lesson = curriculumRepository.findLessonById(lessonId)
                .orElseThrow(() -> new ResourceNotFoundException("Lesson not found."));
        CourseStudioDtos.ChapterResponse chapter = curriculumRepository.findChapterById(lesson.chapterId())
                .orElseThrow(() -> new ResourceNotFoundException("Chapter not found."));
        requireDraftVersion(chapter.courseVersionId());
        if (!ITEM_REVIEW_STATUSES.contains(request.reviewStatus())) {
            throw new InvalidOperationException("Lesson reviewStatus must be PENDING_REVIEW, APPROVED, or CHANGES_REQUIRED.");
        }
        aiStudioRepository.updateLessonReview(
                lessonId,
                request.title(),
                request.contentMarkdown(),
                request.learningObjectives(),
                request.reviewStatus(),
                request.reviewNotes(),
                adminUserId);
        auditService.recordEvent(
                adminUserId,
                AuditAction.COURSE_REVIEW_UPDATED,
                "LESSON",
                lessonId.toString(),
                Map.of("reviewStatus", request.reviewStatus()),
                ipAddress);
        return aiStudioRepository.loadReviewChapters(chapter.courseVersionId()).stream()
                .filter(c -> c.id().equals(chapter.id()))
                .flatMap(c -> c.lessons().stream())
                .filter(l -> l.id().equals(lessonId))
                .findFirst()
                .orElseThrow();
    }

    @Transactional
    public AiCourseStudioDtos.ReviewStudioMaterialDto addMaterial(
            UUID lessonId,
            AiCourseStudioDtos.SaveMaterialMetadataRequest request,
            UUID adminUserId,
            String ipAddress) {
        CourseStudioDtos.LessonResponse lesson = curriculumRepository.findLessonById(lessonId)
                .orElseThrow(() -> new ResourceNotFoundException("Lesson not found."));
        CourseStudioDtos.ChapterResponse chapter = curriculumRepository.findChapterById(lesson.chapterId())
                .orElseThrow(() -> new ResourceNotFoundException("Chapter not found."));
        requireDraftVersion(chapter.courseVersionId());
        StudioValidationSupport.validateMaterial(request.materialType(), request.contentUrl(), request.contentText());
        String verStatus = normalizeMaterialStatus(request.verificationStatus(), "VERIFIED");
        int order = curriculumRepository.nextMaterialOrder(lessonId);
        UUID matId = aiStudioRepository.insertMaterialWithProvenance(
                lessonId, order, request.materialType(), request.title(),
                request.contentUrl(), request.contentText(),
                request.sourceFilename(), request.sourceReference(), verStatus);
        auditService.recordEvent(
                adminUserId,
                AuditAction.CURRICULUM_UPDATED,
                "LEARNING_MATERIAL",
                matId.toString(),
                Map.of("operation", "ADD"),
                ipAddress);
        return aiStudioRepository.loadReviewMaterials(lessonId).stream()
                .filter(m -> m.id().equals(matId))
                .findFirst()
                .orElseThrow();
    }

    @Transactional
    public AiCourseStudioDtos.ReviewStudioMaterialDto updateMaterial(
            UUID materialId,
            AiCourseStudioDtos.SaveMaterialMetadataRequest request,
            UUID adminUserId,
            String ipAddress) {
        CourseStudioDtos.MaterialResponse existing = curriculumRepository.findMaterialById(materialId)
                .orElseThrow(() -> new ResourceNotFoundException("Learning material not found."));
        CourseStudioDtos.LessonResponse lesson = curriculumRepository.findLessonById(existing.lessonId())
                .orElseThrow(() -> new ResourceNotFoundException("Lesson not found."));
        CourseStudioDtos.ChapterResponse chapter = curriculumRepository.findChapterById(lesson.chapterId())
                .orElseThrow(() -> new ResourceNotFoundException("Chapter not found."));
        requireDraftVersion(chapter.courseVersionId());
        StudioValidationSupport.validateMaterial(request.materialType(), request.contentUrl(), request.contentText());
        String verStatus = normalizeMaterialStatus(request.verificationStatus(), "VERIFIED");
        aiStudioRepository.updateMaterialWithProvenance(
                materialId, request.materialType(), request.title(),
                request.contentUrl(), request.contentText(),
                request.sourceFilename(), request.sourceReference(), verStatus);
        auditService.recordEvent(
                adminUserId,
                AuditAction.CURRICULUM_UPDATED,
                "LEARNING_MATERIAL",
                materialId.toString(),
                Map.of("operation", "UPDATE"),
                ipAddress);
        return aiStudioRepository.loadReviewMaterials(existing.lessonId()).stream()
                .filter(m -> m.id().equals(materialId))
                .findFirst()
                .orElseThrow();
    }

    @Transactional
    public AiCourseStudioDtos.ReviewStudioAssessmentDto saveAssessmentReview(
            UUID assessmentId,
            AiCourseStudioDtos.UpdateAssessmentReviewRequest request,
            UUID adminUserId,
            String ipAddress) {
        CourseStudioDtos.AssessmentResponse existing = assessmentRepository.findAssessmentById(assessmentId)
                .orElseThrow(() -> new ResourceNotFoundException("Assessment not found."));
        requireDraftVersion(existing.courseVersionId());
        if (!ITEM_REVIEW_STATUSES.contains(request.reviewStatus())) {
            throw new InvalidOperationException("Assessment reviewStatus must be PENDING_REVIEW, APPROVED, or CHANGES_REQUIRED.");
        }
        if ("APPROVED".equals(request.reviewStatus()) && "CODING".equals(existing.assessmentType())) {
            AiCourseStudioDtos.ReviewStudioCodingProblemDto cp = aiStudioRepository
                    .findReviewCodingProblem(existing.codingProblemId())
                    .orElseThrow();
            boolean stale = repairRepository != null
                    && "VALID".equals(cp.validationStatus())
                    && !repairRepository.isLatestValidationCurrent(existing.codingProblemId());
            new CodingAssessmentQualityService().assertCanApproveOrPublish(cp, stale);
        }
        aiStudioRepository.updateAssessmentReview(
                assessmentId,
                request.title(),
                request.instructionsMarkdown(),
                request.passingScorePercent(),
                request.reviewStatus(),
                request.reviewNotes(),
                adminUserId);
        if ("APPROVED".equals(request.reviewStatus())
                && "CODING".equals(existing.assessmentType())
                && existing.codingProblemId() != null
                && repairRepository != null
                && repairRepository.approveActiveRevisionIfValid(existing.codingProblemId())) {
            auditService.recordEvent(
                    adminUserId,
                    AuditAction.CODING_REPAIR_APPROVED,
                    "CODING_PROBLEM",
                    existing.codingProblemId().toString(),
                    Map.of("assessmentId", assessmentId.toString()),
                    ipAddress);
        }
        auditService.recordEvent(
                adminUserId,
                AuditAction.COURSE_REVIEW_UPDATED,
                "ASSESSMENT",
                assessmentId.toString(),
                Map.of("reviewStatus", request.reviewStatus()),
                ipAddress);
        return aiStudioRepository.loadReviewChapters(existing.courseVersionId()).stream()
                .filter(c -> c.id().equals(existing.chapterId()))
                .flatMap(c -> c.assessments().stream())
                .filter(a -> a.id().equals(assessmentId))
                .findFirst()
                .orElseThrow();
    }

    @Transactional
    public CourseStudioDtos.QuestionResponse saveFullMcqQuestion(
            UUID questionId,
            AiCourseStudioDtos.SaveFullMcqQuestionRequest request,
            UUID adminUserId,
            String ipAddress) {
        CourseStudioDtos.QuestionResponse existing = assessmentRepository.findQuestionById(questionId)
                .orElseThrow(() -> new ResourceNotFoundException("Question not found."));
        CourseStudioDtos.AssessmentResponse assessment = assessmentRepository.findAssessmentById(existing.assessmentId())
                .orElseThrow(() -> new ResourceNotFoundException("Assessment not found."));
        requireDraftVersion(assessment.courseVersionId());
        String difficulty = validateMcqOptionsAndDifficulty(request);
        aiStudioRepository.saveFullMcqQuestion(
                questionId,
                request.promptMarkdown(),
                request.explanationMarkdown(),
                difficulty,
                request.points(),
                request.isActive() == null || request.isActive(),
                request.options());
        auditService.recordEvent(
                adminUserId,
                AuditAction.ASSESSMENT_UPDATED,
                "ASSESSMENT_QUESTION",
                questionId.toString(),
                Map.of("operation", "FULL_EDIT"),
                ipAddress);
        return assessmentRepository.findQuestionById(questionId).orElseThrow();
    }

    @Transactional
    public CourseStudioDtos.QuestionResponse createFullMcqQuestion(
            UUID assessmentId,
            AiCourseStudioDtos.SaveFullMcqQuestionRequest request,
            UUID adminUserId,
            String ipAddress) {
        CourseStudioDtos.AssessmentResponse assessment = assessmentRepository.findAssessmentById(assessmentId)
                .orElseThrow(() -> new ResourceNotFoundException("Assessment not found."));
        requireDraftVersion(assessment.courseVersionId());
        if (!"QUIZ".equals(assessment.assessmentType())) {
            throw new InvalidOperationException("Questions can only be added to QUIZ assessments.");
        }
        String difficulty = validateMcqOptionsAndDifficulty(request);
        UUID questionId = aiStudioRepository.createFullMcqQuestion(
                assessmentId,
                request.promptMarkdown(),
                request.explanationMarkdown(),
                difficulty,
                request.points(),
                request.options());
        auditService.recordEvent(
                adminUserId,
                AuditAction.ASSESSMENT_UPDATED,
                "ASSESSMENT_QUESTION",
                questionId.toString(),
                Map.of("operation", "CREATE_FULL"),
                ipAddress);
        return assessmentRepository.findQuestionById(questionId).orElseThrow();
    }

    @Transactional
    public AiCourseStudioDtos.ReviewStudioCodingProblemDto saveFullCodingProblem(
            UUID problemId,
            AiCourseStudioDtos.SaveFullCodingProblemRequest request,
            UUID adminUserId,
            String ipAddress) {
        UUID versionId = aiStudioRepository.findVersionIdForCodingProblem(problemId)
                .orElseThrow(() -> new ResourceNotFoundException("Coding problem not found."));
        requireDraftVersion(versionId);

        new CodingAssessmentQualityService().validateCodingProblemPayload(request);
        String diff = DIFFICULTIES.contains(request.difficulty()) ? request.difficulty() : "MEDIUM";

        aiStudioRepository.saveFullCodingProblem(
                problemId,
                request.title(),
                request.promptMarkdown(),
                request.inputFormat(),
                request.outputFormat(),
                request.constraintsText(),
                diff,
                request.starterCode(),
                request.referenceSolutionCode(),
                request.passingScorePercent(),
                request.timeLimitMs(),
                request.memoryLimitMb(),
                request.publicTestCases(),
                request.hiddenTestCases(),
                adminUserId);
        auditService.recordEvent(
                adminUserId,
                AuditAction.ASSESSMENT_UPDATED,
                "CODING_PROBLEM",
                problemId.toString(),
                Map.of("operation", "FULL_EDIT"),
                ipAddress);
        return aiStudioRepository.findReviewCodingProblem(problemId).orElseThrow();
    }

    @Transactional
    public CourseStudioDtos.CourseVersionResponse publishReviewedCourse(
            UUID versionId,
            UUID adminUserId,
            String ipAddress) {
        AiCourseStudioDtos.ReviewStudioWorkspaceResponse workspace = getReviewStudioWorkspace(versionId, adminUserId);
        if (!"DRAFT".equals(workspace.version().status())) {
            throw new InvalidOperationException("Only DRAFT course versions can be published.");
        }
        if (!workspace.checklist().canPublish()) {
            throw new InvalidOperationException(String.join(" ", workspace.checklist().blockingReasons()));
        }
        courseRepository.updateDraftVersion(
                versionId,
                workspace.version().title(),
                workspace.version().description(),
                "APPROVED");
        return versionService.publishVersion(versionId, adminUserId, ipAddress);
    }

    private AiCourseStudioDtos.PublicationChecklistDto computePublicationChecklist(
            UUID versionId,
            CourseStudioDtos.CourseVersionResponse version,
            List<AiCourseStudioDtos.ReviewStudioChapterDto> chapters) {
        List<String> blockers = new ArrayList<>();
        List<String> warnings = new ArrayList<>();

        boolean hasChapters = !chapters.isEmpty();
        if (!hasChapters) {
            blockers.add("Course version must have at least one chapter.");
        }

        long unapprovedChapters = chapters.stream()
                .filter(c -> !"APPROVED".equals(c.reviewStatus()))
                .count();
        if (unapprovedChapters > 0) {
            blockers.add(unapprovedChapters + " chapter(s) still require Admin approval.");
        }

        long chaptersWithoutLessons = chapters.stream().filter(c -> c.lessons().isEmpty()).count();
        long unapprovedLessons = chapters.stream()
                .flatMap(c -> c.lessons().stream())
                .filter(l -> !"APPROVED".equals(l.reviewStatus()) || l.contentMarkdown() == null || l.contentMarkdown().isBlank())
                .count();
        if (chaptersWithoutLessons > 0) {
            blockers.add(chaptersWithoutLessons + " chapter(s) have zero lessons.");
        }
        if (unapprovedLessons > 0) {
            blockers.add(unapprovedLessons + " lesson(s) still require review approval and valid content.");
        }

        long missingQuizzes = 0;
        long invalidOrUnapprovedQuizzes = 0;
        long missingCoding = 0;
        long unapprovedCoding = 0;
        long unvalidatedCoding = 0;
        for (AiCourseStudioDtos.ReviewStudioChapterDto ch : chapters) {
            List<AiCourseStudioDtos.ReviewStudioAssessmentDto> reqQuizzes = ch.assessments().stream()
                    .filter(a -> "QUIZ".equals(a.assessmentType()) && a.isRequired() && a.isActive())
                    .toList();
            if (reqQuizzes.isEmpty()) {
                missingQuizzes++;
            } else {
                for (AiCourseStudioDtos.ReviewStudioAssessmentDto qz : reqQuizzes) {
                    boolean validQuestions = !qz.questions().isEmpty() && qz.questions().stream().anyMatch(q -> q.isActive())
                            && qz.questions().stream().filter(CourseStudioDtos.QuestionResponse::isActive)
                                    .allMatch(q -> {
                                        long correctOpts = q.options().stream()
                                                .filter(o -> o.isActive() && o.isCorrect()).count();
                                        if ("SINGLE_CHOICE".equals(q.questionType())) {
                                            boolean fourOpts = !"AI_GENERATED".equals(version.creationSource())
                                                    || q.options().stream().filter(CourseStudioDtos.QuestionOptionResponse::isActive).count() == 4;
                                            return fourOpts && correctOpts == 1;
                                        }
                                        return correctOpts >= 1;
                                    });
                    if (!"APPROVED".equals(qz.reviewStatus()) || !validQuestions) {
                        invalidOrUnapprovedQuizzes++;
                    }
                }
            }

            List<AiCourseStudioDtos.ReviewStudioAssessmentDto> reqCoding = ch.assessments().stream()
                    .filter(a -> "CODING".equals(a.assessmentType()) && a.isRequired() && a.isActive())
                    .toList();
            if (reqCoding.isEmpty()) {
                missingCoding++;
            } else {
                for (AiCourseStudioDtos.ReviewStudioAssessmentDto ca : reqCoding) {
                    if (!"APPROVED".equals(ca.reviewStatus())) {
                        unapprovedCoding++;
                    }
                    AiCourseStudioDtos.ReviewStudioCodingProblemDto cp = ca.codingProblem();
                    if (cp == null || cp.publicTestCases().isEmpty()
                            || ("AI_GENERATED".equals(version.creationSource()) && cp.hiddenTestCases().isEmpty())
                            || (!"VALID".equals(cp.validationStatus()) && !"NOT_REQUIRED".equals(cp.validationStatus()))) {
                        unvalidatedCoding++;
                    }
                }
            }
        }

        if (missingQuizzes > 0) {
            blockers.add(missingQuizzes + " chapter(s) lack a required active Quiz.");
        }
        if (invalidOrUnapprovedQuizzes > 0) {
            blockers.add(invalidOrUnapprovedQuizzes + " quiz assessment(s) require approval or 4-option validation.");
        }
        if (missingCoding > 0) {
            blockers.add(missingCoding + " chapter(s) lack a required active Java 21 coding assessment.");
        }
        if (unapprovedCoding > 0) {
            blockers.add(unapprovedCoding + " coding assessment(s) still require Admin approval.");
        }
        if (unvalidatedCoding > 0) {
            blockers.add(unvalidatedCoding + " coding assessment(s) must pass isolated Java 21 execution-worker validation.");
        }

        long unresolvedLegacyProposals = assessmentRepository.listAiJobsByVersion(versionId).stream()
                .flatMap(j -> j.proposals().stream())
                .filter(p -> UNRESOLVED_PROPOSAL_STATUSES.contains(p.reviewStatus()))
                .count();
        if (unresolvedLegacyProposals > 0) {
            blockers.add(unresolvedLegacyProposals + " staged AI proposal(s) remain unresolved.");
        }

        long unverifiedLinks = chapters.stream()
                .flatMap(c -> c.lessons().stream())
                .flatMap(l -> l.materials().stream())
                .filter(m -> "NEEDS_REVIEW".equals(m.verificationStatus()))
                .count();
        if (unverifiedLinks > 0) {
            warnings.add(unverifiedLinks + " external learning material link(s) are flagged NEEDS_REVIEW.");
        }

        List<AiCourseStudioDtos.PublicationCheckItemDto> checks = List.of(
                new AiCourseStudioDtos.PublicationCheckItemDto(
                        "chapters_approved",
                        "All Chapters Reviewed & Approved",
                        hasChapters && unapprovedChapters == 0,
                        hasChapters ? (chapters.size() - unapprovedChapters) + "/" + chapters.size() + " chapters approved" : "0 chapters"),
                new AiCourseStudioDtos.PublicationCheckItemDto(
                        "lessons_approved",
                        "All Lessons Approved",
                        hasChapters && chaptersWithoutLessons == 0 && unapprovedLessons == 0,
                        unapprovedLessons == 0 && chaptersWithoutLessons == 0
                                ? "All lessons reviewed and approved"
                                : unapprovedLessons + " pending, " + chaptersWithoutLessons + " chapter(s) empty"),
                new AiCourseStudioDtos.PublicationCheckItemDto(
                        "quizzes_valid",
                        "All Chapter Quizzes Validated & Approved",
                        hasChapters && missingQuizzes == 0 && invalidOrUnapprovedQuizzes == 0,
                        missingQuizzes == 0 && invalidOrUnapprovedQuizzes == 0
                                ? "All chapter quizzes validated (4-option single-choice) & approved"
                                : "Pending approval or invalid question options"),
                new AiCourseStudioDtos.PublicationCheckItemDto(
                        "coding_worker_validated",
                        "All Java 21 Coding Labs Validated by Worker & Approved",
                        hasChapters && missingCoding == 0 && unapprovedCoding == 0 && unvalidatedCoding == 0,
                        missingCoding == 0 && unapprovedCoding == 0 && unvalidatedCoding == 0
                                ? "All coding labs compiled and passed public + hidden test cases"
                                : unvalidatedCoding + " unvalidated, " + unapprovedCoding + " awaiting approval"));

        return new AiCourseStudioDtos.PublicationChecklistDto(blockers.isEmpty(), blockers, warnings, checks);
    }

    private static List<String> computeChapterWarnings(AiCourseStudioDtos.ReviewStudioChapterDto ch) {
        List<String> list = new ArrayList<>();
        if (ch.lessons().isEmpty()) {
            list.add("No lessons in this chapter.");
        }
        long pendingLessons = ch.lessons().stream().filter(l -> !"APPROVED".equals(l.reviewStatus())).count();
        if (pendingLessons > 0) {
            list.add(pendingLessons + " lesson(s) not yet approved.");
        }
        for (AiCourseStudioDtos.ReviewStudioAssessmentDto a : ch.assessments()) {
            if ("QUIZ".equals(a.assessmentType()) && a.questions().isEmpty()) {
                list.add("Quiz has no questions.");
            }
            if ("CODING".equals(a.assessmentType()) && a.codingProblem() != null
                    && !"VALID".equals(a.codingProblem().validationStatus())
                    && !"NOT_REQUIRED".equals(a.codingProblem().validationStatus())) {
                list.add("Coding problem status: " + a.codingProblem().validationStatus());
            }
        }
        return list;
    }

    private static AiCourseStudioDtos.ReviewStudioSummaryCountsDto computeSummaryCounts(
            List<AiCourseStudioDtos.ReviewStudioChapterDto> chapters) {
        int chaptersTotal = chapters.size();
        int chaptersReviewed = (int) chapters.stream()
                .filter(c -> "REVIEWED".equals(c.reviewStatus()) || "APPROVED".equals(c.reviewStatus()))
                .count();
        int chaptersApproved = (int) chapters.stream()
                .filter(c -> "APPROVED".equals(c.reviewStatus()))
                .count();
        int chaptersChangesRequired = (int) chapters.stream()
                .filter(c -> "CHANGES_REQUIRED".equals(c.reviewStatus()))
                .count();
        int lessonsTotal = 0;
        int lessonsApproved = 0;
        int materialsTotal = 0;
        int quizzesTotal = 0;
        int quizzesApproved = 0;
        int mcqTotal = 0;
        int codingTotal = 0;
        int codingApproved = 0;
        int codingValidated = 0;
        for (AiCourseStudioDtos.ReviewStudioChapterDto ch : chapters) {
            lessonsTotal += ch.lessons().size();
            for (AiCourseStudioDtos.ReviewStudioLessonDto l : ch.lessons()) {
                if ("APPROVED".equals(l.reviewStatus())) {
                    lessonsApproved++;
                }
                materialsTotal += l.materials().size();
            }
            for (AiCourseStudioDtos.ReviewStudioAssessmentDto a : ch.assessments()) {
                if ("QUIZ".equals(a.assessmentType()) && a.isActive()) {
                    quizzesTotal++;
                    if ("APPROVED".equals(a.reviewStatus())) quizzesApproved++;
                    mcqTotal += (int) a.questions().stream().filter(CourseStudioDtos.QuestionResponse::isActive).count();
                } else if ("CODING".equals(a.assessmentType()) && a.isActive()) {
                    codingTotal++;
                    if ("APPROVED".equals(a.reviewStatus())) codingApproved++;
                    if (a.codingProblem() != null && "VALID".equals(a.codingProblem().validationStatus())) {
                        codingValidated++;
                    }
                }
            }
        }
        return new AiCourseStudioDtos.ReviewStudioSummaryCountsDto(
                chaptersTotal, chaptersReviewed, chaptersApproved, chaptersChangesRequired,
                lessonsTotal, lessonsApproved, materialsTotal,
                quizzesTotal, quizzesApproved, mcqTotal,
                codingTotal, codingApproved, codingValidated);
    }

    private static String validateMcqOptionsAndDifficulty(AiCourseStudioDtos.SaveFullMcqQuestionRequest request) {
        if (request.options() == null || request.options().size() != 4) {
            throw new InvalidOperationException("Single-choice MCQ questions require exactly 4 answer options (A-D).");
        }
        Set<String> seen = new HashSet<>();
        long correct = 0;
        for (AiCourseStudioDtos.FullMcqQuestionOptionSafe opt : request.options()) {
            if (!seen.add(opt.optionText().toLowerCase(Locale.ROOT))) {
                throw new InvalidOperationException("MCQ answer options must be distinct.");
            }
            if (Boolean.TRUE.equals(opt.isCorrect())) {
                correct++;
            }
        }
        if (correct != 1) {
            throw new InvalidOperationException("Single-choice MCQ must mark exactly one correct option.");
        }
        String diff = request.difficulty() == null ? "MEDIUM" : request.difficulty().trim().toUpperCase(Locale.ROOT);
        if (!DIFFICULTIES.contains(diff)) {
            throw new InvalidOperationException("MCQ difficulty must be EASY, MEDIUM, or HARD.");
        }
        return diff;
    }

    private static String normalizeMaterialStatus(String raw, String fallback) {
        if (raw == null || raw.isBlank()) {
            return fallback;
        }
        String upper = raw.trim().toUpperCase(Locale.ROOT);
        if (!"VERIFIED".equals(upper) && !"UNVERIFIED".equals(upper) && !"NEEDS_REVIEW".equals(upper)) {
            throw new InvalidOperationException("Material verificationStatus must be VERIFIED, UNVERIFIED, or NEEDS_REVIEW.");
        }
        return upper;
    }

    private CourseStudioDtos.CourseVersionResponse requireDraftVersion(UUID versionId) {
        CourseStudioDtos.CourseVersionResponse version = courseRepository.findVersionById(versionId)
                .orElseThrow(() -> new ResourceNotFoundException("Course version not found."));
        StudioValidationSupport.requireDraftVersion(version);
        return version;
    }
}
