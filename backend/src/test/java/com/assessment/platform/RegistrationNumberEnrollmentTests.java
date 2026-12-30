package com.assessment.platform;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.assessment.platform.audit.AuditService;
import com.assessment.platform.dto.ControlPlaneDtos;
import com.assessment.platform.exception.InvalidOperationException;
import com.assessment.platform.exception.ResourceNotFoundException;
import com.assessment.platform.repository.AdminOfferingAndGroupJdbcRepository;
import com.assessment.platform.repository.FacultyCourseJdbcRepository;
import com.assessment.platform.security.ActorDbContextExecutor;
import com.assessment.platform.security.PlatformUserDetails;
import com.assessment.platform.service.AdminEnrollmentService;
import com.assessment.platform.service.FacultyOfferingService;
import jakarta.servlet.http.HttpSession;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

class RegistrationNumberEnrollmentTests {

    private static JdbcDataSource createDataSource(String dbName) {
        JdbcDataSource ds = new JdbcDataSource();
        ds.setURL("jdbc:h2:mem:" + dbName + ";MODE=PostgreSQL;DB_CLOSE_DELAY=-1");
        ds.setUser("sa");
        ds.setPassword("");
        JdbcTemplate ddl = new JdbcTemplate(ds);
        ddl.execute("""
                CREATE TABLE public.users (
                    id UUID PRIMARY KEY,
                    email VARCHAR(255) NOT NULL,
                    name VARCHAR(255) NOT NULL,
                    role VARCHAR(40) NOT NULL,
                    status VARCHAR(40) NOT NULL,
                    registration_number VARCHAR(64)
                );
                CREATE TABLE public.courses (
                    id UUID PRIMARY KEY,
                    code VARCHAR(40) NOT NULL,
                    title VARCHAR(255) NOT NULL
                );
                CREATE TABLE public.course_versions (
                    id UUID PRIMARY KEY,
                    version_number INT NOT NULL
                );
                CREATE TABLE public.course_offering_versions (
                    id UUID PRIMARY KEY,
                    course_version_id UUID NOT NULL
                );
                CREATE TABLE public.course_offerings (
                    id UUID PRIMARY KEY,
                    course_id UUID NOT NULL,
                    current_offering_version_id UUID,
                    title VARCHAR(255) NOT NULL,
                    academic_term VARCHAR(64),
                    created_by_user_id UUID,
                    created_by_role VARCHAR(40),
                    status VARCHAR(40) NOT NULL,
                    created_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT NOW(),
                    updated_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT NOW()
                );
                CREATE TABLE public.course_offering_enrollments (
                    id UUID PRIMARY KEY,
                    offering_id UUID NOT NULL,
                    course_id UUID NOT NULL,
                    student_user_id UUID NOT NULL,
                    status VARCHAR(40) NOT NULL,
                    enrolled_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT NOW(),
                    ended_at TIMESTAMP WITH TIME ZONE,
                    ended_reason VARCHAR(255)
                );
                CREATE TABLE public.course_offering_enrollment_sources (
                    id UUID PRIMARY KEY,
                    enrollment_id UUID NOT NULL,
                    source_type VARCHAR(40) NOT NULL,
                    group_id UUID,
                    is_active BOOLEAN NOT NULL,
                    added_by_user_id UUID,
                    created_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT NOW(),
                    removed_at TIMESTAMP WITH TIME ZONE
                );
                CREATE TABLE public.course_offering_transfers (
                    id UUID PRIMARY KEY,
                    course_id UUID NOT NULL,
                    student_user_id UUID NOT NULL,
                    from_offering_id UUID NOT NULL,
                    to_offering_id UUID NOT NULL,
                    from_enrollment_id UUID NOT NULL,
                    to_enrollment_id UUID NOT NULL,
                    initiated_by_user_id UUID NOT NULL,
                    reason VARCHAR(500),
                    created_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT NOW()
                );
                """);
        return ds;
    }

    @Test
    void facultyEnrollsAndTransfersByRegistrationNumberAndRejectsInvalidAmbiguousOrInactive() {
        JdbcTemplate jdbc = new JdbcTemplate(createDataSource("reg_enroll_test"));
        UUID courseId = UUID.randomUUID();
        UUID offeringA = UUID.randomUUID();
        UUID offeringB = UUID.randomUUID();
        UUID facultyId = UUID.randomUUID();
        UUID studentId = UUID.randomUUID();
        UUID inactiveStudentId = UUID.randomUUID();
        UUID facultyTargetId = UUID.randomUUID();

        UUID courseVersionId = UUID.randomUUID();
        UUID offeringVersionA = UUID.randomUUID();
        UUID offeringVersionB = UUID.randomUUID();
        jdbc.update("INSERT INTO public.courses (id, code, title) VALUES (?, 'CSC2104', 'OOP')", courseId);
        jdbc.update("INSERT INTO public.course_versions (id, version_number) VALUES (?, 1)", courseVersionId);
        jdbc.update("INSERT INTO public.course_offering_versions (id, course_version_id) VALUES (?, ?)", offeringVersionA, courseVersionId);
        jdbc.update("INSERT INTO public.course_offering_versions (id, course_version_id) VALUES (?, ?)", offeringVersionB, courseVersionId);
        jdbc.update("INSERT INTO public.course_offerings (id, course_id, current_offering_version_id, title, academic_term, created_by_user_id, created_by_role, status) VALUES (?, ?, ?, 'Sec A', '2026', ?, 'FACULTY', 'ACTIVE')", offeringA, courseId, offeringVersionA, facultyId);
        jdbc.update("INSERT INTO public.course_offerings (id, course_id, current_offering_version_id, title, academic_term, created_by_user_id, created_by_role, status) VALUES (?, ?, ?, 'Sec B', '2026', ?, 'FACULTY', 'ACTIVE')", offeringB, courseId, offeringVersionB, facultyId);
        jdbc.update("INSERT INTO public.users (id, email, name, role, status, registration_number) VALUES (?, 's1@univ.edu', 'Student One', 'STUDENT', 'ACTIVE', '2502050107')", studentId);
        jdbc.update("INSERT INTO public.users (id, email, name, role, status, registration_number) VALUES (?, 's2@univ.edu', 'Student Two', 'STUDENT', 'INACTIVE', '2502050999')", inactiveStudentId);
        jdbc.update("INSERT INTO public.users (id, email, name, role, status, registration_number) VALUES (?, 'f1@univ.edu', 'Faculty One', 'FACULTY', 'ACTIVE', 'FAC-001')", facultyTargetId);

        FacultyCourseJdbcRepository facultyRepo = mock(FacultyCourseJdbcRepository.class);
        ActorDbContextExecutor executor = mock(ActorDbContextExecutor.class);
        AuditService auditService = mock(AuditService.class);

        when(executor.inFacultyWriteTx(any(), any(), any())).thenAnswer(inv -> {
            java.util.function.Function<JdbcTemplate, ?> cb = inv.getArgument(2);
            return cb.apply(jdbc);
        });
        when(executor.inFacultyReadTx(any(), any(), any())).thenAnswer(inv -> {
            java.util.function.Function<JdbcTemplate, ?> cb = inv.getArgument(2);
            return cb.apply(jdbc);
        });

        ControlPlaneDtos.OfferingResponse offAResp = new ControlPlaneDtos.OfferingResponse(
                offeringA, courseId, "CSC2104", "OOP", UUID.randomUUID(), UUID.randomUUID(), 1, "v1",
                "Sec A", facultyId, "2026", "ACTIVE", Instant.now(), Instant.now());
        ControlPlaneDtos.OfferingResponse offBResp = new ControlPlaneDtos.OfferingResponse(
                offeringB, courseId, "CSC2104", "OOP", UUID.randomUUID(), UUID.randomUUID(), 1, "v1",
                "Sec B", facultyId, "2026", "ACTIVE", Instant.now(), Instant.now());

        FacultyCourseJdbcRepository realFacultyRepo = new FacultyCourseJdbcRepository();
        when(facultyRepo.findAuthorizedOffering(jdbc, offeringA)).thenReturn(Optional.of(offAResp));
        when(facultyRepo.findAuthorizedOffering(jdbc, offeringB)).thenReturn(Optional.of(offBResp));
        when(facultyRepo.upsertEnrollmentWithSource(any(), any(), any(), any(), any(), any(), any()))
                .thenAnswer(inv -> realFacultyRepo.upsertEnrollmentWithSource(
                        jdbc, inv.getArgument(1), inv.getArgument(2), inv.getArgument(3),
                        "DIRECT", null, facultyId));
        when(facultyRepo.listEnrollments(jdbc, offeringA))
                .thenAnswer(inv -> realFacultyRepo.listEnrollments(jdbc, offeringA));
        when(facultyRepo.initiateJointTransfer(any(), any(), any(), any(), any(), any(), any()))
                .thenAnswer(inv -> realFacultyRepo.initiateJointTransfer(
                        jdbc, inv.getArgument(1), inv.getArgument(2), inv.getArgument(3),
                        inv.getArgument(4), inv.getArgument(5), inv.getArgument(6)));

        FacultyOfferingService service = new FacultyOfferingService(
                new org.springframework.beans.factory.ObjectProvider<>() {
                    @Override
                    public ActorDbContextExecutor getObject(Object... args) { return executor; }
                    @Override
                    public ActorDbContextExecutor getIfAvailable() { return executor; }
                    @Override
                    public ActorDbContextExecutor getIfUnique() { return executor; }
                    @Override
                    public ActorDbContextExecutor getObject() { return executor; }
                },
                facultyRepo,
                auditService);
        service.setAdminJdbcTemplate(jdbc);

        PlatformUserDetails principal = mock(PlatformUserDetails.class);
        when(principal.getUserId()).thenReturn(facultyId);
        HttpSession session = mock(HttpSession.class);

        // 1. Successful direct enrollment by registration number
        ControlPlaneDtos.EnrollmentResponse enrolled = service.enrollStudentDirect(
                principal, session, offeringA,
                new ControlPlaneDtos.DirectEnrollRequest(null, " 2502050107 "), "127.0.0.1");
        assertThat(enrolled.studentUserId()).isEqualTo(studentId);
        assertThat(enrolled.studentRegistrationNumber()).isEqualTo("2502050107");

        // 2. Duplicate direct enrollment remains idempotent (no second active row)
        ControlPlaneDtos.EnrollmentResponse duplicate = service.enrollStudentDirect(
                principal, session, offeringA,
                new ControlPlaneDtos.DirectEnrollRequest(null, "2502050107"), "127.0.0.1");
        assertThat(duplicate.id()).isEqualTo(enrolled.id());
        assertThat(service.listEnrollments(principal, session, offeringA)).hasSize(1);

        // 3. Successful transfer by registration number
        ControlPlaneDtos.EnrollmentTransferResponse transfer = service.transferJointOfferingStudent(
                principal, session,
                new ControlPlaneDtos.TransferEnrollmentRequest(null, "2502050107", offeringA, offeringB, "Section switch"),
                "127.0.0.1");
        assertThat(transfer.studentUserId()).isEqualTo(studentId);
        assertThat(transfer.toOfferingId()).isEqualTo(offeringB);

        // 4. Invalid registration number -> ResourceNotFoundException
        assertThatThrownBy(() -> service.enrollStudentDirect(
                principal, session, offeringA,
                new ControlPlaneDtos.DirectEnrollRequest(null, "9999999999"), "127.0.0.1"))
                .isInstanceOf(ResourceNotFoundException.class)
                .hasMessageContaining("9999999999");

        // 5. Inactive student or non-student -> InvalidOperationException
        assertThatThrownBy(() -> service.enrollStudentDirect(
                principal, session, offeringA,
                new ControlPlaneDtos.DirectEnrollRequest(null, "2502050999"), "127.0.0.1"))
                .isInstanceOf(InvalidOperationException.class);
        assertThatThrownBy(() -> service.enrollStudentDirect(
                principal, session, offeringA,
                new ControlPlaneDtos.DirectEnrollRequest(null, "FAC-001"), "127.0.0.1"))
                .isInstanceOf(InvalidOperationException.class);

        // 6. Ambiguous registration number -> rejected, never silently resolved
        jdbc.update("INSERT INTO public.users (id, email, name, role, status, registration_number) VALUES (?, 'dup@univ.edu', 'Dup', 'STUDENT', 'ACTIVE', 'DUP-001')", UUID.randomUUID());
        jdbc.update("INSERT INTO public.users (id, email, name, role, status, registration_number) VALUES (?, 'dup2@univ.edu', 'Dup2', 'STUDENT', 'ACTIVE', 'dup-001')", UUID.randomUUID());
        assertThatThrownBy(() -> AdminOfferingAndGroupJdbcRepository.resolveActiveStudentIdByRegistrationNumber(jdbc, "DUP-001"))
                .isInstanceOf(InvalidOperationException.class)
                .hasMessageContaining("Multiple student records");

        // 7. AdminEnrollmentService also resolves registration number cleanly
        AdminOfferingAndGroupJdbcRepository adminRepo = new AdminOfferingAndGroupJdbcRepository(jdbc);
        AdminEnrollmentService adminEnroll = new AdminEnrollmentService(adminRepo, auditService);
        ControlPlaneDtos.EnrollmentResponse adminEnrolled = adminEnroll.enrollDirect(
                offeringA, new ControlPlaneDtos.DirectEnrollRequest(null, "2502050107"), facultyId, "127.0.0.1");
        assertThat(adminEnrolled.studentRegistrationNumber()).isEqualTo("2502050107");
    }
}
