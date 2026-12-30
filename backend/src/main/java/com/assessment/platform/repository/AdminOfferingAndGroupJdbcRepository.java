package com.assessment.platform.repository;

import com.assessment.platform.dto.ControlPlaneDtos;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class AdminOfferingAndGroupJdbcRepository {

    private static final String OFFERING_SELECT = """
            SELECT co.id, co.course_id, c.code AS course_code, c.title AS course_title,
                   co.current_offering_version_id, cov.course_version_id AS current_course_version_id,
                   cv.version_number AS current_version_number, co.title, co.academic_term,
                   co.created_by_user_id, co.created_by_role, co.status, co.created_at, co.updated_at
            FROM public.course_offerings co
            JOIN public.courses c ON c.id = co.course_id
            JOIN public.course_offering_versions cov ON cov.id = co.current_offering_version_id
            JOIN public.course_versions cv ON cv.id = cov.course_version_id
            """;

    private static final String ENROLLMENT_SELECT = """
            SELECT e.id, e.offering_id, e.course_id, e.student_user_id, e.status,
                   e.enrolled_at, e.ended_at, e.ended_reason,
                   EXISTS (
                       SELECT 1 FROM public.course_offering_enrollment_sources es
                       WHERE es.enrollment_id = e.id AND es.source_type = 'DIRECT' AND es.is_active = TRUE
                   ) AS has_direct_source,
                   (
                       SELECT COUNT(*) FROM public.course_offering_enrollment_sources es
                       WHERE es.enrollment_id = e.id AND es.source_type = 'GROUP' AND es.is_active = TRUE
                   ) AS active_group_source_count
            FROM public.course_offering_enrollments e
            """;

    private final JdbcTemplate jdbcTemplate;

    public AdminOfferingAndGroupJdbcRepository(@Qualifier("jdbcTemplate") JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    public List<ControlPlaneDtos.OfferingResponse> listAllOfferings() {
        return jdbcTemplate.query(
                OFFERING_SELECT + " ORDER BY co.created_at DESC",
                (rs, i) -> JdbcRowMappers.mapOffering(rs));
    }

    public Optional<ControlPlaneDtos.OfferingResponse> findOfferingById(UUID offeringId) {
        List<ControlPlaneDtos.OfferingResponse> rows = jdbcTemplate.query(
                OFFERING_SELECT + " WHERE co.id = ?",
                (rs, i) -> JdbcRowMappers.mapOffering(rs),
                offeringId);
        return rows.stream().findFirst();
    }

    public ControlPlaneDtos.OfferingResponse insertAdminOffering(
            UUID courseId,
            UUID courseVersionId,
            String title,
            String academicTerm,
            UUID adminUserId,
            UUID optionalFacultyUserId) {
        UUID offeringId = UUID.randomUUID();
        UUID covId = UUID.randomUUID();

        jdbcTemplate.update("""
                INSERT INTO public.course_offerings (
                    id, course_id, current_offering_version_id, title, academic_term,
                    created_by_user_id, created_by_role, status, created_at, updated_at
                ) VALUES (?, ?, ?, ?, ?, ?, 'ADMIN', 'ACTIVE', NOW(), NOW())
                """,
                offeringId, courseId, covId, title, academicTerm, adminUserId);

        jdbcTemplate.update("""
                INSERT INTO public.course_offering_versions (
                    id, offering_id, course_id, course_version_id, assignment_sequence,
                    status, assigned_by_user_id, assigned_at
                ) VALUES (?, ?, ?, ?, 1, 'ACTIVE', ?, NOW())
                """,
                covId, offeringId, courseId, courseVersionId, adminUserId);

        if (optionalFacultyUserId != null) {
            assignFaculty(offeringId, optionalFacultyUserId, "PRIMARY_INSTRUCTOR", adminUserId);
        }

        return findOfferingById(offeringId).orElseThrow();
    }

    public ControlPlaneDtos.OfferingResponse updateOfferingMetadata(
            UUID offeringId,
            String title,
            String academicTerm,
            String status) {
        jdbcTemplate.update("""
                UPDATE public.course_offerings
                SET title = ?, academic_term = ?, status = ?, updated_at = NOW()
                WHERE id = ?
                """,
                title, academicTerm, status, offeringId);
        return findOfferingById(offeringId).orElseThrow();
    }

    public List<ControlPlaneDtos.OfferingVersionHistoryResponse> listOfferingVersions(UUID offeringId) {
        return jdbcTemplate.query("""
                SELECT cov.id, cov.offering_id, cov.course_id, cov.course_version_id,
                       cv.version_number, cv.title AS version_title, cov.assignment_sequence,
                       cov.status, cov.assigned_by_user_id, cov.assigned_at, cov.superseded_at
                FROM public.course_offering_versions cov
                JOIN public.course_versions cv ON cv.id = cov.course_version_id
                WHERE cov.offering_id = ?
                ORDER BY cov.assignment_sequence DESC
                """,
                (rs, i) -> JdbcRowMappers.mapOfferingVersion(rs),
                offeringId);
    }

    public ControlPlaneDtos.OfferingVersionHistoryResponse upgradeOfferingVersion(
            UUID offeringId,
            UUID courseId,
            UUID currentCovId,
            UUID targetCourseVersionId,
            UUID adminUserId) {
        jdbcTemplate.queryForObject(
                "SELECT id FROM public.course_offerings WHERE id = ? FOR UPDATE",
                UUID.class,
                offeringId);

        Integer nextSeq = jdbcTemplate.queryForObject(
                "SELECT COALESCE(MAX(assignment_sequence), 0) + 1 FROM public.course_offering_versions WHERE offering_id = ?",
                Integer.class,
                offeringId);
        int seq = nextSeq == null ? 1 : nextSeq;
        UUID newCovId = UUID.randomUUID();

        jdbcTemplate.update("""
                UPDATE public.course_offering_versions
                SET status = 'SUPERSEDED', superseded_at = NOW()
                WHERE id = ? AND status = 'ACTIVE'
                """,
                currentCovId);

        jdbcTemplate.update("""
                INSERT INTO public.course_offering_versions (
                    id, offering_id, course_id, course_version_id, assignment_sequence,
                    status, assigned_by_user_id, assigned_at
                ) VALUES (?, ?, ?, ?, ?, 'ACTIVE', ?, NOW())
                """,
                newCovId, offeringId, courseId, targetCourseVersionId, seq, adminUserId);

        jdbcTemplate.update("""
                UPDATE public.course_offerings
                SET current_offering_version_id = ?, updated_at = NOW()
                WHERE id = ?
                """,
                newCovId, offeringId);

        return listOfferingVersions(offeringId).stream()
                .filter(v -> v.id().equals(newCovId))
                .findFirst()
                .orElseThrow();
    }

    public List<ControlPlaneDtos.OfferingFacultyAssignmentResponse> listOfferingFaculty(UUID offeringId) {
        return jdbcTemplate.query("""
                SELECT id, offering_id, faculty_user_id, assignment_role, assignment_source,
                       status, assigned_by_user_id, created_at, removed_at
                FROM public.course_offering_faculty
                WHERE offering_id = ?
                ORDER BY created_at ASC
                """,
                (rs, i) -> JdbcRowMappers.mapOfferingFaculty(rs),
                offeringId);
    }

    public ControlPlaneDtos.OfferingFacultyAssignmentResponse assignFaculty(
            UUID offeringId,
            UUID facultyUserId,
            String assignmentRole,
            UUID adminUserId) {
        UUID id = UUID.randomUUID();
        jdbcTemplate.update("""
                INSERT INTO public.course_offering_faculty (
                    id, offering_id, faculty_user_id, assignment_role, assignment_source,
                    status, assigned_by_user_id, created_at
                ) VALUES (?, ?, ?, ?, 'ADMIN_ASSIGNED', 'ACTIVE', ?, NOW())
                """,
                id, offeringId, facultyUserId, assignmentRole, adminUserId);
        return listOfferingFaculty(offeringId).stream()
                .filter(a -> a.id().equals(id))
                .findFirst()
                .orElseThrow();
    }

    public int removeOfferingFaculty(UUID offeringId, UUID facultyUserId) {
        return jdbcTemplate.update("""
                UPDATE public.course_offering_faculty
                SET status = 'REMOVED', removed_at = NOW()
                WHERE offering_id = ? AND faculty_user_id = ? AND status = 'ACTIVE'
                """,
                offeringId, facultyUserId);
    }

    public List<ControlPlaneDtos.StudentGroupResponse> listGroups() {
        return jdbcTemplate.query("""
                SELECT sg.id, sg.code, sg.name, sg.academic_term, sg.status,
                       sg.created_by_user_id, sg.created_at, sg.updated_at,
                       (SELECT COUNT(*) FROM public.student_group_members sgm
                        WHERE sgm.group_id = sg.id AND sgm.status = 'ACTIVE') AS active_member_count
                FROM public.student_groups sg
                ORDER BY sg.created_at DESC
                """,
                (rs, i) -> JdbcRowMappers.mapGroup(rs));
    }

    public Optional<ControlPlaneDtos.StudentGroupResponse> findGroupById(UUID groupId) {
        List<ControlPlaneDtos.StudentGroupResponse> rows = jdbcTemplate.query("""
                SELECT sg.id, sg.code, sg.name, sg.academic_term, sg.status,
                       sg.created_by_user_id, sg.created_at, sg.updated_at,
                       (SELECT COUNT(*) FROM public.student_group_members sgm
                        WHERE sgm.group_id = sg.id AND sgm.status = 'ACTIVE') AS active_member_count
                FROM public.student_groups sg
                WHERE sg.id = ?
                """,
                (rs, i) -> JdbcRowMappers.mapGroup(rs),
                groupId);
        return rows.stream().findFirst();
    }

    public ControlPlaneDtos.StudentGroupResponse insertGroup(
            String code,
            String name,
            String academicTerm,
            UUID adminUserId) {
        UUID id = UUID.randomUUID();
        jdbcTemplate.update("""
                INSERT INTO public.student_groups (
                    id, code, name, academic_term, status, created_by_user_id, created_at, updated_at
                ) VALUES (?, ?, ?, ?, 'ACTIVE', ?, NOW(), NOW())
                """,
                id, code, name, academicTerm, adminUserId);
        return findGroupById(id).orElseThrow();
    }

    public ControlPlaneDtos.StudentGroupResponse updateGroup(
            UUID groupId,
            String name,
            String academicTerm,
            String status) {
        jdbcTemplate.update("""
                UPDATE public.student_groups
                SET name = ?, academic_term = ?, status = ?, updated_at = NOW()
                WHERE id = ?
                """,
                name, academicTerm, status, groupId);
        return findGroupById(groupId).orElseThrow();
    }

    public boolean verifyActiveStudentExists(UUID userId) {
        Integer cnt = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM public.users WHERE id = ? AND role = 'STUDENT' AND status = 'ACTIVE'",
                Integer.class,
                userId);
        return cnt != null && cnt > 0;
    }

    public List<ControlPlaneDtos.StudentGroupMemberResponse> listGroupMembers(UUID groupId) {
        return jdbcTemplate.query("""
                SELECT id, group_id, student_user_id, status, added_by_user_id, added_at, removed_at
                FROM public.student_group_members
                WHERE group_id = ?
                ORDER BY added_at DESC
                """,
                (rs, i) -> JdbcRowMappers.mapGroupMember(rs),
                groupId);
    }

    public ControlPlaneDtos.StudentGroupMemberResponse addStudentToGroupAndSync(
            UUID groupId,
            UUID studentUserId,
            UUID adminUserId) {
        UUID memberId = UUID.randomUUID();
        jdbcTemplate.update("""
                INSERT INTO public.student_group_members (
                    id, group_id, student_user_id, status, added_by_user_id, added_at
                ) VALUES (?, ?, ?, 'ACTIVE', ?, NOW())
                """,
                memberId, groupId, studentUserId, adminUserId);

        List<OfferingCoursePair> mappedOfferings = jdbcTemplate.query("""
                SELECT co.id AS offering_id, co.course_id
                FROM public.course_offering_group_mappings cogm
                JOIN public.course_offerings co ON co.id = cogm.offering_id
                WHERE cogm.group_id = ? AND cogm.status = 'ACTIVE' AND co.status = 'ACTIVE'
                """,
                (rs, i) -> new OfferingCoursePair(
                        rs.getObject("offering_id", UUID.class),
                        rs.getObject("course_id", UUID.class)),
                groupId);

        for (OfferingCoursePair pair : mappedOfferings) {
            upsertEnrollmentWithSource(pair.offeringId(), pair.courseId(), studentUserId, "GROUP", groupId, adminUserId);
        }

        return listGroupMembers(groupId).stream()
                .filter(m -> m.id().equals(memberId))
                .findFirst()
                .orElseThrow();
    }

    public int removeStudentFromGroupAndSync(UUID groupId, UUID studentUserId) {
        int removed = jdbcTemplate.update("""
                UPDATE public.student_group_members
                SET status = 'REMOVED', removed_at = NOW()
                WHERE group_id = ? AND student_user_id = ? AND status = 'ACTIVE'
                """,
                groupId, studentUserId);
        if (removed == 0) {
            return 0;
        }

        List<UUID> affectedEnrollments = jdbcTemplate.queryForList("""
                SELECT e.id
                FROM public.course_offering_enrollments e
                JOIN public.course_offering_enrollment_sources es ON es.enrollment_id = e.id
                WHERE e.student_user_id = ? AND e.status = 'ACTIVE'
                  AND es.source_type = 'GROUP' AND es.group_id = ? AND es.is_active = TRUE
                """,
                UUID.class,
                studentUserId, groupId);

        for (UUID enrollmentId : affectedEnrollments) {
            jdbcTemplate.update("""
                    UPDATE public.course_offering_enrollment_sources
                    SET is_active = FALSE, removed_at = NOW()
                    WHERE enrollment_id = ? AND source_type = 'GROUP' AND group_id = ? AND is_active = TRUE
                    """,
                    enrollmentId, groupId);
            dropEnrollmentIfNoActiveSources(enrollmentId, "REMOVED_FROM_GROUP");
        }
        return removed;
    }

    public List<ControlPlaneDtos.OfferingGroupMappingResponse> listOfferingGroupMappings(UUID offeringId) {
        return jdbcTemplate.query("""
                SELECT cogm.id, cogm.offering_id, cogm.group_id, sg.code AS group_code, sg.name AS group_name,
                       cogm.status, cogm.mapped_by_user_id, cogm.mapped_at, cogm.unmapped_at
                FROM public.course_offering_group_mappings cogm
                JOIN public.student_groups sg ON sg.id = cogm.group_id
                WHERE cogm.offering_id = ?
                ORDER BY cogm.mapped_at DESC
                """,
                (rs, i) -> JdbcRowMappers.mapGroupMapping(rs),
                offeringId);
    }

    public ControlPlaneDtos.OfferingGroupMappingResponse mapGroupToOfferingAndSync(
            UUID offeringId,
            UUID courseId,
            UUID groupId,
            UUID actorUserId) {
        UUID mappingId = UUID.randomUUID();
        jdbcTemplate.update("""
                INSERT INTO public.course_offering_group_mappings (
                    id, offering_id, group_id, status, mapped_by_user_id, mapped_at
                ) VALUES (?, ?, ?, 'ACTIVE', ?, NOW())
                """,
                mappingId, offeringId, groupId, actorUserId);

        List<UUID> activeStudents = jdbcTemplate.queryForList("""
                SELECT student_user_id
                FROM public.student_group_members
                WHERE group_id = ? AND status = 'ACTIVE'
                """,
                UUID.class,
                groupId);

        for (UUID studentId : activeStudents) {
            upsertEnrollmentWithSource(offeringId, courseId, studentId, "GROUP", groupId, actorUserId);
        }

        return listOfferingGroupMappings(offeringId).stream()
                .filter(m -> m.id().equals(mappingId))
                .findFirst()
                .orElseThrow();
    }

    public int unmapGroupFromOfferingAndSync(UUID offeringId, UUID groupId) {
        int updated = jdbcTemplate.update("""
                UPDATE public.course_offering_group_mappings
                SET status = 'UNMAPPED', unmapped_at = NOW()
                WHERE offering_id = ? AND group_id = ? AND status = 'ACTIVE'
                """,
                offeringId, groupId);
        if (updated == 0) {
            return 0;
        }

        List<UUID> affectedEnrollments = jdbcTemplate.queryForList("""
                SELECT e.id
                FROM public.course_offering_enrollments e
                JOIN public.course_offering_enrollment_sources es ON es.enrollment_id = e.id
                WHERE e.offering_id = ? AND e.status = 'ACTIVE'
                  AND es.source_type = 'GROUP' AND es.group_id = ? AND es.is_active = TRUE
                """,
                UUID.class,
                offeringId, groupId);

        for (UUID enrollmentId : affectedEnrollments) {
            jdbcTemplate.update("""
                    UPDATE public.course_offering_enrollment_sources
                    SET is_active = FALSE, removed_at = NOW()
                    WHERE enrollment_id = ? AND source_type = 'GROUP' AND group_id = ? AND is_active = TRUE
                    """,
                    enrollmentId, groupId);
            dropEnrollmentIfNoActiveSources(enrollmentId, "GROUP_UNMAPPED");
        }
        return updated;
    }

    public List<ControlPlaneDtos.EnrollmentResponse> listEnrollmentsByOffering(UUID offeringId) {
        return jdbcTemplate.query(
                ENROLLMENT_SELECT + " WHERE e.offering_id = ? ORDER BY e.enrolled_at DESC",
                (rs, i) -> JdbcRowMappers.mapEnrollment(rs),
                offeringId);
    }

    public List<ControlPlaneDtos.EnrollmentResponse> listEnrollmentsByStudent(UUID studentUserId) {
        return jdbcTemplate.query(
                ENROLLMENT_SELECT + " WHERE e.student_user_id = ? ORDER BY e.enrolled_at DESC",
                (rs, i) -> JdbcRowMappers.mapEnrollment(rs),
                studentUserId);
    }

    public Optional<ControlPlaneDtos.EnrollmentResponse> findEnrollmentById(UUID enrollmentId) {
        List<ControlPlaneDtos.EnrollmentResponse> rows = jdbcTemplate.query(
                ENROLLMENT_SELECT + " WHERE e.id = ?",
                (rs, i) -> JdbcRowMappers.mapEnrollment(rs),
                enrollmentId);
        return rows.stream().findFirst();
    }

    public ControlPlaneDtos.EnrollmentResponse upsertEnrollmentWithSource(
            UUID offeringId,
            UUID courseId,
            UUID studentUserId,
            String sourceType,
            UUID groupId,
            UUID actorUserId) {
        List<UUID> existingActive = jdbcTemplate.queryForList("""
                SELECT id FROM public.course_offering_enrollments
                WHERE offering_id = ? AND student_user_id = ? AND status = 'ACTIVE'
                """,
                UUID.class,
                offeringId, studentUserId);

        UUID enrollmentId;
        if (existingActive.isEmpty()) {
            enrollmentId = UUID.randomUUID();
            jdbcTemplate.update("""
                    INSERT INTO public.course_offering_enrollments (
                        id, offering_id, course_id, student_user_id, status, enrolled_at
                    ) VALUES (?, ?, ?, ?, 'ACTIVE', NOW())
                    """,
                    enrollmentId, offeringId, courseId, studentUserId);
        } else {
            enrollmentId = existingActive.get(0);
        }

        if ("DIRECT".equals(sourceType)) {
            Integer existingDirect = jdbcTemplate.queryForObject("""
                    SELECT COUNT(*) FROM public.course_offering_enrollment_sources
                    WHERE enrollment_id = ? AND source_type = 'DIRECT' AND is_active = TRUE
                    """,
                    Integer.class,
                    enrollmentId);
            if (existingDirect == null || existingDirect == 0) {
                jdbcTemplate.update("""
                        INSERT INTO public.course_offering_enrollment_sources (
                            id, enrollment_id, source_type, group_id, is_active, added_by_user_id, created_at
                        ) VALUES (?, ?, 'DIRECT', NULL, TRUE, ?, NOW())
                        """,
                        UUID.randomUUID(), enrollmentId, actorUserId);
            }
        } else {
            Integer existingGroup = jdbcTemplate.queryForObject("""
                    SELECT COUNT(*) FROM public.course_offering_enrollment_sources
                    WHERE enrollment_id = ? AND source_type = 'GROUP' AND group_id = ? AND is_active = TRUE
                    """,
                    Integer.class,
                    enrollmentId, groupId);
            if (existingGroup == null || existingGroup == 0) {
                jdbcTemplate.update("""
                        INSERT INTO public.course_offering_enrollment_sources (
                            id, enrollment_id, source_type, group_id, is_active, added_by_user_id, created_at
                        ) VALUES (?, ?, 'GROUP', ?, TRUE, ?, NOW())
                        """,
                        UUID.randomUUID(), enrollmentId, groupId, actorUserId);
            }
        }

        return findEnrollmentById(enrollmentId).orElseThrow();
    }

    public Optional<ControlPlaneDtos.EnrollmentResponse> dropEnrollment(UUID enrollmentId, String reason) {
        int updated = jdbcTemplate.update("""
                UPDATE public.course_offering_enrollments
                SET status = 'DROPPED', ended_at = NOW(), ended_reason = ?
                WHERE id = ? AND status = 'ACTIVE'
                """,
                reason, enrollmentId);
        if (updated == 0) {
            return Optional.empty();
        }
        jdbcTemplate.update("""
                UPDATE public.course_offering_enrollment_sources
                SET is_active = FALSE, removed_at = NOW()
                WHERE enrollment_id = ? AND is_active = TRUE
                """,
                enrollmentId);
        return findEnrollmentById(enrollmentId);
    }

    public ControlPlaneDtos.EnrollmentTransferResponse transferEnrollmentCanonicalLockOrder(
            UUID studentUserId,
            UUID fromOfferingId,
            UUID toOfferingId,
            UUID courseId,
            UUID adminUserId,
            String reason) {
        // Canonical Lock Order [1]: course_offering_enrollments FOR UPDATE (sorted deterministically)
        List<UUID> lockedEnrollments = jdbcTemplate.queryForList("""
                SELECT id
                FROM public.course_offering_enrollments
                WHERE student_user_id = ? AND offering_id = ? AND status = 'ACTIVE'
                ORDER BY id
                FOR UPDATE
                """,
                UUID.class,
                studentUserId, fromOfferingId);
        if (lockedEnrollments.isEmpty()) {
            return null;
        }
        UUID fromEnrollmentId = lockedEnrollments.get(0);

        // Canonical Lock Order [2]: execution_jobs ordered by id
        jdbcTemplate.queryForList("""
                SELECT ej.id
                FROM public.execution_jobs ej
                JOIN public.coding_submissions cs ON cs.id = ej.submission_id
                WHERE cs.enrollment_id = ?
                ORDER BY ej.id
                FOR UPDATE OF ej
                """,
                UUID.class,
                fromEnrollmentId);

        // Canonical Lock Order [3]: coding_submissions
        jdbcTemplate.queryForList("""
                SELECT cs.id
                FROM public.coding_submissions cs
                WHERE cs.enrollment_id = ?
                ORDER BY cs.id
                FOR UPDATE
                """,
                UUID.class,
                fromEnrollmentId);

        // Canonical Lock Order [4]: Transition enrollment, insert replacement ACTIVE enrollment & transfer record
        jdbcTemplate.update("""
                UPDATE public.course_offering_enrollments
                SET status = 'TRANSFERRED_OUT', ended_at = NOW(), ended_reason = ?
                WHERE id = ? AND status = 'ACTIVE'
                """,
                reason == null || reason.isBlank() ? "TRANSFERRED" : reason, fromEnrollmentId);

        jdbcTemplate.update("""
                UPDATE public.course_offering_enrollment_sources
                SET is_active = FALSE, removed_at = NOW()
                WHERE enrollment_id = ? AND is_active = TRUE
                """,
                fromEnrollmentId);

        UUID toEnrollmentId = UUID.randomUUID();
        jdbcTemplate.update("""
                INSERT INTO public.course_offering_enrollments (
                    id, offering_id, course_id, student_user_id, status, enrolled_at
                ) VALUES (?, ?, ?, ?, 'ACTIVE', NOW())
                """,
                toEnrollmentId, toOfferingId, courseId, studentUserId);

        jdbcTemplate.update("""
                INSERT INTO public.course_offering_enrollment_sources (
                    id, enrollment_id, source_type, group_id, is_active, added_by_user_id, created_at
                ) VALUES (?, ?, 'DIRECT', NULL, TRUE, ?, NOW())
                """,
                UUID.randomUUID(), toEnrollmentId, adminUserId);

        UUID transferId = UUID.randomUUID();
        jdbcTemplate.update("""
                INSERT INTO public.course_offering_transfers (
                    id, course_id, student_user_id, from_offering_id, to_offering_id,
                    from_enrollment_id, to_enrollment_id, initiated_by_user_id, reason, created_at
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, NOW())
                """,
                transferId, courseId, studentUserId, fromOfferingId, toOfferingId,
                fromEnrollmentId, toEnrollmentId, adminUserId, reason);

        return listTransfersByStudent(studentUserId).stream()
                .filter(t -> t.id().equals(transferId))
                .findFirst()
                .orElseThrow();
    }

    public List<ControlPlaneDtos.EnrollmentTransferResponse> listTransfersByStudent(UUID studentUserId) {
        return jdbcTemplate.query("""
                SELECT id, course_id, student_user_id, from_offering_id, to_offering_id,
                       from_enrollment_id, to_enrollment_id, initiated_by_user_id, reason, created_at
                FROM public.course_offering_transfers
                WHERE student_user_id = ?
                ORDER BY created_at DESC
                """,
                (rs, i) -> JdbcRowMappers.mapTransfer(rs),
                studentUserId);
    }

    public List<ControlPlaneDtos.DeadlineResponse> listDeadlinesByOffering(UUID offeringId) {
        return jdbcTemplate.query("""
                SELECT cd.id, cd.offering_id, cd.offering_version_id, cd.course_version_id, cd.chapter_id,
                       c.chapter_order, c.title AS chapter_title, cd.due_at, cd.block_after_deadline,
                       cd.updated_by_user_id, cd.created_at, cd.updated_at
                FROM public.chapter_deadlines cd
                JOIN public.course_offerings co ON co.current_offering_version_id = cd.offering_version_id
                JOIN public.chapters c ON c.id = cd.chapter_id
                WHERE cd.offering_id = ?
                ORDER BY c.chapter_order ASC
                """,
                (rs, i) -> JdbcRowMappers.mapDeadline(rs),
                offeringId);
    }

    public ControlPlaneDtos.DeadlineResponse upsertDeadline(
            UUID offeringId,
            UUID offeringVersionId,
            UUID courseVersionId,
            UUID chapterId,
            Instant dueAt,
            boolean blockAfterDeadline,
            UUID actorUserId,
            String changeReason) {
        List<ControlPlaneDtos.DeadlineResponse> existing = jdbcTemplate.query("""
                SELECT cd.id, cd.offering_id, cd.offering_version_id, cd.course_version_id, cd.chapter_id,
                       c.chapter_order, c.title AS chapter_title, cd.due_at, cd.block_after_deadline,
                       cd.updated_by_user_id, cd.created_at, cd.updated_at
                FROM public.chapter_deadlines cd
                JOIN public.chapters c ON c.id = cd.chapter_id
                WHERE cd.offering_version_id = ? AND cd.chapter_id = ?
                """,
                (rs, i) -> JdbcRowMappers.mapDeadline(rs),
                offeringVersionId, chapterId);

        Timestamp dueTs = JdbcRowMappers.toTimestamp(dueAt);
        UUID deadlineId;
        Instant prevDueAt = null;
        Boolean prevBlock = null;
        if (existing.isEmpty()) {
            deadlineId = UUID.randomUUID();
            jdbcTemplate.update("""
                    INSERT INTO public.chapter_deadlines (
                        id, offering_id, offering_version_id, course_version_id, chapter_id,
                        due_at, block_after_deadline, updated_by_user_id, created_at, updated_at
                    ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, NOW(), NOW())
                    """,
                    deadlineId, offeringId, offeringVersionId, courseVersionId, chapterId,
                    dueTs, blockAfterDeadline, actorUserId);
        } else {
            ControlPlaneDtos.DeadlineResponse prev = existing.get(0);
            deadlineId = prev.id();
            prevDueAt = prev.dueAt();
            prevBlock = prev.blockAfterDeadline();
            jdbcTemplate.update("""
                    UPDATE public.chapter_deadlines
                    SET due_at = ?, block_after_deadline = ?, updated_by_user_id = ?, updated_at = NOW()
                    WHERE id = ?
                    """,
                    dueTs, blockAfterDeadline, actorUserId, deadlineId);
        }

        jdbcTemplate.update("""
                INSERT INTO public.chapter_deadline_history (
                    id, chapter_deadline_id, previous_due_at, new_due_at,
                    previous_block_after_deadline, new_block_after_deadline,
                    change_reason, changed_by_user_id, changed_at
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, NOW())
                """,
                UUID.randomUUID(), deadlineId, JdbcRowMappers.toTimestamp(prevDueAt), dueTs,
                prevBlock, blockAfterDeadline, changeReason, actorUserId);

        return listDeadlinesByOffering(offeringId).stream()
                .filter(d -> d.id().equals(deadlineId))
                .findFirst()
                .orElseThrow();
    }

    public List<ControlPlaneDtos.DeadlineHistoryResponse> listDeadlineHistory(UUID offeringId, UUID chapterId) {
        return jdbcTemplate.query("""
                SELECT cdh.id, cdh.chapter_deadline_id, cdh.previous_due_at, cdh.new_due_at,
                       cdh.previous_block_after_deadline, cdh.new_block_after_deadline,
                       cdh.change_reason, cdh.changed_by_user_id, cdh.changed_at
                FROM public.chapter_deadline_history cdh
                JOIN public.chapter_deadlines cd ON cd.id = cdh.chapter_deadline_id
                WHERE cd.offering_id = ? AND cd.chapter_id = ?
                ORDER BY cdh.changed_at DESC
                """,
                (rs, i) -> JdbcRowMappers.mapDeadlineHistory(rs),
                offeringId, chapterId);
    }

    public UUID resolveActiveStudentIdByRegistrationNumber(String registrationNumber) {
        return resolveActiveStudentIdByRegistrationNumber(jdbcTemplate, registrationNumber);
    }

    public static UUID resolveActiveStudentIdByRegistrationNumber(
            JdbcTemplate jdbc,
            String registrationNumber) {
        if (registrationNumber == null || registrationNumber.isBlank()) {
            throw new com.assessment.platform.exception.InvalidOperationException(
                    "Student registration number is required.");
        }
        String trimmed = registrationNumber.trim();
        record StudentMatch(UUID id, String role, String status) {
        }
        List<StudentMatch> matches = jdbc.query("""
                SELECT id, role, status
                FROM public.users
                WHERE LOWER(BTRIM(registration_number)) = LOWER(BTRIM(?))
                """,
                (rs, i) -> new StudentMatch(
                        JdbcRowMappers.getUuid(rs, "id"),
                        rs.getString("role"),
                        rs.getString("status")),
                trimmed);
        if (matches.isEmpty()) {
            throw new com.assessment.platform.exception.ResourceNotFoundException(
                    "No student found with registration number \"" + trimmed + "\".");
        }
        if (matches.size() > 1) {
            throw new com.assessment.platform.exception.InvalidOperationException(
                    "Multiple student records match registration number \"" + trimmed
                            + "\". Please contact an administrator.");
        }
        StudentMatch match = matches.get(0);
        if (!"STUDENT".equals(match.role()) || !"ACTIVE".equals(match.status())) {
            throw new com.assessment.platform.exception.InvalidOperationException(
                    "Target account must be an ACTIVE student account.");
        }
        return match.id();
    }

    public java.util.Map<UUID, String> findRegistrationNumbersByUserIds(java.util.Collection<UUID> userIds) {
        return findRegistrationNumbersByUserIds(jdbcTemplate, userIds);
    }

    public static java.util.Map<UUID, String> findRegistrationNumbersByUserIds(
            JdbcTemplate jdbc,
            java.util.Collection<UUID> userIds) {
        if (jdbc == null || userIds == null || userIds.isEmpty()) {
            return java.util.Map.of();
        }
        List<UUID> distinct = userIds.stream().filter(java.util.Objects::nonNull).distinct().toList();
        if (distinct.isEmpty()) {
            return java.util.Map.of();
        }
        String placeholders = String.join(", ", java.util.Collections.nCopies(distinct.size(), "?"));
        java.util.Map<UUID, String> out = new java.util.HashMap<>();
        jdbc.query(
                "SELECT id, registration_number FROM public.users WHERE id IN (" + placeholders + ")",
                (rs, i) -> {
                    UUID id = JdbcRowMappers.getUuid(rs, "id");
                    String reg = rs.getString("registration_number");
                    if (id != null && reg != null && !reg.isBlank()) {
                        out.put(id, reg);
                    }
                    return null;
                },
                distinct.toArray());
        return out;
    }

    public record FacultyProfile(String facultyIdentifier, String name) {
    }

    public java.util.Map<UUID, FacultyProfile> findFacultyProfilesByUserIds(java.util.Collection<UUID> userIds) {
        return findFacultyProfilesByUserIds(jdbcTemplate, userIds);
    }

    public static java.util.Map<UUID, FacultyProfile> findFacultyProfilesByUserIds(
            JdbcTemplate jdbc,
            java.util.Collection<UUID> userIds) {
        if (jdbc == null || userIds == null || userIds.isEmpty()) {
            return java.util.Map.of();
        }
        List<UUID> distinct = userIds.stream().filter(java.util.Objects::nonNull).distinct().toList();
        if (distinct.isEmpty()) {
            return java.util.Map.of();
        }
        String placeholders = String.join(", ", java.util.Collections.nCopies(distinct.size(), "?"));
        java.util.Map<UUID, FacultyProfile> out = new java.util.HashMap<>();
        jdbc.query(
                "SELECT id, faculty_identifier, name FROM public.users WHERE id IN (" + placeholders + ")",
                (rs, i) -> {
                    UUID id = JdbcRowMappers.getUuid(rs, "id");
                    String facId = rs.getString("faculty_identifier");
                    String name = rs.getString("name");
                    if (id != null) {
                        out.put(id, new FacultyProfile(
                                facId != null && !facId.isBlank() ? facId : null,
                                name != null && !name.isBlank() ? name : null));
                    }
                    return null;
                },
                distinct.toArray());
        return out;
    }

    private void dropEnrollmentIfNoActiveSources(UUID enrollmentId, String reason) {
        Integer activeSources = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM public.course_offering_enrollment_sources WHERE enrollment_id = ? AND is_active = TRUE",
                Integer.class,
                enrollmentId);
        if (activeSources == null || activeSources == 0) {
            jdbcTemplate.update("""
                    UPDATE public.course_offering_enrollments
                    SET status = 'DROPPED', ended_at = NOW(), ended_reason = ?
                    WHERE id = ? AND status = 'ACTIVE'
                    """,
                    reason, enrollmentId);
        }
    }

    private record OfferingCoursePair(UUID offeringId, UUID courseId) {
    }
}
