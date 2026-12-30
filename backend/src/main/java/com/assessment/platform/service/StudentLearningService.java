package com.assessment.platform.service;

import com.assessment.platform.audit.AuditAction;
import com.assessment.platform.audit.AuditService;
import com.assessment.platform.dto.StudentLearningDtos;
import com.assessment.platform.execution.CodeExecutionException;
import com.assessment.platform.execution.CodeExecutionModels;
import com.assessment.platform.execution.CodeExecutionProvider;
import com.assessment.platform.exception.InvalidOperationException;
import com.assessment.platform.repository.StudentLearningJdbcRepository;
import com.assessment.platform.repository.StudentLearningJdbcRepository.AssessmentRow;
import com.assessment.platform.repository.StudentLearningJdbcRepository.AttemptDetailRow;
import com.assessment.platform.repository.StudentLearningJdbcRepository.ChapterRow;
import com.assessment.platform.repository.StudentLearningJdbcRepository.CodingTestCaseResultInsert;
import com.assessment.platform.repository.StudentLearningJdbcRepository.CodingTestCaseSpec;
import com.assessment.platform.security.ActorDbContextExecutor;
import com.assessment.platform.security.PlatformUserDetails;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpSession;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

/**
 * Orchestrates all Student Learning, Quiz, Coding Assessment, and Chapter Unlock workflows
 * strictly through {@link ActorDbContextExecutor} ({@code assessment_student} pool with
 * transaction-scoped HMAC identity binding and authoritative PostgreSQL RLS).
 */
@Service
public class StudentLearningService {

    private static final Logger log = LoggerFactory.getLogger(StudentLearningService.class);
    private static final int MAX_CODING_SOURCE_BYTES = 65_536;
    private static final int MAX_CODING_STDIN_BYTES = 65_536;
    private static final int MAX_EXCERPT_BYTES = 8_000;
    private static final int RUN_RATE_LIMIT_MAX_REQUESTS = 15;
    private static final long RUN_RATE_LIMIT_WINDOW_SECONDS = 60L;

    private final ObjectProvider<ActorDbContextExecutor> actorDbContextExecutorProvider;
    private final StudentLearningJdbcRepository repository;
    private final AuditService auditService;
    private final ObjectMapper objectMapper;
    private final Map<UUID, Deque<Instant>> runRateLimitBuckets = new ConcurrentHashMap<>();
    private CodeExecutionProvider codeExecutionProvider;
    private JdbcTemplate appJdbcTemplate;

    public StudentLearningService(
            ObjectProvider<ActorDbContextExecutor> actorDbContextExecutorProvider,
            StudentLearningJdbcRepository repository,
            AuditService auditService,
            ObjectMapper objectMapper) {
        this.actorDbContextExecutorProvider = actorDbContextExecutorProvider;
        this.repository = repository;
        this.auditService = auditService;
        this.objectMapper = objectMapper;
    }

    @Autowired(required = false)
    public void setCodeExecutionProvider(CodeExecutionProvider codeExecutionProvider) {
        this.codeExecutionProvider = codeExecutionProvider;
    }

    @Autowired(required = false)
    public void setAppJdbcTemplate(JdbcTemplate appJdbcTemplate) {
        this.appJdbcTemplate = appJdbcTemplate;
    }

    private ActorDbContextExecutor requireExecutor() {
        ActorDbContextExecutor executor = actorDbContextExecutorProvider.getIfAvailable();
        if (executor == null) {
            throw new IllegalStateException("Student database pool is not enabled in current profile.");
        }
        return executor;
    }

    public List<StudentLearningDtos.StudentOfferingSummaryResponse> listMyOfferings(
            PlatformUserDetails principal,
            HttpSession session) {
        return requireExecutor().inStudentReadTx(principal, session, repository::listStudentOfferings);
    }

    public StudentLearningDtos.StudentWorkspaceResponse getWorkspace(
            PlatformUserDetails principal,
            HttpSession session,
            UUID offeringId) {
        ActorDbContextExecutor executor = requireExecutor();
        WorkspaceReadResult firstPass = executor.inStudentReadTx(
                principal, session, jdbc -> loadWorkspaceInternal(jdbc, offeringId));

        if (!firstPass.pendingNextChapterUnlockTargets().isEmpty()) {
            boolean unlockedAny = executor.inStudentWriteTx(principal, session, jdbc -> {
                boolean any = false;
                for (UUID targetChapterId : firstPass.pendingNextChapterUnlockTargets()) {
                    StudentLearningDtos.StudentChapterUnlockResponse eval =
                            repository.evaluateChapterUnlock(jdbc, offeringId, targetChapterId);
                    if (eval.unlocked()) {
                        any = true;
                    }
                }
                return any;
            });
            if (unlockedAny) {
                return executor.inStudentReadTx(
                        principal, session, jdbc -> loadWorkspaceInternal(jdbc, offeringId)).workspace();
            }
        }
        return firstPass.workspace();
    }

    public StudentLearningDtos.StudentChapterDetailResponse getChapterDetail(
            PlatformUserDetails principal,
            HttpSession session,
            UUID offeringId,
            UUID chapterId) {
        return requireExecutor().inStudentReadTx(principal, session, jdbc -> {
            var offering = requireEnrollmentOffering(jdbc, offeringId);
            if (!offering.accessibleForLearning() || offering.courseVersionId() == null) {
                throw new AccessDeniedException("Offering is not currently active for chapter learning.");
            }
            ChapterRow chapter = repository.findVisibleChapter(
                            jdbc, offering.courseVersionId(), chapterId, offering.enrollmentId())
                    .orElseThrow(() -> new AccessDeniedException("Chapter is not accessible in this offering."));
            boolean unlocked = repository.isChapterUnlockedForStudent(offering, chapter);
            if (!unlocked) {
                throw new AccessDeniedException("Target chapter is locked until preceding dual-gate requirements pass.");
            }

            var deadline = repository.findDeadline(jdbc, offering.offeringVersionId(), chapterId).orElse(null);
            var lessons = repository.listLessonsWithMaterials(jdbc, chapterId);
            List<AssessmentRow> assessments = repository.listVisibleAssessmentsForChapter(jdbc, chapterId);

            List<StudentLearningDtos.StudentQuizAttemptSummaryResponse> attempts =
                    repository.listQuizAttemptsForOffering(jdbc, offeringId);
            List<StudentLearningDtos.StudentCodingSubmissionSummaryResponse> submissions =
                    repository.listCodingSubmissionsForOffering(jdbc, offeringId);

            List<StudentLearningDtos.StudentAssessmentSummaryResponse> quizzes = new ArrayList<>();
            List<StudentLearningDtos.StudentChapterCodingAssessmentResponse> codingAssessments = new ArrayList<>();

            for (AssessmentRow a : assessments) {
                if ("QUIZ".equals(a.assessmentType())) {
                    quizzes.add(buildAssessmentSummary(a, offering, attempts, submissions));
                } else if ("CODING".equals(a.assessmentType()) && a.codingProblemId() != null) {
                    var problem = repository.findCodingProblemWithPublicTestCases(jdbc, a.codingProblemId())
                            .orElse(null);
                    var latestSub = submissions.stream()
                            .filter(s -> a.id().equals(s.assessmentId()))
                            .findFirst()
                            .orElse(null);
                    codingAssessments.add(new StudentLearningDtos.StudentChapterCodingAssessmentResponse(
                            a.id(),
                            a.chapterId(),
                            a.title(),
                            a.instructionsMarkdown(),
                            a.passingScorePercent(),
                            a.required(),
                            a.active(),
                            problem,
                            latestSub));
                }
            }

            return new StudentLearningDtos.StudentChapterDetailResponse(
                    offeringId,
                    offering.offeringVersionId(),
                    offering.courseVersionId(),
                    chapter.id(),
                    chapter.lineageId(),
                    chapter.chapterOrder(),
                    chapter.title(),
                    chapter.summary(),
                    true,
                    chapter.unlockedAt(),
                    chapter.unlockedAt() != null ? chapter.unlockReason() : "CHAPTER_1_BASE_UNLOCK",
                    deadline,
                    lessons,
                    quizzes,
                    codingAssessments);
        });
    }

    public StudentLearningDtos.StudentQuizDetailResponse getQuizDetail(
            PlatformUserDetails principal,
            HttpSession session,
            UUID offeringId,
            UUID assessmentId) {
        return requireExecutor().inStudentReadTx(principal, session, jdbc -> {
            var offering = requireEnrollmentOffering(jdbc, offeringId);
            AssessmentRow assessment = repository.findVisibleAssessment(jdbc, assessmentId, "QUIZ")
                    .orElseThrow(() -> new AccessDeniedException("Quiz assessment is locked or inaccessible."));
            List<StudentLearningDtos.StudentQuizAttemptSummaryResponse> history =
                    repository.listQuizAttemptsForAssessment(jdbc, offeringId, assessmentId);

            boolean inCurrentVersion = offering.courseVersionId() != null
                    && assessment.courseVersionId().equals(offering.courseVersionId());
            boolean unlockedInCurrent = false;
            if (inCurrentVersion) {
                ChapterRow chapter = repository.findVisibleChapter(
                                jdbc, offering.courseVersionId(), assessment.chapterId(), offering.enrollmentId())
                        .orElse(null);
                unlockedInCurrent = chapter != null && repository.isChapterUnlockedForStudent(offering, chapter);
            }

            if ((!inCurrentVersion || !unlockedInCurrent) && history.isEmpty()) {
                throw new AccessDeniedException("Quiz assessment is locked or inaccessible.");
            }

            var deadline = repository.findDeadline(jdbc, offering.offeringVersionId(), assessment.chapterId())
                    .orElse(null);
            boolean blockedByDeadline = deadline != null
                    && deadline.blockAfterDeadline()
                    && Instant.now().isAfter(deadline.dueAt());
            boolean canSubmit = offering.accessibleForLearning()
                    && inCurrentVersion
                    && unlockedInCurrent
                    && assessment.active()
                    && !blockedByDeadline;

            var questions = repository.listQuizQuestionsWithRedactedOptions(jdbc, assessmentId);

            return new StudentLearningDtos.StudentQuizDetailResponse(
                    offeringId,
                    offering.offeringVersionId(),
                    assessment.courseVersionId(),
                    assessment.chapterId(),
                    assessment.id(),
                    assessment.title(),
                    assessment.instructionsMarkdown(),
                    assessment.passingScorePercent(),
                    assessment.required(),
                    assessment.active(),
                    canSubmit,
                    deadline,
                    questions,
                    history);
        });
    }

    public StudentLearningDtos.StudentQuizAttemptResultResponse submitQuizAttempt(
            PlatformUserDetails principal,
            HttpSession session,
            UUID offeringId,
            UUID assessmentId,
            StudentLearningDtos.SubmitQuizAttemptRequest request) {
        if (request == null || request.attemptKey() == null || request.answers() == null) {
            throw new InvalidOperationException("attemptKey and answers map are required.");
        }
        String answersJson = serializeQuizAnswers(request.answers());

        return requireExecutor().inStudentWriteTx(principal, session, jdbc -> {
            UUID attemptId = repository.submitQuizAttempt(
                    jdbc, offeringId, assessmentId, request.attemptKey(), answersJson);
            var offering = requireEnrollmentOffering(jdbc, offeringId);
            return buildQuizAttemptResult(jdbc, offering, offeringId, assessmentId, attemptId);
        });
    }

    public StudentLearningDtos.StudentQuizAttemptResultResponse getQuizAttemptDetail(
            PlatformUserDetails principal,
            HttpSession session,
            UUID offeringId,
            UUID assessmentId,
            UUID attemptId) {
        return requireExecutor().inStudentReadTx(principal, session, jdbc -> {
            var offering = requireEnrollmentOffering(jdbc, offeringId);
            return buildQuizAttemptResult(jdbc, offering, offeringId, assessmentId, attemptId);
        });
    }

    public StudentLearningDtos.StudentCodingRunResponse runCodingPreview(
            PlatformUserDetails principal,
            HttpSession session,
            UUID offeringId,
            UUID assessmentId,
            StudentLearningDtos.RunCodingRequest request) {
        if (request == null || !"Main.java".equals(request.fileName())) {
            throw new InvalidOperationException("Only Main.java is accepted for coding execution.");
        }
        if (request.sourceCode() == null || request.sourceCode().isBlank()) {
            throw new InvalidOperationException("sourceCode must not be blank.");
        }
        if (request.sourceCode().getBytes(StandardCharsets.UTF_8).length > MAX_CODING_SOURCE_BYTES) {
            throw new InvalidOperationException("sourceCode exceeds the 64 KB (65,536 byte) limit.");
        }
        String stdin = request.stdin() != null ? request.stdin() : "";
        if (stdin.getBytes(StandardCharsets.UTF_8).length > MAX_CODING_STDIN_BYTES) {
            throw new InvalidOperationException("stdin exceeds the 64 KB (65,536 byte) limit.");
        }

        // Verify student authentication, offering access, chapter unlock, and coding problem outside provider call.
        Integer timeLimitSec = requireExecutor().inStudentReadTx(principal, session, jdbc -> {
            ReadCodingAssessmentResult loaded = loadCodingAssessmentSubmissionsInternal(jdbc, offeringId, assessmentId);
            if (!loaded.response().canSubmit()) {
                throw new AccessDeniedException("Coding assessment is locked or closed for execution.");
            }
            var problem = loaded.response().problem();
            if (problem == null) {
                throw new InvalidOperationException("Coding problem specification is missing.");
            }
            return Math.max(1, Math.min(30, (int) Math.ceil(problem.timeLimitMs() / 1000.0)));
        });

        if (codeExecutionProvider == null || !codeExecutionProvider.isEnabled()) {
            throw new CodeExecutionException(
                    CodeExecutionException.ErrorCategory.NOT_CONFIGURED,
                    "Java 25 code execution service is currently disabled.");
        }

        enforceRunRateLimit(principal.getUserId());

        CodeExecutionModels.CodeRunResult result = codeExecutionProvider.runSync(
                new CodeExecutionModels.CodeRunRequest(request.sourceCode(), stdin, timeLimitSec));

        Integer execMs = result.executionTimeSeconds() != null
                ? (int) Math.round(result.executionTimeSeconds() * 1000.0)
                : null;
        String message = buildRunSummaryMessage(result);
        return new StudentLearningDtos.StudentCodingRunResponse(
                result.status(),
                result.stdout(),
                result.stderr(),
                result.exitCode(),
                execMs,
                result.memoryKb(),
                result.outputTruncated(),
                result.timedOut(),
                result.memoryExceeded(),
                message);
    }

    public StudentLearningDtos.StudentCodingSubmissionDetailResponse submitCodingSolution(
            PlatformUserDetails principal,
            HttpSession session,
            UUID offeringId,
            UUID assessmentId,
            StudentLearningDtos.SubmitCodingRequest request) {
        if (request == null || request.idempotencyKey() == null) {
            throw new InvalidOperationException("fileName, sourceCode, and idempotencyKey are required.");
        }
        if (!"Main.java".equals(request.fileName())) {
            throw new InvalidOperationException("Only Main.java is accepted for coding submissions.");
        }
        if (request.sourceCode() == null || request.sourceCode().isBlank()) {
            throw new InvalidOperationException("sourceCode must not be blank.");
        }
        byte[] utf8 = request.sourceCode().getBytes(StandardCharsets.UTF_8);
        if (utf8.length > MAX_CODING_SOURCE_BYTES) {
            throw new InvalidOperationException("sourceCode exceeds the 64 KB (65,536 byte) limit.");
        }

        ActorDbContextExecutor executor = requireExecutor();
        StudentLearningDtos.StudentCodingSubmissionDetailResponse initial = executor.inStudentWriteTx(principal, session, jdbc -> {
            UUID submissionId = repository.enqueueCodingSubmission(
                    jdbc, offeringId, assessmentId, request.fileName(), request.sourceCode(), request.idempotencyKey());
            return loadSubmissionDetailInternal(jdbc, submissionId).detail();
        });

        if (codeExecutionProvider == null || !codeExecutionProvider.isEnabled() || !"QUEUED".equals(initial.status())) {
            return initial;
        }

        return judgeSubmissionWithProvider(principal, session, offeringId, assessmentId, initial, request.sourceCode());
    }

    public StudentLearningDtos.CodingAssessmentSubmissionsResponse listCodingAssessmentSubmissions(
            PlatformUserDetails principal,
            HttpSession session,
            UUID offeringId,
            UUID assessmentId) {
        ActorDbContextExecutor executor = requireExecutor();
        ReadCodingAssessmentResult firstPass = executor.inStudentReadTx(
                principal, session, jdbc -> loadCodingAssessmentSubmissionsInternal(jdbc, offeringId, assessmentId));

        if (firstPass.pendingUnlockNextChapterId() != null) {
            StudentLearningDtos.StudentChapterUnlockResponse eval = executor.inStudentWriteTx(
                    principal, session,
                    jdbc -> repository.evaluateChapterUnlock(jdbc, offeringId, firstPass.pendingUnlockNextChapterId()));
            var res = firstPass.response();
            return new StudentLearningDtos.CodingAssessmentSubmissionsResponse(
                    res.offeringId(),
                    res.offeringVersionId(),
                    res.assessmentId(),
                    res.chapterId(),
                    res.title(),
                    res.instructionsMarkdown(),
                    res.passingScorePercent(),
                    res.required(),
                    res.active(),
                    res.canSubmit(),
                    res.deadline(),
                    res.problem(),
                    res.submissions(),
                    eval);
        }
        return firstPass.response();
    }

    public StudentLearningDtos.StudentCodingSubmissionDetailResponse getCodingSubmissionDetail(
            PlatformUserDetails principal,
            HttpSession session,
            UUID submissionId) {
        ActorDbContextExecutor executor = requireExecutor();
        ReadSubmissionResult firstPass = executor.inStudentReadTx(
                principal, session, jdbc -> loadSubmissionDetailWithPendingUnlockCheck(jdbc, submissionId));

        if (firstPass.pendingUnlockOfferingId() != null && firstPass.pendingUnlockNextChapterId() != null) {
            StudentLearningDtos.StudentChapterUnlockResponse eval = executor.inStudentWriteTx(
                    principal, session,
                    jdbc -> repository.evaluateChapterUnlock(
                            jdbc, firstPass.pendingUnlockOfferingId(), firstPass.pendingUnlockNextChapterId()));
            var d = firstPass.detail();
            return new StudentLearningDtos.StudentCodingSubmissionDetailResponse(
                    d.id(),
                    d.assessmentId(),
                    d.problemId(),
                    d.offeringId(),
                    d.offeringVersionId(),
                    d.enrollmentId(),
                    d.fileName(),
                    d.status(),
                    d.scorePercent(),
                    d.passed(),
                    d.compilerOutput(),
                    d.submittedAt(),
                    d.startedAt(),
                    d.completedAt(),
                    d.sourceCode(),
                    d.publicTestCaseResults(),
                    eval);
        }
        return firstPass.detail();
    }

    public StudentLearningDtos.CancelCodingSubmissionResponse cancelCodingSubmission(
            PlatformUserDetails principal,
            HttpSession session,
            UUID submissionId) {
        return requireExecutor().inStudentWriteTx(principal, session, jdbc -> {
            boolean signalled = repository.cancelCodingSubmission(jdbc, submissionId);
            var detail = loadSubmissionDetailInternal(jdbc, submissionId).detail();
            return new StudentLearningDtos.CancelCodingSubmissionResponse(signalled, detail);
        });
    }

    public StudentLearningDtos.StudentChapterUnlockResponse evaluateChapterUnlock(
            PlatformUserDetails principal,
            HttpSession session,
            UUID offeringId,
            UUID chapterId,
            String ipAddress) {
        StudentLearningDtos.StudentChapterUnlockResponse result = requireExecutor().inStudentWriteTx(
                principal, session, jdbc -> {
                    requireEnrollmentOffering(jdbc, offeringId);
                    return repository.evaluateChapterUnlock(jdbc, offeringId, chapterId);
                });
        auditService.recordEvent(
                principal.getUserId(),
                AuditAction.CHAPTER_UNLOCK_EVALUATED,
                "CHAPTER",
                chapterId.toString(),
                Map.of(
                        "offeringId", offeringId.toString(),
                        "unlocked", result.unlocked(),
                        "reasonCode", result.reasonCode()),
                ipAddress);
        return result;
    }

    private WorkspaceReadResult loadWorkspaceInternal(JdbcTemplate jdbc, UUID offeringId) {
        var offering = requireEnrollmentOffering(jdbc, offeringId);
        List<ChapterRow> chapters = offering.courseVersionId() != null
                ? repository.listVisibleChapters(jdbc, offering.courseVersionId(), offering.enrollmentId())
                : List.of();
        Map<UUID, StudentLearningDtos.StudentChapterDeadlineResponse> deadlines =
                repository.mapDeadlinesByChapter(jdbc, offering.offeringVersionId());
        List<AssessmentRow> assessments = offering.courseVersionId() != null
                ? repository.listVisibleAssessmentsForCourseVersion(jdbc, offering.courseVersionId())
                : List.of();
        List<StudentLearningDtos.StudentQuizAttemptSummaryResponse> attempts =
                repository.listQuizAttemptsForOffering(jdbc, offeringId);
        List<StudentLearningDtos.StudentCodingSubmissionSummaryResponse> submissions =
                repository.listCodingSubmissionsForOffering(jdbc, offeringId);

        Map<UUID, List<AssessmentRow>> assessmentsByChapter = assessments.stream()
                .collect(Collectors.groupingBy(AssessmentRow::chapterId, LinkedHashMap::new, Collectors.toList()));

        List<StudentLearningDtos.StudentWorkspaceChapterResponse> chapterResponses = new ArrayList<>();
        int completedChapters = 0;

        Map<Integer, ChapterRow> byOrder = chapters.stream()
                .collect(Collectors.toMap(ChapterRow::chapterOrder, c -> c, (a, b) -> a));
        List<UUID> pendingUnlockTargets = new ArrayList<>();

        for (ChapterRow ch : chapters) {
            boolean unlocked = repository.isChapterUnlockedForStudent(offering, ch);
            List<AssessmentRow> chAssessments = assessmentsByChapter.getOrDefault(ch.id(), List.of());
            List<StudentLearningDtos.StudentAssessmentSummaryResponse> assessmentSummaries = chAssessments.stream()
                    .map(a -> buildAssessmentSummary(a, offering, attempts, submissions))
                    .toList();

            boolean hasRequiredQuiz = chAssessments.stream()
                    .anyMatch(a -> "QUIZ".equals(a.assessmentType()) && a.required() && a.active());
            boolean hasRequiredCoding = chAssessments.stream()
                    .anyMatch(a -> "CODING".equals(a.assessmentType()) && a.required() && a.active());
            boolean allRequiredPassed = hasRequiredQuiz && hasRequiredCoding && assessmentSummaries.stream()
                    .filter(s -> s.required() && s.active())
                    .allMatch(s -> Boolean.TRUE.equals(s.passedEffectively()));
            if (allRequiredPassed) {
                completedChapters++;
            }

            if (offering.accessibleForLearning() && unlocked) {
                boolean hasPassedCodingInCurrent = chAssessments.stream()
                        .filter(a -> "CODING".equals(a.assessmentType()) && a.required() && a.active())
                        .allMatch(a -> submissions.stream().anyMatch(sub ->
                                a.id().equals(sub.assessmentId())
                                        && offering.offeringVersionId().equals(sub.offeringVersionId())
                                        && sub.passed()));
                ChapterRow nextCh = byOrder.get(ch.chapterOrder() + 1);
                if (hasPassedCodingInCurrent && nextCh != null && nextCh.unlockedAt() == null) {
                    pendingUnlockTargets.add(nextCh.id());
                }
            }

            String effectiveReason = ch.unlockedAt() != null
                    ? ch.unlockReason()
                    : (unlocked ? "CHAPTER_1_BASE_UNLOCK" : null);

            chapterResponses.add(new StudentLearningDtos.StudentWorkspaceChapterResponse(
                    ch.id(),
                    ch.courseVersionId(),
                    ch.lineageId(),
                    ch.chapterOrder(),
                    ch.title(),
                    ch.summary(),
                    unlocked,
                    ch.unlockedAt(),
                    effectiveReason,
                    deadlines.get(ch.id()),
                    assessmentSummaries));
        }

        var workspace = new StudentLearningDtos.StudentWorkspaceResponse(
                offering,
                completedChapters,
                chapters.size(),
                chapterResponses);
        return new WorkspaceReadResult(workspace, pendingUnlockTargets);
    }

    private ReadCodingAssessmentResult loadCodingAssessmentSubmissionsInternal(
            JdbcTemplate jdbc,
            UUID offeringId,
            UUID assessmentId) {
        var offering = requireEnrollmentOffering(jdbc, offeringId);
        AssessmentRow assessment = repository.findVisibleAssessment(jdbc, assessmentId, "CODING")
                .orElseThrow(() -> new AccessDeniedException("Coding assessment is locked or inaccessible."));
        List<StudentLearningDtos.StudentCodingSubmissionSummaryResponse> summaries =
                repository.listCodingSubmissionsForAssessment(jdbc, offeringId, assessmentId);

        boolean inCurrentVersion = offering.courseVersionId() != null
                && assessment.courseVersionId().equals(offering.courseVersionId());
        boolean unlockedInCurrent = false;
        ChapterRow chapter = null;
        if (inCurrentVersion) {
            chapter = repository.findVisibleChapter(
                            jdbc, offering.courseVersionId(), assessment.chapterId(), offering.enrollmentId())
                    .orElse(null);
            unlockedInCurrent = chapter != null && repository.isChapterUnlockedForStudent(offering, chapter);
        }

        if ((!inCurrentVersion || !unlockedInCurrent) && summaries.isEmpty()) {
            throw new AccessDeniedException("Coding assessment is locked or inaccessible.");
        }

        var deadline = repository.findDeadline(jdbc, offering.offeringVersionId(), assessment.chapterId()).orElse(null);
        boolean blockedByDeadline = deadline != null
                && deadline.blockAfterDeadline()
                && Instant.now().isAfter(deadline.dueAt());
        boolean canSubmit = offering.accessibleForLearning()
                && inCurrentVersion
                && unlockedInCurrent
                && assessment.active()
                && !blockedByDeadline;

        var problem = assessment.codingProblemId() != null
                ? repository.findCodingProblemWithPublicTestCases(jdbc, assessment.codingProblemId()).orElse(null)
                : null;

        List<UUID> subIds = summaries.stream().map(StudentLearningDtos.StudentCodingSubmissionSummaryResponse::id).toList();
        var resultsBySub = repository.mapPublicTestCaseResultsBySubmission(jdbc, subIds);

        List<StudentLearningDtos.StudentCodingSubmissionDetailResponse> details = summaries.stream()
                .map(s -> toDetailResponse(s, resultsBySub.getOrDefault(s.id(), List.of()), null))
                .toList();

        UUID pendingNextChapterId = null;
        if (offering.accessibleForLearning() && inCurrentVersion && chapter != null) {
            boolean hasPassedInCurrent = summaries.stream()
                    .anyMatch(s -> s.passed() && offering.offeringVersionId().equals(s.offeringVersionId()));
            if (hasPassedInCurrent) {
                pendingNextChapterId = repository.findNextChapterIdToUnlock(
                                jdbc, offering.courseVersionId(), offering.enrollmentId(), chapter.chapterOrder())
                        .orElse(null);
            }
        }

        var response = new StudentLearningDtos.CodingAssessmentSubmissionsResponse(
                offeringId,
                offering.offeringVersionId(),
                assessment.id(),
                assessment.chapterId(),
                assessment.title(),
                assessment.instructionsMarkdown(),
                assessment.passingScorePercent(),
                assessment.required(),
                assessment.active(),
                canSubmit,
                deadline,
                problem,
                details,
                null);
        return new ReadCodingAssessmentResult(response, pendingNextChapterId);
    }

    private ReadSubmissionResult loadSubmissionDetailInternal(JdbcTemplate jdbc, UUID submissionId) {
        var summary = repository.findCodingSubmissionSummary(jdbc, submissionId)
                .orElseThrow(() -> new AccessDeniedException("Coding submission not found or inaccessible."));
        var results = repository.mapPublicTestCaseResultsBySubmission(jdbc, List.of(submissionId))
                .getOrDefault(submissionId, List.of());
        return new ReadSubmissionResult(toDetailResponse(summary, results, null), null, null);
    }

    private ReadSubmissionResult loadSubmissionDetailWithPendingUnlockCheck(JdbcTemplate jdbc, UUID submissionId) {
        var summary = repository.findCodingSubmissionSummary(jdbc, submissionId)
                .orElseThrow(() -> new AccessDeniedException("Coding submission not found or inaccessible."));
        var results = repository.mapPublicTestCaseResultsBySubmission(jdbc, List.of(submissionId))
                .getOrDefault(submissionId, List.of());

        UUID pendingOfferingId = null;
        UUID pendingNextChapterId = null;
        if (summary.passed() && summary.offeringId() != null && summary.assessmentId() != null) {
            var offeringOpt = repository.findStudentOffering(jdbc, summary.offeringId());
            if (offeringOpt.isPresent()) {
                var offering = offeringOpt.get();
                if (offering.accessibleForLearning()
                        && offering.offeringVersionId().equals(summary.offeringVersionId())
                        && offering.courseVersionId() != null) {
                    var assessmentOpt = repository.findVisibleAssessment(jdbc, summary.assessmentId(), "CODING");
                    if (assessmentOpt.isPresent()) {
                        var assessment = assessmentOpt.get();
                        var orderOpt = repository.findChapterOrder(jdbc, assessment.chapterId());
                        if (orderOpt.isPresent()) {
                            var nextOpt = repository.findNextChapterIdToUnlock(
                                    jdbc, offering.courseVersionId(), offering.enrollmentId(), orderOpt.get());
                            if (nextOpt.isPresent()) {
                                pendingOfferingId = offering.offeringId();
                                pendingNextChapterId = nextOpt.get();
                            }
                        }
                    }
                }
            }
        }
        return new ReadSubmissionResult(
                toDetailResponse(summary, results, null),
                pendingOfferingId,
                pendingNextChapterId);
    }

    private StudentLearningDtos.StudentQuizAttemptResultResponse buildQuizAttemptResult(
            JdbcTemplate jdbc,
            StudentLearningDtos.StudentOfferingSummaryResponse offering,
            UUID offeringId,
            UUID assessmentId,
            UUID attemptId) {
        AttemptDetailRow attempt = repository.findQuizAttemptDetail(jdbc, offeringId, assessmentId, attemptId)
                .orElseThrow(() -> new AccessDeniedException("Quiz attempt not found or inaccessible."));
        var adjustments = repository.listAttemptAdjustments(jdbc, attemptId);
        var answers = repository.listAttemptAnswerResults(jdbc, attemptId);

        StudentLearningDtos.StudentChapterUnlockResponse nextUnlock = null;
        if (offering.courseVersionId() != null
                && attempt.courseVersionId().equals(offering.courseVersionId())) {
            Integer chOrder = repository.findChapterOrder(jdbc, attempt.chapterId()).orElse(null);
            if (chOrder != null) {
                var chapters = repository.listVisibleChapters(jdbc, offering.courseVersionId(), offering.enrollmentId());
                ChapterRow nextCh = chapters.stream()
                        .filter(c -> c.chapterOrder() == chOrder + 1)
                        .findFirst()
                        .orElse(null);
                if (nextCh != null) {
                    boolean unlocked = repository.isChapterUnlockedForStudent(offering, nextCh);
                    nextUnlock = new StudentLearningDtos.StudentChapterUnlockResponse(
                            offeringId,
                            nextCh.id(),
                            unlocked,
                            nextCh.unlockedAt(),
                            unlocked ? (nextCh.unlockReason() != null ? nextCh.unlockReason() : "UNLOCKED")
                                    : "DUAL_GATE_INCOMPLETE");
                }
            }
        }

        return new StudentLearningDtos.StudentQuizAttemptResultResponse(
                attempt.id(),
                attempt.assessmentId(),
                attempt.chapterId(),
                attempt.courseVersionId(),
                attempt.offeringId(),
                attempt.offeringVersionId(),
                attempt.enrollmentId(),
                attempt.attemptKey(),
                attempt.status(),
                attempt.rawScore(),
                attempt.maxScore(),
                attempt.scorePercent(),
                attempt.passed(),
                attempt.effectiveScorePercent(),
                attempt.effectivePassed(),
                attempt.startedAt(),
                attempt.submittedAt(),
                adjustments,
                answers,
                nextUnlock);
    }

    private StudentLearningDtos.StudentAssessmentSummaryResponse buildAssessmentSummary(
            AssessmentRow a,
            StudentLearningDtos.StudentOfferingSummaryResponse offering,
            List<StudentLearningDtos.StudentQuizAttemptSummaryResponse> attempts,
            List<StudentLearningDtos.StudentCodingSubmissionSummaryResponse> submissions) {
        if ("QUIZ".equals(a.assessmentType())) {
            var matching = attempts.stream()
                    .filter(at -> a.id().equals(at.assessmentId()))
                    .toList();
            Integer bestEffectiveScore = matching.stream()
                    .filter(at -> "SUBMITTED".equals(at.status()))
                    .map(StudentLearningDtos.StudentQuizAttemptSummaryResponse::effectiveScorePercent)
                    .max(Integer::compareTo)
                    .orElse(null);
            Boolean passedInCurrentVersion = matching.stream()
                    .filter(at -> "SUBMITTED".equals(at.status())
                            && offering.offeringVersionId().equals(at.offeringVersionId()))
                    .anyMatch(StudentLearningDtos.StudentQuizAttemptSummaryResponse::effectivePassed);
            Boolean anyPassedHistorical = matching.stream()
                    .filter(at -> "SUBMITTED".equals(at.status()))
                    .anyMatch(StudentLearningDtos.StudentQuizAttemptSummaryResponse::effectivePassed);
            Boolean passedEffectively = matching.isEmpty()
                    ? null
                    : (offering.accessibleForLearning() ? passedInCurrentVersion : anyPassedHistorical);
            return new StudentLearningDtos.StudentAssessmentSummaryResponse(
                    a.id(),
                    a.chapterId(),
                    a.courseVersionId(),
                    a.assessmentType(),
                    a.title(),
                    a.instructionsMarkdown(),
                    a.passingScorePercent(),
                    a.required(),
                    a.active(),
                    null,
                    matching.size(),
                    bestEffectiveScore,
                    passedEffectively,
                    null);
        }

        var matchingSubs = submissions.stream()
                .filter(s -> a.id().equals(s.assessmentId()))
                .toList();
        Integer bestScore = matchingSubs.stream()
                .map(StudentLearningDtos.StudentCodingSubmissionSummaryResponse::scorePercent)
                .max(Integer::compareTo)
                .orElse(null);
        Boolean passedInCurrent = matchingSubs.stream()
                .filter(s -> offering.offeringVersionId().equals(s.offeringVersionId()))
                .anyMatch(StudentLearningDtos.StudentCodingSubmissionSummaryResponse::passed);
        Boolean anyPassedHistorical = matchingSubs.stream()
                .anyMatch(StudentLearningDtos.StudentCodingSubmissionSummaryResponse::passed);
        Boolean passed = matchingSubs.isEmpty()
                ? null
                : (offering.accessibleForLearning() ? passedInCurrent : anyPassedHistorical);
        String latestStatus = matchingSubs.stream()
                .max(Comparator.comparing(StudentLearningDtos.StudentCodingSubmissionSummaryResponse::submittedAt))
                .map(StudentLearningDtos.StudentCodingSubmissionSummaryResponse::status)
                .orElse(null);
        return new StudentLearningDtos.StudentAssessmentSummaryResponse(
                a.id(),
                a.chapterId(),
                a.courseVersionId(),
                a.assessmentType(),
                a.title(),
                a.instructionsMarkdown(),
                a.passingScorePercent(),
                a.required(),
                a.active(),
                a.codingProblemId(),
                matchingSubs.size(),
                bestScore,
                passed,
                latestStatus);
    }

    private StudentLearningDtos.StudentOfferingSummaryResponse requireEnrollmentOffering(
            JdbcTemplate jdbc,
            UUID offeringId) {
        return repository.findStudentOffering(jdbc, offeringId)
                .orElseThrow(() -> new AccessDeniedException("Offering enrollment not found for current student."));
    }

    private String serializeQuizAnswers(Map<UUID, List<UUID>> answers) {
        Map<String, List<String>> clean = new LinkedHashMap<>();
        for (Map.Entry<UUID, List<UUID>> entry : answers.entrySet()) {
            if (entry.getKey() == null) {
                throw new InvalidOperationException("Question ID in answers must not be null.");
            }
            List<UUID> opts = entry.getValue() != null ? entry.getValue() : List.of();
            List<String> optStrings = new ArrayList<>(opts.size());
            for (UUID optId : opts) {
                if (optId == null) {
                    throw new InvalidOperationException("Option ID in answers must not be null.");
                }
                optStrings.add(optId.toString());
            }
            clean.put(entry.getKey().toString(), optStrings);
        }
        try {
            return objectMapper.writeValueAsString(clean);
        } catch (JsonProcessingException e) {
            throw new InvalidOperationException("Failed to serialize quiz answers.");
        }
    }

    private static StudentLearningDtos.StudentCodingSubmissionDetailResponse toDetailResponse(
            StudentLearningDtos.StudentCodingSubmissionSummaryResponse summary,
            List<StudentLearningDtos.StudentPublicTestCaseResultResponse> results,
            StudentLearningDtos.StudentChapterUnlockResponse nextUnlock) {
        return new StudentLearningDtos.StudentCodingSubmissionDetailResponse(
                summary.id(),
                summary.assessmentId(),
                summary.problemId(),
                summary.offeringId(),
                summary.offeringVersionId(),
                summary.enrollmentId(),
                summary.fileName(),
                summary.status(),
                summary.scorePercent(),
                summary.passed(),
                summary.compilerOutput(),
                summary.submittedAt(),
                summary.startedAt(),
                summary.completedAt(),
                summary.sourceCode(),
                results,
                nextUnlock);
    }

    private record WorkspaceReadResult(
            StudentLearningDtos.StudentWorkspaceResponse workspace,
            List<UUID> pendingNextChapterUnlockTargets) {
    }

    private StudentLearningDtos.StudentCodingSubmissionDetailResponse judgeSubmissionWithProvider(
            PlatformUserDetails principal,
            HttpSession session,
            UUID offeringId,
            UUID assessmentId,
            StudentLearningDtos.StudentCodingSubmissionDetailResponse initial,
            String sourceCode) {
        ActorDbContextExecutor executor = requireExecutor();
        Instant startedAt = Instant.now();

        AssessmentContext ctx = executor.inStudentReadTx(principal, session, jdbc -> {
            ReadCodingAssessmentResult loaded = loadCodingAssessmentSubmissionsInternal(jdbc, offeringId, assessmentId);
            var res = loaded.response();
            var problem = res.problem();
            int passingScore = problem != null ? problem.passingScorePercent() : res.passingScorePercent();
            int timeLimitSec = problem != null
                    ? Math.max(1, Math.min(30, (int) Math.ceil(problem.timeLimitMs() / 1000.0)))
                    : 10;
            List<CodingTestCaseSpec> allCases = loadAllTestCasesSafe(jdbc, initial.problemId());
            return new AssessmentContext(res.chapterId(), passingScore, timeLimitSec, allCases);
        });

        if (ctx.testCases().isEmpty()) {
            Instant completedAt = Instant.now();
            boolean recorded = persistResultSafe(principal, session, initial.id(), "SYSTEM_ERROR",
                    "No test cases are configured for this coding problem.",
                    0, 0, 0, 0, 0, false, startedAt, completedAt, List.of(), "DEAD_LETTER", "NO_TEST_CASES");
            if (!recorded) {
                return executor.inStudentReadTx(principal, session,
                        jdbc -> loadSubmissionDetailInternal(jdbc, initial.id()).detail());
            }
            return new StudentLearningDtos.StudentCodingSubmissionDetailResponse(
                    initial.id(), initial.assessmentId(), initial.problemId(), initial.offeringId(),
                    initial.offeringVersionId(), initial.enrollmentId(), initial.fileName(),
                    "SYSTEM_ERROR", 0, false, "No test cases are configured for this coding problem.",
                    initial.submittedAt(), startedAt, completedAt, initial.sourceCode(), List.of(), null);
        }

        List<CodeExecutionModels.TestCaseInput> testInputs = new ArrayList<>(ctx.testCases().size());
        for (CodingTestCaseSpec tc : ctx.testCases()) {
            String label = tc.isPublic() ? "Public Case " + tc.caseOrder() : "Hidden Case " + tc.caseOrder();
            testInputs.add(new CodeExecutionModels.TestCaseInput(
                    label,
                    tc.inputData(),
                    tc.expectedOutput(),
                    !tc.isPublic()));
        }

        CodeExecutionModels.TestSuiteRunResult suiteResult;
        try {
            suiteResult = codeExecutionProvider.runTests(
                    new CodeExecutionModels.TestSuiteRunRequest(sourceCode, testInputs, ctx.timeLimitSeconds()));
        } catch (CodeExecutionException ex) {
            Instant completedAt = Instant.now();
            String safeMessage = "Java 25 execution service unavailable: " + ex.getMessage();
            boolean recorded = persistResultSafe(principal, session, initial.id(), "SYSTEM_ERROR", safeMessage,
                    0, ctx.testCases().size(), 0, sumWeights(ctx.testCases()), 0, false,
                    startedAt, completedAt, List.of(), "DEAD_LETTER", ex.getCategory().name());
            if (!recorded) {
                return executor.inStudentReadTx(principal, session,
                        jdbc -> loadSubmissionDetailInternal(jdbc, initial.id()).detail());
            }
            return new StudentLearningDtos.StudentCodingSubmissionDetailResponse(
                    initial.id(), initial.assessmentId(), initial.problemId(), initial.offeringId(),
                    initial.offeringVersionId(), initial.enrollmentId(), initial.fileName(),
                    "SYSTEM_ERROR", 0, false, safeMessage,
                    initial.submittedAt(), startedAt, completedAt, initial.sourceCode(), List.of(), null);
        } catch (RuntimeException ex) {
            Instant completedAt = Instant.now();
            String safeMessage = "Java 25 execution failed unexpectedly.";
            boolean recorded = persistResultSafe(principal, session, initial.id(), "SYSTEM_ERROR", safeMessage,
                    0, ctx.testCases().size(), 0, sumWeights(ctx.testCases()), 0, false,
                    startedAt, completedAt, List.of(), "DEAD_LETTER", "INTERNAL_ERROR");
            if (!recorded) {
                return executor.inStudentReadTx(principal, session,
                        jdbc -> loadSubmissionDetailInternal(jdbc, initial.id()).detail());
            }
            return new StudentLearningDtos.StudentCodingSubmissionDetailResponse(
                    initial.id(), initial.assessmentId(), initial.problemId(), initial.offeringId(),
                    initial.offeringVersionId(), initial.enrollmentId(), initial.fileName(),
                    "SYSTEM_ERROR", 0, false, safeMessage,
                    initial.submittedAt(), startedAt, completedAt, initial.sourceCode(), List.of(), null);
        }

        Instant completedAt = Instant.now();
        String compilerOut = truncateUtf8(suiteResult.compilerOutput(), 16_000);
        boolean compilationError = "COMPILATION_ERROR".equalsIgnoreCase(suiteResult.status())
                || (suiteResult.verdicts().isEmpty() && StringUtils.hasText(compilerOut));

        int totalWeight = sumWeights(ctx.testCases());
        int earnedWeight = 0;
        int passedCount = 0;
        boolean sawTle = false;
        boolean sawMle = false;
        boolean sawRuntime = false;
        List<CodingTestCaseResultInsert> dbInserts = new ArrayList<>(ctx.testCases().size());
        List<StudentLearningDtos.StudentPublicTestCaseResultResponse> publicResponses = new ArrayList<>();

        for (int i = 0; i < ctx.testCases().size(); i++) {
            CodingTestCaseSpec spec = ctx.testCases().get(i);
            CodeExecutionModels.TestCaseVerdict v = i < suiteResult.verdicts().size() ? suiteResult.verdicts().get(i) : null;
            boolean casePassed = !compilationError && v != null && v.passed();
            String outcome = mapCaseOutcome(compilationError, v);
            if ("TIME_LIMIT_EXCEEDED".equals(outcome)) sawTle = true;
            if ("MEMORY_LIMIT_EXCEEDED".equals(outcome)) sawMle = true;
            if ("RUNTIME_ERROR".equals(outcome)) sawRuntime = true;
            if (casePassed) {
                passedCount++;
                earnedWeight += spec.weight();
            }
            Integer execMs = (v != null && v.executionTimeSeconds() != null)
                    ? (int) Math.round(v.executionTimeSeconds() * 1000.0)
                    : null;
            String actualExcerpt = spec.isPublic() && v != null ? truncateUtf8(v.stdout(), MAX_EXCERPT_BYTES) : null;
            String errorExcerpt = spec.isPublic() && v != null ? truncateUtf8(v.stderr(), MAX_EXCERPT_BYTES) : null;

            dbInserts.add(new CodingTestCaseResultInsert(
                    spec.id(), spec.caseOrder(), spec.isPublic(), spec.weight(),
                    outcome, casePassed, execMs, v != null ? v.exitCode() : null,
                    actualExcerpt, errorExcerpt));

            if (spec.isPublic()) {
                publicResponses.add(new StudentLearningDtos.StudentPublicTestCaseResultResponse(
                        UUID.randomUUID(), initial.id(), spec.id(), spec.caseOrder(),
                        outcome, casePassed, execMs, actualExcerpt, errorExcerpt));
            }
        }

        int scorePercent = totalWeight > 0
                ? BigDecimal.valueOf(earnedWeight)
                        .multiply(BigDecimal.valueOf(100))
                        .divide(BigDecimal.valueOf(totalWeight), 0, RoundingMode.HALF_UP)
                        .intValue()
                : 0;
        boolean passed = !compilationError && scorePercent >= ctx.passingScorePercent();
        String finalStatus;
        if (compilationError) finalStatus = "COMPILATION_ERROR";
        else if (passed) finalStatus = "PASSED";
        else if (sawTle) finalStatus = "TIME_LIMIT_EXCEEDED";
        else if (sawMle) finalStatus = "MEMORY_LIMIT_EXCEEDED";
        else if (sawRuntime) finalStatus = "RUNTIME_ERROR";
        else finalStatus = "FAILED";

        boolean recorded = persistResultSafe(principal, session, initial.id(), finalStatus,
                StringUtils.hasText(compilerOut) ? compilerOut : null,
                passedCount, ctx.testCases().size(), earnedWeight, totalWeight, scorePercent, passed,
                startedAt, completedAt, dbInserts, "COMPLETED", null);
        if (!recorded) {
            return executor.inStudentReadTx(principal, session,
                    jdbc -> loadSubmissionDetailInternal(jdbc, initial.id()).detail());
        }

        StudentLearningDtos.StudentChapterUnlockResponse nextUnlock = null;
        if (passed) {
            try {
                nextUnlock = executor.inStudentWriteTx(principal, session, jdbc ->
                        repository.evaluateChapterUnlock(jdbc, offeringId, ctx.chapterId()));
            } catch (RuntimeException ex) {
                log.debug("Post-submission chapter unlock check skipped: {}", ex.getMessage());
            }
        }

        return new StudentLearningDtos.StudentCodingSubmissionDetailResponse(
                initial.id(), initial.assessmentId(), initial.problemId(), initial.offeringId(),
                initial.offeringVersionId(), initial.enrollmentId(), initial.fileName(),
                finalStatus, scorePercent, passed,
                StringUtils.hasText(compilerOut) ? compilerOut : null,
                initial.submittedAt(), startedAt, completedAt, initial.sourceCode(),
                publicResponses, nextUnlock);
    }

    private List<CodingTestCaseSpec> loadAllTestCasesSafe(JdbcTemplate studentJdbc, UUID problemId) {
        if (appJdbcTemplate != null) {
            return repository.listAllCodingTestCasesForProblem(appJdbcTemplate, problemId);
        }
        return repository.listAllCodingTestCasesForProblem(studentJdbc, problemId);
    }

    private boolean persistResultSafe(
            PlatformUserDetails principal,
            HttpSession session,
            UUID submissionId,
            String status,
            String compilerOutput,
            int passedCount,
            int totalCount,
            int earnedWeight,
            int totalWeight,
            int scorePercent,
            boolean passed,
            Instant startedAt,
            Instant completedAt,
            List<CodingTestCaseResultInsert> results,
            String jobStatus,
            String lastErrorCode) {
        return requireExecutor().inStudentWriteTx(principal, session, jdbc ->
                repository.persistOnlineCompilerSubmissionResult(
                        jdbc, submissionId, status, compilerOutput,
                        passedCount, totalCount, earnedWeight, totalWeight,
                        scorePercent, passed, startedAt, completedAt,
                        results, jobStatus, lastErrorCode));
    }

    private void enforceRunRateLimit(UUID userId) {
        Instant now = Instant.now();
        Instant cutoff = now.minusSeconds(RUN_RATE_LIMIT_WINDOW_SECONDS);
        Deque<Instant> bucket = runRateLimitBuckets.computeIfAbsent(userId, k -> new ArrayDeque<>());
        synchronized (bucket) {
            while (!bucket.isEmpty() && bucket.peekFirst().isBefore(cutoff)) {
                bucket.pollFirst();
            }
            if (bucket.size() >= RUN_RATE_LIMIT_MAX_REQUESTS) {
                throw new CodeExecutionException(
                        CodeExecutionException.ErrorCategory.RATE_LIMITED,
                        "Too many code execution requests. Please wait a minute before running again.",
                        429,
                        RUN_RATE_LIMIT_WINDOW_SECONDS,
                        null);
            }
            bucket.addLast(now);
        }
    }

    private static String buildRunSummaryMessage(CodeExecutionModels.CodeRunResult r) {
        if (r.timedOut() || "TIME_LIMIT_EXCEEDED".equals(r.status())) {
            return "Execution timed out.";
        }
        if (r.memoryExceeded() || "MEMORY_LIMIT_EXCEEDED".equals(r.status())) {
            return "Execution exceeded the memory limit.";
        }
        if ("COMPILATION_ERROR".equals(r.status())) {
            return "Compilation failed.";
        }
        if ("RUNTIME_ERROR".equals(r.status()) || (r.exitCode() != null && r.exitCode() != 0)) {
            return "Program exited with non-zero status (" + (r.exitCode() != null ? r.exitCode() : "error") + ").";
        }
        return "Execution completed.";
    }

    private static String mapCaseOutcome(boolean compilationError, CodeExecutionModels.TestCaseVerdict v) {
        if (compilationError || v == null) {
            return "SKIPPED";
        }
        if (v.passed()) {
            return "PASSED";
        }
        String verdict = v.verdict() != null ? v.verdict().toUpperCase(Locale.ROOT) : "";
        if (verdict.contains("TIME_LIMIT") || verdict.contains("TLE")) return "TIME_LIMIT_EXCEEDED";
        if (verdict.contains("MEMORY_LIMIT") || verdict.contains("MLE")) return "MEMORY_LIMIT_EXCEEDED";
        if (verdict.contains("RUNTIME") || verdict.contains("NZEC") || (v.exitCode() != null && v.exitCode() != 0 && v.exitCode() != 124 && v.exitCode() != 137)) {
            return "RUNTIME_ERROR";
        }
        return "WRONG_ANSWER";
    }

    private static int sumWeights(List<CodingTestCaseSpec> cases) {
        int sum = 0;
        for (CodingTestCaseSpec tc : cases) {
            sum += Math.max(1, tc.weight());
        }
        return sum;
    }

    private static String truncateUtf8(String raw, int maxBytes) {
        if (raw == null) return null;
        byte[] bytes = raw.getBytes(StandardCharsets.UTF_8);
        if (bytes.length <= maxBytes) return raw;
        int end = maxBytes;
        while (end > 0 && (bytes[end] & 0xC0) == 0x80) end--;
        return new String(bytes, 0, end, StandardCharsets.UTF_8);
    }

    private record AssessmentContext(
            UUID chapterId,
            int passingScorePercent,
            int timeLimitSeconds,
            List<CodingTestCaseSpec> testCases) {
    }

    private record ReadCodingAssessmentResult(
            StudentLearningDtos.CodingAssessmentSubmissionsResponse response,
            UUID pendingUnlockNextChapterId) {
    }

    private record ReadSubmissionResult(
            StudentLearningDtos.StudentCodingSubmissionDetailResponse detail,
            UUID pendingUnlockOfferingId,
            UUID pendingUnlockNextChapterId) {
    }
}
