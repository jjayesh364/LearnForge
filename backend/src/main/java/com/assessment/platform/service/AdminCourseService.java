package com.assessment.platform.service;

import com.assessment.platform.audit.AuditAction;
import com.assessment.platform.audit.AuditService;
import com.assessment.platform.dto.CourseStudioDtos;
import com.assessment.platform.exception.InvalidOperationException;
import com.assessment.platform.exception.ResourceNotFoundException;
import com.assessment.platform.repository.AdminCourseJdbcRepository;
import com.assessment.platform.repository.AdminOfferingAndGroupJdbcRepository;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class AdminCourseService {

    private final AdminCourseJdbcRepository courseRepository;
    private final AuditService auditService;

    public AdminCourseService(AdminCourseJdbcRepository courseRepository, AuditService auditService) {
        this.courseRepository = courseRepository;
        this.auditService = auditService;
    }

    @Transactional(readOnly = true)
    public List<CourseStudioDtos.CourseSummaryResponse> listCourses(String status, String search) {
        return courseRepository.listCourses(status, search);
    }

    @Transactional(readOnly = true)
    public CourseStudioDtos.CourseSummaryResponse getCourse(UUID courseId) {
        return courseRepository.findCourseById(courseId)
                .orElseThrow(() -> new ResourceNotFoundException("Course not found."));
    }

    @Transactional
    public CourseStudioDtos.CourseSummaryResponse createCourse(
            CourseStudioDtos.CreateCourseRequest request,
            UUID adminUserId,
            String ipAddress) {
        String source = StudioValidationSupport.normalizeCreationSource(request.creationSource());
        UUID courseId = UUID.randomUUID();
        CourseStudioDtos.CourseSummaryResponse created = courseRepository.insertCourse(
                courseId,
                request.code(),
                request.title(),
                request.description(),
                adminUserId,
                source);

        auditService.recordEvent(
                adminUserId,
                AuditAction.COURSE_CREATED,
                "COURSE",
                courseId.toString(),
                Map.of("code", created.code(), "creationSource", source),
                ipAddress);
        return created;
    }

    @Transactional
    public CourseStudioDtos.CourseSummaryResponse updateCourse(
            UUID courseId,
            CourseStudioDtos.UpdateCourseRequest request,
            UUID adminUserId,
            String ipAddress) {
        CourseStudioDtos.CourseSummaryResponse existing = getCourse(courseId);
        if (!"ACTIVE".equals(existing.status())) {
            throw new InvalidOperationException("Archived courses cannot be edited.");
        }
        CourseStudioDtos.CourseSummaryResponse updated = courseRepository
                .updateCourse(courseId, request.title(), request.description())
                .orElseThrow(() -> new InvalidOperationException("Course could not be updated."));

        auditService.recordEvent(
                adminUserId,
                AuditAction.COURSE_UPDATED,
                "COURSE",
                courseId.toString(),
                Map.of("code", updated.code()),
                ipAddress);
        return updated;
    }

    @Transactional
    public CourseStudioDtos.CourseSummaryResponse archiveCourse(
            UUID courseId,
            UUID adminUserId,
            String ipAddress) {
        CourseStudioDtos.CourseSummaryResponse existing = getCourse(courseId);
        if (!"ACTIVE".equals(existing.status())) {
            throw new InvalidOperationException("Course is already archived.");
        }
        courseRepository.archiveCourse(courseId);
        CourseStudioDtos.CourseSummaryResponse archived = getCourse(courseId);
        auditService.recordEvent(
                adminUserId,
                AuditAction.COURSE_ARCHIVED,
                "COURSE",
                courseId.toString(),
                Map.of("code", archived.code()),
                ipAddress);
        return archived;
    }

    @Transactional(readOnly = true)
    public List<CourseStudioDtos.EditPermissionResponse> listEditPermissions(UUID courseId) {
        getCourse(courseId);
        return enrichEditPermissionsWithFacultyInfo(courseRepository.listEditPermissions(courseId));
    }

    @Transactional
    public CourseStudioDtos.EditPermissionResponse grantEditPermission(
            UUID courseId,
            CourseStudioDtos.GrantEditPermissionRequest request,
            UUID adminUserId,
            String ipAddress) {
        CourseStudioDtos.CourseSummaryResponse course = getCourse(courseId);
        if (!"ACTIVE".equals(course.status())) {
            throw new InvalidOperationException("Cannot grant edit permission on an archived course.");
        }
        if (!courseRepository.verifyFacultyUserExists(request.facultyUserId())) {
            throw new InvalidOperationException("Target user must be an ACTIVE faculty member.");
        }
        if (request.expiresAt() != null && !request.expiresAt().isAfter(Instant.now())) {
            throw new InvalidOperationException("Permission expiry timestamp must be in the future.");
        }
        if (request.courseVersionId() != null) {
            CourseStudioDtos.CourseVersionResponse targetVersion = courseRepository
                    .findVersionById(request.courseVersionId())
                    .orElseThrow(() -> new ResourceNotFoundException("Target course version not found."));
            if (!courseId.equals(targetVersion.courseId())) {
                throw new InvalidOperationException("Target courseVersionId does not belong to the specified course.");
            }
        }
        CourseStudioDtos.EditPermissionResponse granted = courseRepository.grantEditPermission(
                courseId,
                request.courseVersionId(),
                request.facultyUserId(),
                adminUserId,
                request.expiresAt(),
                request.notes());

        Map<String, Object> details = new LinkedHashMap<>();
        details.put("facultyUserId", request.facultyUserId().toString());
        if (request.courseVersionId() != null) {
            details.put("courseVersionId", request.courseVersionId().toString());
        }
        if (request.expiresAt() != null) {
            details.put("expiresAt", request.expiresAt().toString());
        }
        auditService.recordEvent(
                adminUserId,
                AuditAction.COURSE_EDIT_PERMISSION_GRANTED,
                "COURSE_EDIT_PERMISSION",
                granted.id().toString(),
                details,
                ipAddress);
        return enrichEditPermissionsWithFacultyInfo(List.of(granted)).get(0);
    }

    @Transactional
    public CourseStudioDtos.EditPermissionResponse revokeEditPermission(
            UUID courseId,
            UUID permissionId,
            CourseStudioDtos.RevokeEditPermissionRequest request,
            UUID adminUserId,
            String ipAddress) {
        getCourse(courseId);
        String notes = request == null ? null : request.notes();
        CourseStudioDtos.EditPermissionResponse revoked = courseRepository
                .revokeEditPermission(courseId, permissionId, adminUserId, notes)
                .orElseThrow(() -> new ResourceNotFoundException("Active course edit permission not found."));

        auditService.recordEvent(
                adminUserId,
                AuditAction.COURSE_EDIT_PERMISSION_REVOKED,
                "COURSE_EDIT_PERMISSION",
                permissionId.toString(),
                Map.of("courseId", courseId.toString(), "facultyUserId", revoked.facultyUserId().toString()),
                ipAddress);
        return enrichEditPermissionsWithFacultyInfo(List.of(revoked)).get(0);
    }

    private List<CourseStudioDtos.EditPermissionResponse> enrichEditPermissionsWithFacultyInfo(
            List<CourseStudioDtos.EditPermissionResponse> rows) {
        if (rows.isEmpty()) {
            return rows;
        }
        Map<UUID, AdminOfferingAndGroupJdbcRepository.FacultyProfile> profiles =
                courseRepository.findFacultyProfilesByUserIds(
                        rows.stream().map(CourseStudioDtos.EditPermissionResponse::facultyUserId).toList());
        return rows.stream()
                .map(r -> {
                    AdminOfferingAndGroupJdbcRepository.FacultyProfile p = profiles.get(r.facultyUserId());
                    return p == null ? r : r.withFacultyInfo(p.facultyIdentifier(), p.name());
                })
                .toList();
    }
}
