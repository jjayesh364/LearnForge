package com.assessment.platform.service;

import com.assessment.platform.audit.AuditAction;
import com.assessment.platform.audit.AuditService;
import com.assessment.platform.dto.ControlPlaneDtos;
import com.assessment.platform.dto.CourseStudioDtos;
import com.assessment.platform.exception.InvalidOperationException;
import com.assessment.platform.exception.ResourceNotFoundException;
import com.assessment.platform.repository.AdminCourseJdbcRepository;
import com.assessment.platform.repository.AdminCurriculumJdbcRepository;
import com.assessment.platform.repository.AdminOfferingAndGroupJdbcRepository;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class AdminOfferingService {

    private final AdminOfferingAndGroupJdbcRepository offeringRepository;
    private final AdminCourseJdbcRepository courseRepository;
    private final AdminCurriculumJdbcRepository curriculumRepository;
    private final AuditService auditService;

    public AdminOfferingService(
            AdminOfferingAndGroupJdbcRepository offeringRepository,
            AdminCourseJdbcRepository courseRepository,
            AdminCurriculumJdbcRepository curriculumRepository,
            AuditService auditService) {
        this.offeringRepository = offeringRepository;
        this.courseRepository = courseRepository;
        this.curriculumRepository = curriculumRepository;
        this.auditService = auditService;
    }

    @Transactional(readOnly = true)
    public List<ControlPlaneDtos.OfferingResponse> listOfferings() {
        return offeringRepository.listAllOfferings();
    }

    @Transactional(readOnly = true)
    public ControlPlaneDtos.OfferingResponse getOffering(UUID offeringId) {
        return offeringRepository.findOfferingById(offeringId)
                .orElseThrow(() -> new ResourceNotFoundException("Course offering not found."));
    }

    @Transactional
    public ControlPlaneDtos.OfferingResponse createOffering(
            ControlPlaneDtos.CreateOfferingRequest request,
            UUID adminUserId,
            String ipAddress) {
        CourseStudioDtos.CourseVersionResponse version = courseRepository
                .findVersionById(request.courseVersionId())
                .orElseThrow(() -> new ResourceNotFoundException("Course version not found."));
        CourseStudioDtos.CourseSummaryResponse course = courseRepository
                .findCourseById(version.courseId())
                .orElseThrow(() -> new ResourceNotFoundException("Course not found."));
        if (!"ACTIVE".equals(course.status()) || !"PUBLISHED".equals(version.status())) {
            throw new InvalidOperationException("Offerings require an ACTIVE master course and PUBLISHED course version.");
        }
        if (request.facultyUserId() != null && !courseRepository.verifyFacultyUserExists(request.facultyUserId())) {
            throw new InvalidOperationException("Assigned faculty user must be ACTIVE with FACULTY role.");
        }

        ControlPlaneDtos.OfferingResponse created = offeringRepository.insertAdminOffering(
                course.id(),
                version.id(),
                request.title(),
                request.academicTerm(),
                adminUserId,
                request.facultyUserId());

        auditService.recordEvent(
                adminUserId,
                AuditAction.COURSE_OFFERING_CREATED,
                "COURSE_OFFERING",
                created.id().toString(),
                Map.of("courseId", course.id().toString(), "courseVersionId", version.id().toString()),
                ipAddress);
        return created;
    }

    @Transactional
    public ControlPlaneDtos.OfferingResponse updateOffering(
            UUID offeringId,
            ControlPlaneDtos.UpdateOfferingRequest request,
            UUID adminUserId,
            String ipAddress) {
        getOffering(offeringId);
        if (!"ACTIVE".equals(request.status()) && !"ARCHIVED".equals(request.status())) {
            throw new InvalidOperationException("Offering status must be ACTIVE or ARCHIVED.");
        }
        ControlPlaneDtos.OfferingResponse updated = offeringRepository.updateOfferingMetadata(
                offeringId, request.title(), request.academicTerm(), request.status());

        auditService.recordEvent(
                adminUserId,
                AuditAction.COURSE_OFFERING_UPDATED,
                "COURSE_OFFERING",
                offeringId.toString(),
                Map.of("status", request.status()),
                ipAddress);
        return updated;
    }

    @Transactional(readOnly = true)
    public List<ControlPlaneDtos.OfferingVersionHistoryResponse> listOfferingVersions(UUID offeringId) {
        getOffering(offeringId);
        return offeringRepository.listOfferingVersions(offeringId);
    }

    @Transactional
    public ControlPlaneDtos.OfferingVersionHistoryResponse upgradeOfferingVersion(
            UUID offeringId,
            ControlPlaneDtos.UpgradeOfferingVersionRequest request,
            UUID adminUserId,
            String ipAddress) {
        ControlPlaneDtos.OfferingResponse offering = getOffering(offeringId);
        if (!"ACTIVE".equals(offering.status())) {
            throw new InvalidOperationException("Only ACTIVE offerings can be upgraded.");
        }
        CourseStudioDtos.CourseVersionResponse targetVersion = courseRepository
                .findVersionById(request.targetCourseVersionId())
                .orElseThrow(() -> new ResourceNotFoundException("Target course version not found."));
        if (!offering.courseId().equals(targetVersion.courseId()) || !"PUBLISHED".equals(targetVersion.status())) {
            throw new InvalidOperationException("Target version must be a PUBLISHED version of the same master course.");
        }
        if (offering.currentCourseVersionId().equals(targetVersion.id())) {
            throw new InvalidOperationException("Offering is already on the target course version.");
        }

        ControlPlaneDtos.OfferingVersionHistoryResponse upgraded = offeringRepository.upgradeOfferingVersion(
                offeringId,
                offering.courseId(),
                offering.currentOfferingVersionId(),
                targetVersion.id(),
                adminUserId);

        auditService.recordEvent(
                adminUserId,
                AuditAction.COURSE_OFFERING_UPGRADED,
                "COURSE_OFFERING",
                offeringId.toString(),
                Map.of("toCourseVersionId", targetVersion.id().toString(), "assignmentSequence", upgraded.assignmentSequence()),
                ipAddress);
        return upgraded;
    }

    @Transactional(readOnly = true)
    public List<ControlPlaneDtos.OfferingFacultyAssignmentResponse> listOfferingFaculty(UUID offeringId) {
        getOffering(offeringId);
        return enrichFacultyAssignments(offeringRepository.listOfferingFaculty(offeringId));
    }

    @Transactional
    public ControlPlaneDtos.OfferingFacultyAssignmentResponse assignFaculty(
            UUID offeringId,
            ControlPlaneDtos.AssignOfferingFacultyRequest request,
            UUID adminUserId,
            String ipAddress) {
        getOffering(offeringId);
        if (!courseRepository.verifyFacultyUserExists(request.facultyUserId())) {
            throw new InvalidOperationException("Target user must be an ACTIVE faculty account.");
        }
        if (!"PRIMARY_INSTRUCTOR".equals(request.assignmentRole())
                && !"CO_INSTRUCTOR".equals(request.assignmentRole())) {
            throw new InvalidOperationException("Assignment role must be PRIMARY_INSTRUCTOR or CO_INSTRUCTOR.");
        }
        ControlPlaneDtos.OfferingFacultyAssignmentResponse assigned = offeringRepository.assignFaculty(
                offeringId, request.facultyUserId(), request.assignmentRole(), adminUserId);

        auditService.recordEvent(
                adminUserId,
                AuditAction.OFFERING_FACULTY_ASSIGNED,
                "COURSE_OFFERING_FACULTY",
                assigned.id().toString(),
                Map.of("offeringId", offeringId.toString(), "facultyUserId", request.facultyUserId().toString()),
                ipAddress);
        return enrichFacultyAssignments(List.of(assigned)).get(0);
    }

    private List<ControlPlaneDtos.OfferingFacultyAssignmentResponse> enrichFacultyAssignments(
            List<ControlPlaneDtos.OfferingFacultyAssignmentResponse> rows) {
        if (rows.isEmpty()) {
            return rows;
        }
        Map<UUID, AdminOfferingAndGroupJdbcRepository.FacultyProfile> profiles =
                offeringRepository.findFacultyProfilesByUserIds(
                        rows.stream().map(ControlPlaneDtos.OfferingFacultyAssignmentResponse::facultyUserId).toList());
        return rows.stream()
                .map(r -> {
                    AdminOfferingAndGroupJdbcRepository.FacultyProfile p = profiles.get(r.facultyUserId());
                    return p == null ? r : r.withFacultyInfo(p.facultyIdentifier(), p.name());
                })
                .toList();
    }

    @Transactional
    public void removeFaculty(
            UUID offeringId,
            UUID facultyUserId,
            UUID adminUserId,
            String ipAddress) {
        getOffering(offeringId);
        int removed = offeringRepository.removeOfferingFaculty(offeringId, facultyUserId);
        if (removed == 0) {
            throw new ResourceNotFoundException("Active faculty assignment not found on this offering.");
        }
        auditService.recordEvent(
                adminUserId,
                AuditAction.OFFERING_FACULTY_REMOVED,
                "COURSE_OFFERING",
                offeringId.toString(),
                Map.of("facultyUserId", facultyUserId.toString()),
                ipAddress);
    }

    @Transactional(readOnly = true)
    public List<ControlPlaneDtos.DeadlineResponse> listDeadlines(UUID offeringId) {
        getOffering(offeringId);
        return offeringRepository.listDeadlinesByOffering(offeringId);
    }

    @Transactional
    public ControlPlaneDtos.DeadlineResponse upsertDeadline(
            UUID offeringId,
            ControlPlaneDtos.UpsertDeadlineRequest request,
            UUID adminUserId,
            String ipAddress) {
        ControlPlaneDtos.OfferingResponse offering = getOffering(offeringId);
        CourseStudioDtos.ChapterResponse chapter = curriculumRepository.findChapterById(request.chapterId())
                .orElseThrow(() -> new ResourceNotFoundException("Chapter not found."));
        if (!offering.currentCourseVersionId().equals(chapter.courseVersionId())) {
            throw new InvalidOperationException("Chapter does not belong to the offering's active course version.");
        }

        ControlPlaneDtos.DeadlineResponse saved = offeringRepository.upsertDeadline(
                offeringId,
                offering.currentOfferingVersionId(),
                offering.currentCourseVersionId(),
                chapter.id(),
                request.dueAt(),
                request.blockAfterDeadline(),
                adminUserId,
                request.changeReason());

        auditService.recordEvent(
                adminUserId,
                AuditAction.CHAPTER_DEADLINE_UPSERTED,
                "CHAPTER_DEADLINE",
                saved.id().toString(),
                Map.of("offeringId", offeringId.toString(), "chapterId", chapter.id().toString()),
                ipAddress);
        return saved;
    }

    @Transactional(readOnly = true)
    public List<ControlPlaneDtos.DeadlineHistoryResponse> listDeadlineHistory(UUID offeringId, UUID chapterId) {
        getOffering(offeringId);
        return offeringRepository.listDeadlineHistory(offeringId, chapterId);
    }
}
