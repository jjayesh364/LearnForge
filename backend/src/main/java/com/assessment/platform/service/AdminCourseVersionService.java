package com.assessment.platform.service;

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
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class AdminCourseVersionService {

    private final AdminCourseJdbcRepository courseRepository;
    private final AdminCurriculumJdbcRepository curriculumRepository;
    private final AdminAssessmentJdbcRepository assessmentRepository;
    private final AiCourseStudioJdbcRepository aiStudioRepository;
    private final AuditService auditService;
    private com.assessment.platform.repository.CodingAssessmentRepairJdbcRepository repairRepository;

    public AdminCourseVersionService(
            AdminCourseJdbcRepository courseRepository,
            AdminCurriculumJdbcRepository curriculumRepository,
            AdminAssessmentJdbcRepository assessmentRepository,
            AuditService auditService) {
        this(courseRepository, curriculumRepository, assessmentRepository, null, auditService);
    }

    @Autowired
    public AdminCourseVersionService(
            AdminCourseJdbcRepository courseRepository,
            AdminCurriculumJdbcRepository curriculumRepository,
            AdminAssessmentJdbcRepository assessmentRepository,
            AiCourseStudioJdbcRepository aiStudioRepository,
            AuditService auditService) {
        this.courseRepository = courseRepository;
        this.curriculumRepository = curriculumRepository;
        this.assessmentRepository = assessmentRepository;
        this.aiStudioRepository = aiStudioRepository;
        this.auditService = auditService;
    }

    @Autowired(required = false)
    public void setRepairRepository(com.assessment.platform.repository.CodingAssessmentRepairJdbcRepository repairRepository) {
        this.repairRepository = repairRepository;
    }

    @Transactional(readOnly = true)
    public List<CourseStudioDtos.CourseVersionResponse> listVersions(UUID courseId) {
        requireCourse(courseId);
        return courseRepository.listVersions(courseId);
    }

    @Transactional(readOnly = true)
    public CourseStudioDtos.CourseVersionResponse getVersion(UUID versionId) {
        return courseRepository.findVersionById(versionId)
                .orElseThrow(() -> new ResourceNotFoundException("Course version not found."));
    }

    @Transactional
    public CourseStudioDtos.CourseVersionResponse createVersion(
            UUID courseId,
            CourseStudioDtos.CreateCourseVersionRequest request,
            UUID adminUserId,
            String ipAddress) {
        CourseStudioDtos.CourseSummaryResponse course = requireCourse(courseId);
        if (!"ACTIVE".equals(course.status())) {
            throw new InvalidOperationException("Cannot create versions under an archived course.");
        }
        String source = StudioValidationSupport.normalizeCreationSource(request.creationSource());
        String defaultReview = "AI_GENERATED".equals(source) ? "PENDING_REVIEW" : "APPROVED";
        String reviewStatus = StudioValidationSupport.normalizeReviewStatus(request.reviewStatus(), defaultReview);
        int nextNum = courseRepository.nextVersionNumber(courseId);
        UUID versionId = UUID.randomUUID();
        CourseStudioDtos.CourseVersionResponse created = courseRepository.insertVersion(
                versionId,
                courseId,
                nextNum,
                request.title(),
                request.description(),
                source,
                reviewStatus,
                adminUserId);

        auditService.recordEvent(
                adminUserId,
                AuditAction.COURSE_VERSION_CREATED,
                "COURSE_VERSION",
                versionId.toString(),
                Map.of("courseId", courseId.toString(), "versionNumber", nextNum, "creationSource", source),
                ipAddress);
        return created;
    }

    @Transactional
    public CourseStudioDtos.CourseVersionResponse updateDraftVersion(
            UUID versionId,
            CourseStudioDtos.UpdateCourseVersionRequest request,
            UUID adminUserId,
            String ipAddress) {
        CourseStudioDtos.CourseVersionResponse existing = getVersion(versionId);
        StudioValidationSupport.requireDraftVersion(existing);
        String reviewStatus = request.reviewStatus() == null || request.reviewStatus().isBlank()
                ? null
                : StudioValidationSupport.normalizeReviewStatus(request.reviewStatus(), existing.reviewStatus());
        CourseStudioDtos.CourseVersionResponse updated = courseRepository.updateDraftVersion(
                versionId,
                request.title(),
                request.description(),
                reviewStatus);

        auditService.recordEvent(
                adminUserId,
                AuditAction.COURSE_VERSION_UPDATED,
                "COURSE_VERSION",
                versionId.toString(),
                Map.of("versionNumber", updated.versionNumber()),
                ipAddress);
        return updated;
    }

    @Transactional
    public CourseStudioDtos.CourseVersionResponse publishVersion(
            UUID versionId,
            UUID adminUserId,
            String ipAddress) {
        return publishVersionWithReviewChapters(versionId, adminUserId, ipAddress, null);
    }

    @Transactional
    public CourseStudioDtos.CourseVersionResponse publishVersionWithReviewChapters(
            UUID versionId,
            UUID adminUserId,
            String ipAddress,
            List<AiCourseStudioDtos.ReviewStudioChapterDto> preloadedReviewChapters) {
        CourseStudioDtos.CourseVersionResponse existing = getVersion(versionId);
        StudioValidationSupport.requireDraftVersion(existing);
        if ("PENDING_REVIEW".equals(existing.reviewStatus()) || "REJECTED".equals(existing.reviewStatus())) {
            throw new InvalidOperationException("Course version must be APPROVED before publishing.");
        }
        // Fail fast before triggering PostgreSQL P0001 on unresolved AI proposals or missing dual-gate items
        List<CourseStudioDtos.AiJobResponse> aiJobs = assessmentRepository.listAiJobsByVersion(versionId);
        java.util.Set<String> unresolvedProposalStatuses = java.util.Set.of(
                "PENDING", "FACULTY_ACCEPTED", "FACULTY_EDITED", "FACULTY_REJECTED");
        boolean hasUnresolvedProposals = aiJobs.stream()
                .flatMap(j -> j.proposals().stream())
                .anyMatch(p -> unresolvedProposalStatuses.contains(p.reviewStatus()));
        if (hasUnresolvedProposals) {
            throw new InvalidOperationException(
                    "All AI-generated and Faculty-staged proposals must be finally resolved by an Admin before publication.");
        }

        if (aiStudioRepository != null || preloadedReviewChapters != null) {
            List<AiCourseStudioDtos.ReviewStudioChapterDto> reviewChapters = preloadedReviewChapters != null
                    ? preloadedReviewChapters
                    : aiStudioRepository.loadReviewChapters(versionId);
            if (reviewChapters.isEmpty()) {
                throw new InvalidOperationException("Course version requires at least one chapter before publishing.");
            }
            for (AiCourseStudioDtos.ReviewStudioChapterDto rch : reviewChapters) {
                if (!"APPROVED".equals(rch.reviewStatus())) {
                    throw new InvalidOperationException(
                            "Chapter " + rch.chapterOrder() + " must be APPROVED before publishing.");
                }
                if (rch.lessons().stream().anyMatch(l -> !"APPROVED".equals(l.reviewStatus()))) {
                    throw new InvalidOperationException(
                            "All lessons in Chapter " + rch.chapterOrder() + " must be APPROVED before publishing.");
                }
                List<AiCourseStudioDtos.ReviewStudioAssessmentDto> requiredQuizzes = rch.assessments().stream()
                        .filter(a -> "QUIZ".equals(a.assessmentType()) && a.isRequired() && a.isActive())
                        .toList();
                List<AiCourseStudioDtos.ReviewStudioAssessmentDto> requiredCoding = rch.assessments().stream()
                        .filter(a -> "CODING".equals(a.assessmentType()) && a.isRequired() && a.isActive())
                        .toList();
                if (requiredQuizzes.isEmpty() || requiredCoding.isEmpty()) {
                    throw new InvalidOperationException(
                            "Chapter " + rch.chapterOrder() + " requires both an active required QUIZ and CODING assessment.");
                }
                for (AiCourseStudioDtos.ReviewStudioAssessmentDto a : rch.assessments()) {
                    if (a.isRequired() && a.isActive() && !"APPROVED".equals(a.reviewStatus())) {
                        throw new InvalidOperationException(
                                "All required assessments in Chapter " + rch.chapterOrder() + " must be APPROVED before publishing.");
                    }
                    if ("QUIZ".equals(a.assessmentType()) && a.isRequired() && a.isActive()) {
                        boolean hasValidQuestion = a.questions().stream()
                                .anyMatch(q -> q.isActive() && q.options().stream().anyMatch(o -> o.isActive() && o.isCorrect()));
                        if (!hasValidQuestion) {
                            throw new InvalidOperationException(
                                    "Required quiz in chapter " + rch.chapterOrder() + " lacks an active question with a correct option.");
                        }
                    }
                    if ("CODING".equals(a.assessmentType()) && a.isRequired() && a.isActive()) {
                        AiCourseStudioDtos.ReviewStudioCodingProblemDto cp = a.codingProblem();
                        if (cp == null || (cp.publicTestCases().isEmpty() && cp.hiddenTestCases().isEmpty())) {
                            throw new InvalidOperationException(
                                    "Required coding assessment in chapter " + rch.chapterOrder() + " lacks test cases.");
                        }
                        boolean stale = repairRepository != null
                                && "VALID".equals(cp.validationStatus())
                                && !repairRepository.isLatestValidationCurrent(cp.id());
                        new CodingAssessmentQualityService().assertCanApproveOrPublish(cp, stale);
                    }
                }
            }
        } else {
            List<CourseStudioDtos.ChapterResponse> chapters = curriculumRepository.listChapters(versionId);
            if (chapters.isEmpty()) {
                throw new InvalidOperationException("Course version requires at least one chapter before publishing.");
            }
            for (CourseStudioDtos.ChapterResponse chapter : chapters) {
                List<CourseStudioDtos.AssessmentResponse> assessments = assessmentRepository.listAssessmentsByChapter(chapter.id());
                List<CourseStudioDtos.AssessmentResponse> requiredQuizzes = assessments.stream()
                        .filter(a -> "QUIZ".equals(a.assessmentType()) && a.isRequired() && a.isActive())
                        .toList();
                List<CourseStudioDtos.AssessmentResponse> requiredCoding = assessments.stream()
                        .filter(a -> "CODING".equals(a.assessmentType()) && a.isRequired() && a.isActive())
                        .toList();
                if (requiredQuizzes.isEmpty() || requiredCoding.isEmpty()) {
                    throw new InvalidOperationException(
                            "Chapter " + chapter.chapterOrder() + " requires both an active required QUIZ and CODING assessment.");
                }
                for (CourseStudioDtos.AssessmentResponse quiz : requiredQuizzes) {
                    boolean hasValidQuestion = quiz.questions().stream()
                            .anyMatch(q -> q.isActive() && q.options().stream().anyMatch(o -> o.isActive() && o.isCorrect()));
                    if (!hasValidQuestion) {
                        throw new InvalidOperationException(
                                "Required quiz in chapter " + chapter.chapterOrder() + " lacks an active question with a correct option.");
                    }
                }
                for (CourseStudioDtos.AssessmentResponse coding : requiredCoding) {
                    if (coding.codingProblem() == null || coding.codingProblem().testCases().isEmpty()) {
                        throw new InvalidOperationException(
                                "Required coding assessment in chapter " + chapter.chapterOrder() + " lacks test cases.");
                    }
                }
            }
        }

        CourseStudioDtos.CourseVersionResponse published = courseRepository.publishVersion(versionId, adminUserId);
        auditService.recordEvent(
                adminUserId,
                AuditAction.COURSE_VERSION_PUBLISHED,
                "COURSE_VERSION",
                versionId.toString(),
                Map.of("courseId", published.courseId().toString(), "versionNumber", published.versionNumber()),
                ipAddress);
        return published;
    }

    @Transactional
    public CourseStudioDtos.CourseVersionResponse archiveVersion(
            UUID versionId,
            UUID adminUserId,
            String ipAddress) {
        CourseStudioDtos.CourseVersionResponse existing = getVersion(versionId);
        if (!"PUBLISHED".equals(existing.status())) {
            throw new InvalidOperationException("Only PUBLISHED course versions can be archived.");
        }
        CourseStudioDtos.CourseVersionResponse archived = courseRepository.archiveVersion(versionId, adminUserId);
        auditService.recordEvent(
                adminUserId,
                AuditAction.COURSE_VERSION_ARCHIVED,
                "COURSE_VERSION",
                versionId.toString(),
                Map.of("courseId", archived.courseId().toString(), "versionNumber", archived.versionNumber()),
                ipAddress);
        return archived;
    }

    @Transactional(readOnly = true)
    public CourseStudioDtos.CourseVersionPreviewResponse getVersionPreview(UUID versionId) {
        CourseStudioDtos.CourseVersionResponse version = getVersion(versionId);
        CourseStudioDtos.CourseSummaryResponse course = requireCourse(version.courseId());
        List<CourseStudioDtos.ChapterPreviewResponse> chapterPreviews = new ArrayList<>();
        for (CourseStudioDtos.ChapterResponse chapter : curriculumRepository.listChapters(versionId)) {
            List<CourseStudioDtos.LessonPreviewResponse> lessons = curriculumRepository.listLessons(chapter.id())
                    .stream()
                    .map(lesson -> new CourseStudioDtos.LessonPreviewResponse(
                            lesson,
                            curriculumRepository.listMaterials(lesson.id())))
                    .toList();
            List<CourseStudioDtos.AssessmentResponse> assessments = assessmentRepository.listAssessmentsByChapter(chapter.id());
            chapterPreviews.add(new CourseStudioDtos.ChapterPreviewResponse(chapter, lessons, assessments));
        }
        return new CourseStudioDtos.CourseVersionPreviewResponse(course, version, chapterPreviews);
    }

    private CourseStudioDtos.CourseSummaryResponse requireCourse(UUID courseId) {
        return courseRepository.findCourseById(courseId)
                .orElseThrow(() -> new ResourceNotFoundException("Course not found."));
    }
}
