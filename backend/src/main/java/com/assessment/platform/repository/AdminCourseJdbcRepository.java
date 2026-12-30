package com.assessment.platform.repository;

import com.assessment.platform.dto.CourseStudioDtos;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class AdminCourseJdbcRepository {

    private static final String COURSE_SUMMARY_SELECT = """
            SELECT c.id, c.code, c.title, c.description, c.owner_admin_user_id,
                   c.creation_source, c.status, c.created_at, c.updated_at,
                   (SELECT COUNT(*) FROM public.course_versions cv WHERE cv.course_id = c.id) AS version_count,
                   lv.version_number AS latest_version_number,
                   lv.status AS latest_version_status
            FROM public.courses c
            LEFT JOIN LATERAL (
                SELECT cv2.version_number, cv2.status
                FROM public.course_versions cv2
                WHERE cv2.course_id = c.id
                ORDER BY cv2.version_number DESC
                LIMIT 1
            ) lv ON TRUE
            """;

    private final JdbcTemplate jdbcTemplate;

    public AdminCourseJdbcRepository(@Qualifier("jdbcTemplate") JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    public List<CourseStudioDtos.CourseSummaryResponse> listCourses(String statusFilter, String search) {
        StringBuilder sql = new StringBuilder(COURSE_SUMMARY_SELECT).append(" WHERE 1=1 ");
        java.util.List<Object> params = new java.util.ArrayList<>();
        if (statusFilter != null && !statusFilter.isBlank()) {
            sql.append(" AND c.status = ? ");
            params.add(statusFilter.trim().toUpperCase());
        }
        if (search != null && !search.isBlank()) {
            String pattern = "%" + search.trim().toLowerCase() + "%";
            sql.append(" AND (LOWER(c.code) LIKE ? OR LOWER(c.title) LIKE ?) ");
            params.add(pattern);
            params.add(pattern);
        }
        sql.append(" ORDER BY c.updated_at DESC, c.code ASC ");
        return jdbcTemplate.query(sql.toString(), (rs, i) -> JdbcRowMappers.mapCourseSummary(rs), params.toArray());
    }

    public Optional<CourseStudioDtos.CourseSummaryResponse> findCourseById(UUID courseId) {
        List<CourseStudioDtos.CourseSummaryResponse> rows = jdbcTemplate.query(
                COURSE_SUMMARY_SELECT + " WHERE c.id = ?",
                (rs, i) -> JdbcRowMappers.mapCourseSummary(rs),
                courseId);
        return rows.stream().findFirst();
    }

    public CourseStudioDtos.CourseSummaryResponse insertCourse(
            UUID courseId,
            String code,
            String title,
            String description,
            UUID ownerAdminUserId,
            String creationSource) {
        jdbcTemplate.update("""
                INSERT INTO public.courses (
                    id, code, title, description, owner_admin_user_id, creation_source, status, created_at, updated_at
                ) VALUES (?, ?, ?, ?, ?, ?, 'ACTIVE', NOW(), NOW())
                """,
                courseId, code, title, description, ownerAdminUserId, creationSource);
        return findCourseById(courseId).orElseThrow();
    }

    public Optional<CourseStudioDtos.CourseSummaryResponse> updateCourse(UUID courseId, String title, String description) {
        int updated = jdbcTemplate.update("""
                UPDATE public.courses
                SET title = ?, description = ?, updated_at = NOW()
                WHERE id = ? AND status = 'ACTIVE'
                """,
                title, description, courseId);
        if (updated == 0) {
            return Optional.empty();
        }
        return findCourseById(courseId);
    }

    public int archiveCourse(UUID courseId) {
        return jdbcTemplate.update("""
                UPDATE public.courses
                SET status = 'ARCHIVED', updated_at = NOW()
                WHERE id = ? AND status = 'ACTIVE'
                """,
                courseId);
    }

    public List<CourseStudioDtos.CourseVersionResponse> listVersions(UUID courseId) {
        return jdbcTemplate.query("""
                SELECT id, course_id, version_number, title, description, creation_source,
                       review_status, status, created_by_user_id, published_by_admin_user_id,
                       published_at, archived_by_admin_user_id, archived_at, created_at, updated_at
                FROM public.course_versions
                WHERE course_id = ?
                ORDER BY version_number DESC
                """,
                (rs, i) -> JdbcRowMappers.mapCourseVersion(rs),
                courseId);
    }

    public Optional<CourseStudioDtos.CourseVersionResponse> findVersionById(UUID versionId) {
        List<CourseStudioDtos.CourseVersionResponse> rows = jdbcTemplate.query("""
                SELECT id, course_id, version_number, title, description, creation_source,
                       review_status, status, created_by_user_id, published_by_admin_user_id,
                       published_at, archived_by_admin_user_id, archived_at, created_at, updated_at
                FROM public.course_versions
                WHERE id = ?
                """,
                (rs, i) -> JdbcRowMappers.mapCourseVersion(rs),
                versionId);
        return rows.stream().findFirst();
    }

    public int nextVersionNumber(UUID courseId) {
        Integer next = jdbcTemplate.queryForObject(
                "SELECT COALESCE(MAX(version_number), 0) + 1 FROM public.course_versions WHERE course_id = ?",
                Integer.class,
                courseId);
        return next == null ? 1 : next;
    }

    public CourseStudioDtos.CourseVersionResponse insertVersion(
            UUID versionId,
            UUID courseId,
            int versionNumber,
            String title,
            String description,
            String creationSource,
            String reviewStatus,
            UUID createdByUserId) {
        jdbcTemplate.update("""
                INSERT INTO public.course_versions (
                    id, course_id, version_number, title, description, creation_source,
                    review_status, status, created_by_user_id, created_at, updated_at
                ) VALUES (?, ?, ?, ?, ?, ?, ?, 'DRAFT', ?, NOW(), NOW())
                """,
                versionId, courseId, versionNumber, title, description, creationSource, reviewStatus, createdByUserId);
        return findVersionById(versionId).orElseThrow();
    }

    public CourseStudioDtos.CourseVersionResponse updateDraftVersion(
            UUID versionId,
            String title,
            String description,
            String reviewStatus) {
        jdbcTemplate.update("""
                UPDATE public.course_versions
                SET title = ?, description = ?, review_status = COALESCE(CAST(? AS VARCHAR), review_status), updated_at = NOW()
                WHERE id = ?
                """,
                title, description, reviewStatus, versionId);
        return findVersionById(versionId).orElseThrow();
    }

    public CourseStudioDtos.CourseVersionResponse publishVersion(UUID versionId, UUID adminUserId) {
        jdbcTemplate.update("""
                UPDATE public.course_versions
                SET status = 'PUBLISHED',
                    published_by_admin_user_id = ?,
                    published_at = NOW(),
                    updated_at = NOW()
                WHERE id = ?
                """,
                adminUserId, versionId);
        return findVersionById(versionId).orElseThrow();
    }

    public CourseStudioDtos.CourseVersionResponse archiveVersion(UUID versionId, UUID adminUserId) {
        jdbcTemplate.update("""
                UPDATE public.course_versions
                SET status = 'ARCHIVED',
                    archived_by_admin_user_id = ?,
                    archived_at = NOW(),
                    updated_at = NOW()
                WHERE id = ?
                """,
                adminUserId, versionId);
        return findVersionById(versionId).orElseThrow();
    }

    public boolean verifyFacultyUserExists(UUID userId) {
        Integer count = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM public.users WHERE id = ? AND role = 'FACULTY' AND status = 'ACTIVE'",
                Integer.class,
                userId);
        return count != null && count > 0;
    }

    public List<CourseStudioDtos.EditPermissionResponse> listEditPermissions(UUID courseId) {
        return jdbcTemplate.query("""
                SELECT id, course_id, course_version_id, faculty_user_id, granted_by_admin_user_id, status,
                       granted_at, expires_at, revoked_at, revoked_by_admin_user_id, notes
                FROM public.course_edit_permissions
                WHERE course_id = ?
                ORDER BY granted_at DESC
                """,
                (rs, i) -> JdbcRowMappers.mapEditPermission(rs),
                courseId);
    }

    public java.util.Map<UUID, AdminOfferingAndGroupJdbcRepository.FacultyProfile> findFacultyProfilesByUserIds(
            java.util.Collection<UUID> userIds) {
        return AdminOfferingAndGroupJdbcRepository.findFacultyProfilesByUserIds(jdbcTemplate, userIds);
    }

    public Optional<CourseStudioDtos.EditPermissionResponse> findEditPermissionById(UUID permissionId) {
        List<CourseStudioDtos.EditPermissionResponse> rows = jdbcTemplate.query("""
                SELECT id, course_id, course_version_id, faculty_user_id, granted_by_admin_user_id, status,
                       granted_at, expires_at, revoked_at, revoked_by_admin_user_id, notes
                FROM public.course_edit_permissions
                WHERE id = ?
                """,
                (rs, i) -> JdbcRowMappers.mapEditPermission(rs),
                permissionId);
        return rows.stream().findFirst();
    }

    public CourseStudioDtos.EditPermissionResponse grantEditPermission(
            UUID courseId,
            UUID courseVersionId,
            UUID facultyUserId,
            UUID adminUserId,
            Instant expiresAt,
            String notes) {
        // Supersede any existing ACTIVE row with matching (course_id, faculty_user_id, course_version_id) scope.
        jdbcTemplate.update("""
                UPDATE public.course_edit_permissions
                SET status = 'REVOKED',
                    revoked_at = NOW(),
                    revoked_by_admin_user_id = ?
                WHERE course_id = ?
                  AND faculty_user_id = ?
                  AND course_version_id IS NOT DISTINCT FROM ?
                  AND status = 'ACTIVE'
                """,
                adminUserId, courseId, facultyUserId, courseVersionId);

        UUID id = UUID.randomUUID();
        jdbcTemplate.update("""
                INSERT INTO public.course_edit_permissions (
                    id, course_id, course_version_id, faculty_user_id, granted_by_admin_user_id,
                    status, granted_at, expires_at, notes
                ) VALUES (?, ?, ?, ?, ?, 'ACTIVE', NOW(), ?, ?)
                """,
                id, courseId, courseVersionId, facultyUserId, adminUserId, JdbcRowMappers.toTimestamp(expiresAt), notes);
        return findEditPermissionById(id).orElseThrow();
    }

    public Optional<CourseStudioDtos.EditPermissionResponse> revokeEditPermission(
            UUID courseId,
            UUID permissionId,
            UUID adminUserId,
            String notes) {
        int updated = jdbcTemplate.update("""
                UPDATE public.course_edit_permissions
                SET status = 'REVOKED',
                    revoked_at = NOW(),
                    revoked_by_admin_user_id = ?,
                    notes = COALESCE(CAST(? AS VARCHAR), notes)
                WHERE id = ? AND course_id = ? AND status = 'ACTIVE'
                """,
                adminUserId, notes, permissionId, courseId);
        if (updated == 0) {
            return Optional.empty();
        }
        return findEditPermissionById(permissionId);
    }
}
