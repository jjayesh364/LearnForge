package com.assessment.platform.service;

import com.assessment.platform.audit.AuditAction;
import com.assessment.platform.audit.AuditService;
import com.assessment.platform.dto.CourseStudioDtos;
import com.assessment.platform.exception.ResourceNotFoundException;
import com.assessment.platform.repository.AdminCourseJdbcRepository;
import com.assessment.platform.repository.AdminCurriculumJdbcRepository;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class AdminLessonService {

    private final AdminCourseJdbcRepository courseRepository;
    private final AdminCurriculumJdbcRepository curriculumRepository;
    private final AuditService auditService;

    public AdminLessonService(
            AdminCourseJdbcRepository courseRepository,
            AdminCurriculumJdbcRepository curriculumRepository,
            AuditService auditService) {
        this.courseRepository = courseRepository;
        this.curriculumRepository = curriculumRepository;
        this.auditService = auditService;
    }

    @Transactional(readOnly = true)
    public List<CourseStudioDtos.LessonResponse> listLessons(UUID chapterId) {
        requireChapter(chapterId);
        return curriculumRepository.listLessons(chapterId);
    }

    @Transactional
    public CourseStudioDtos.LessonResponse createLesson(
            UUID chapterId,
            CourseStudioDtos.CreateLessonRequest request,
            UUID adminUserId,
            String ipAddress) {
        CourseStudioDtos.ChapterResponse chapter = requireChapter(chapterId);
        StudioValidationSupport.requireDraftVersion(requireVersion(chapter.courseVersionId()));
        int order = request.lessonOrder() != null
                ? request.lessonOrder()
                : curriculumRepository.nextLessonOrder(chapterId);
        CourseStudioDtos.LessonResponse created = curriculumRepository.insertLesson(
                UUID.randomUUID(), chapterId, order, request.title(), request.contentMarkdown());

        auditService.recordEvent(
                adminUserId,
                AuditAction.CURRICULUM_UPDATED,
                "LESSON",
                created.id().toString(),
                Map.of("operation", "CREATE", "chapterId", chapterId.toString()),
                ipAddress);
        return created;
    }

    @Transactional
    public CourseStudioDtos.LessonResponse updateLesson(
            UUID lessonId,
            CourseStudioDtos.UpdateLessonRequest request,
            UUID adminUserId,
            String ipAddress) {
        CourseStudioDtos.LessonResponse existing = curriculumRepository.findLessonById(lessonId)
                .orElseThrow(() -> new ResourceNotFoundException("Lesson not found."));
        CourseStudioDtos.ChapterResponse chapter = requireChapter(existing.chapterId());
        StudioValidationSupport.requireDraftVersion(requireVersion(chapter.courseVersionId()));
        CourseStudioDtos.LessonResponse updated = curriculumRepository.updateLesson(
                lessonId, request.title(), request.contentMarkdown());

        auditService.recordEvent(
                adminUserId,
                AuditAction.CURRICULUM_UPDATED,
                "LESSON",
                lessonId.toString(),
                Map.of("operation", "UPDATE"),
                ipAddress);
        return updated;
    }

    @Transactional
    public void deleteLesson(UUID lessonId, UUID adminUserId, String ipAddress) {
        CourseStudioDtos.LessonResponse existing = curriculumRepository.findLessonById(lessonId)
                .orElseThrow(() -> new ResourceNotFoundException("Lesson not found."));
        CourseStudioDtos.ChapterResponse chapter = requireChapter(existing.chapterId());
        StudioValidationSupport.requireDraftVersion(requireVersion(chapter.courseVersionId()));
        curriculumRepository.deleteLesson(lessonId);

        auditService.recordEvent(
                adminUserId,
                AuditAction.CURRICULUM_UPDATED,
                "LESSON",
                lessonId.toString(),
                Map.of("operation", "DELETE"),
                ipAddress);
    }

    @Transactional
    public List<CourseStudioDtos.LessonResponse> reorderLessons(
            UUID chapterId,
            CourseStudioDtos.ReorderRequest request,
            UUID adminUserId,
            String ipAddress) {
        CourseStudioDtos.ChapterResponse chapter = requireChapter(chapterId);
        StudioValidationSupport.requireDraftVersion(requireVersion(chapter.courseVersionId()));
        List<UUID> existingIds = curriculumRepository.listLessons(chapterId).stream()
                .map(CourseStudioDtos.LessonResponse::id)
                .toList();
        StudioValidationSupport.validateReorderIds(existingIds, request.orderedIds(), "lesson");
        curriculumRepository.reorderLessons(chapterId, request.orderedIds());

        auditService.recordEvent(
                adminUserId,
                AuditAction.CURRICULUM_UPDATED,
                "CHAPTER",
                chapterId.toString(),
                Map.of("operation", "REORDER_LESSONS"),
                ipAddress);
        return curriculumRepository.listLessons(chapterId);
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
