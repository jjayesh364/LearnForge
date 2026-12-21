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
public class AdminLearningMaterialService {

    private final AdminCourseJdbcRepository courseRepository;
    private final AdminCurriculumJdbcRepository curriculumRepository;
    private final AuditService auditService;

    public AdminLearningMaterialService(
            AdminCourseJdbcRepository courseRepository,
            AdminCurriculumJdbcRepository curriculumRepository,
            AuditService auditService) {
        this.courseRepository = courseRepository;
        this.curriculumRepository = curriculumRepository;
        this.auditService = auditService;
    }

    @Transactional(readOnly = true)
    public List<CourseStudioDtos.MaterialResponse> listMaterials(UUID lessonId) {
        requireLesson(lessonId);
        return curriculumRepository.listMaterials(lessonId);
    }

    @Transactional
    public CourseStudioDtos.MaterialResponse createMaterial(
            UUID lessonId,
            CourseStudioDtos.CreateMaterialRequest request,
            UUID adminUserId,
            String ipAddress) {
        CourseStudioDtos.LessonResponse lesson = requireLesson(lessonId);
        requireDraftVersionForLesson(lesson);
        StudioValidationSupport.validateMaterial(request.materialType(), request.contentUrl(), request.contentText());
        int order = request.materialOrder() != null
                ? request.materialOrder()
                : curriculumRepository.nextMaterialOrder(lessonId);
        CourseStudioDtos.MaterialResponse created = curriculumRepository.insertMaterial(
                UUID.randomUUID(),
                lessonId,
                order,
                request.materialType(),
                request.title(),
                request.contentUrl(),
                request.contentText());

        auditService.recordEvent(
                adminUserId,
                AuditAction.CURRICULUM_UPDATED,
                "LEARNING_MATERIAL",
                created.id().toString(),
                Map.of("operation", "CREATE", "materialType", request.materialType()),
                ipAddress);
        return created;
    }

    @Transactional
    public CourseStudioDtos.MaterialResponse updateMaterial(
            UUID materialId,
            CourseStudioDtos.UpdateMaterialRequest request,
            UUID adminUserId,
            String ipAddress) {
        CourseStudioDtos.MaterialResponse existing = curriculumRepository.findMaterialById(materialId)
                .orElseThrow(() -> new ResourceNotFoundException("Learning material not found."));
        requireDraftVersionForLesson(requireLesson(existing.lessonId()));
        StudioValidationSupport.validateMaterial(request.materialType(), request.contentUrl(), request.contentText());
        CourseStudioDtos.MaterialResponse updated = curriculumRepository.updateMaterial(
                materialId,
                request.materialType(),
                request.title(),
                request.contentUrl(),
                request.contentText());

        auditService.recordEvent(
                adminUserId,
                AuditAction.CURRICULUM_UPDATED,
                "LEARNING_MATERIAL",
                materialId.toString(),
                Map.of("operation", "UPDATE"),
                ipAddress);
        return updated;
    }

    @Transactional
    public void deleteMaterial(UUID materialId, UUID adminUserId, String ipAddress) {
        CourseStudioDtos.MaterialResponse existing = curriculumRepository.findMaterialById(materialId)
                .orElseThrow(() -> new ResourceNotFoundException("Learning material not found."));
        requireDraftVersionForLesson(requireLesson(existing.lessonId()));
        curriculumRepository.deleteMaterial(materialId);

        auditService.recordEvent(
                adminUserId,
                AuditAction.CURRICULUM_UPDATED,
                "LEARNING_MATERIAL",
                materialId.toString(),
                Map.of("operation", "DELETE"),
                ipAddress);
    }

    private CourseStudioDtos.LessonResponse requireLesson(UUID lessonId) {
        return curriculumRepository.findLessonById(lessonId)
                .orElseThrow(() -> new ResourceNotFoundException("Lesson not found."));
    }

    private void requireDraftVersionForLesson(CourseStudioDtos.LessonResponse lesson) {
        CourseStudioDtos.ChapterResponse chapter = curriculumRepository.findChapterById(lesson.chapterId())
                .orElseThrow(() -> new ResourceNotFoundException("Chapter not found."));
        CourseStudioDtos.CourseVersionResponse version = courseRepository.findVersionById(chapter.courseVersionId())
                .orElseThrow(() -> new ResourceNotFoundException("Course version not found."));
        StudioValidationSupport.requireDraftVersion(version);
    }
}
