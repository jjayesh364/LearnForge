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
public class AdminChapterService {

    private final AdminCourseJdbcRepository courseRepository;
    private final AdminCurriculumJdbcRepository curriculumRepository;
    private final AuditService auditService;

    public AdminChapterService(
            AdminCourseJdbcRepository courseRepository,
            AdminCurriculumJdbcRepository curriculumRepository,
            AuditService auditService) {
        this.courseRepository = courseRepository;
        this.curriculumRepository = curriculumRepository;
        this.auditService = auditService;
    }

    @Transactional(readOnly = true)
    public List<CourseStudioDtos.ChapterResponse> listChapters(UUID versionId) {
        requireVersion(versionId);
        return curriculumRepository.listChapters(versionId);
    }

    @Transactional
    public CourseStudioDtos.ChapterResponse createChapter(
            UUID versionId,
            CourseStudioDtos.CreateChapterRequest request,
            UUID adminUserId,
            String ipAddress) {
        StudioValidationSupport.requireDraftVersion(requireVersion(versionId));
        int order = request.chapterOrder() != null
                ? request.chapterOrder()
                : curriculumRepository.nextChapterOrder(versionId);
        UUID lineageId = request.lineageId() != null ? request.lineageId() : UUID.randomUUID();
        CourseStudioDtos.ChapterResponse created = curriculumRepository.insertChapter(
                UUID.randomUUID(), versionId, lineageId, order, request.title(), request.summary());

        auditService.recordEvent(
                adminUserId,
                AuditAction.CURRICULUM_UPDATED,
                "CHAPTER",
                created.id().toString(),
                Map.of("operation", "CREATE", "courseVersionId", versionId.toString()),
                ipAddress);
        return created;
    }

    @Transactional
    public CourseStudioDtos.ChapterResponse updateChapter(
            UUID chapterId,
            CourseStudioDtos.UpdateChapterRequest request,
            UUID adminUserId,
            String ipAddress) {
        CourseStudioDtos.ChapterResponse existing = curriculumRepository.findChapterById(chapterId)
                .orElseThrow(() -> new ResourceNotFoundException("Chapter not found."));
        StudioValidationSupport.requireDraftVersion(requireVersion(existing.courseVersionId()));
        CourseStudioDtos.ChapterResponse updated = curriculumRepository.updateChapter(
                chapterId, request.title(), request.summary());

        auditService.recordEvent(
                adminUserId,
                AuditAction.CURRICULUM_UPDATED,
                "CHAPTER",
                chapterId.toString(),
                Map.of("operation", "UPDATE"),
                ipAddress);
        return updated;
    }

    @Transactional
    public void deleteChapter(UUID chapterId, UUID adminUserId, String ipAddress) {
        CourseStudioDtos.ChapterResponse existing = curriculumRepository.findChapterById(chapterId)
                .orElseThrow(() -> new ResourceNotFoundException("Chapter not found."));
        StudioValidationSupport.requireDraftVersion(requireVersion(existing.courseVersionId()));
        curriculumRepository.deleteChapter(chapterId);

        auditService.recordEvent(
                adminUserId,
                AuditAction.CURRICULUM_UPDATED,
                "CHAPTER",
                chapterId.toString(),
                Map.of("operation", "DELETE"),
                ipAddress);
    }

    @Transactional
    public List<CourseStudioDtos.ChapterResponse> reorderChapters(
            UUID versionId,
            CourseStudioDtos.ReorderRequest request,
            UUID adminUserId,
            String ipAddress) {
        StudioValidationSupport.requireDraftVersion(requireVersion(versionId));
        List<UUID> existingIds = curriculumRepository.listChapters(versionId).stream()
                .map(CourseStudioDtos.ChapterResponse::id)
                .toList();
        StudioValidationSupport.validateReorderIds(existingIds, request.orderedIds(), "chapter");
        curriculumRepository.reorderChapters(versionId, request.orderedIds());

        auditService.recordEvent(
                adminUserId,
                AuditAction.CURRICULUM_UPDATED,
                "COURSE_VERSION",
                versionId.toString(),
                Map.of("operation", "REORDER_CHAPTERS"),
                ipAddress);
        return curriculumRepository.listChapters(versionId);
    }

    private CourseStudioDtos.CourseVersionResponse requireVersion(UUID versionId) {
        return courseRepository.findVersionById(versionId)
                .orElseThrow(() -> new ResourceNotFoundException("Course version not found."));
    }
}
