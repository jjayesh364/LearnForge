package com.assessment.platform.service;

import com.assessment.platform.audit.AuditAction;
import com.assessment.platform.audit.AuditService;
import com.assessment.platform.dto.ControlPlaneDtos;
import com.assessment.platform.exception.InvalidOperationException;
import com.assessment.platform.exception.ResourceNotFoundException;
import com.assessment.platform.repository.AdminOfferingAndGroupJdbcRepository;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class AdminEnrollmentService {

    private final AdminOfferingAndGroupJdbcRepository repository;
    private final AuditService auditService;

    public AdminEnrollmentService(AdminOfferingAndGroupJdbcRepository repository, AuditService auditService) {
        this.repository = repository;
        this.auditService = auditService;
    }

    @Transactional(readOnly = true)
    public List<ControlPlaneDtos.OfferingGroupMappingResponse> listGroupMappings(UUID offeringId) {
        requireOffering(offeringId);
        return repository.listOfferingGroupMappings(offeringId);
    }

    @Transactional
    public ControlPlaneDtos.OfferingGroupMappingResponse mapGroupToOffering(
            UUID offeringId,
            ControlPlaneDtos.MapGroupToOfferingRequest request,
            UUID adminUserId,
            String ipAddress) {
        ControlPlaneDtos.OfferingResponse offering = requireOffering(offeringId);
        if (!"ACTIVE".equals(offering.status())) {
            throw new InvalidOperationException("Groups can only be mapped to ACTIVE offerings.");
        }
        ControlPlaneDtos.StudentGroupResponse group = repository.findGroupById(request.groupId())
                .orElseThrow(() -> new ResourceNotFoundException("Student group not found."));
        if (!"ACTIVE".equals(group.status())) {
            throw new InvalidOperationException("Only ACTIVE student groups can be mapped.");
        }
        ControlPlaneDtos.OfferingGroupMappingResponse mapping = repository.mapGroupToOfferingAndSync(
                offeringId, offering.courseId(), group.id(), adminUserId);

        auditService.recordEvent(
                adminUserId,
                AuditAction.OFFERING_GROUP_MAPPED,
                "COURSE_OFFERING_GROUP_MAPPING",
                mapping.id().toString(),
                Map.of("offeringId", offeringId.toString(), "groupId", group.id().toString()),
                ipAddress);
        return mapping;
    }

    @Transactional
    public void unmapGroupFromOffering(
            UUID offeringId,
            UUID groupId,
            UUID adminUserId,
            String ipAddress) {
        requireOffering(offeringId);
        int updated = repository.unmapGroupFromOfferingAndSync(offeringId, groupId);
        if (updated == 0) {
            throw new ResourceNotFoundException("Active group mapping not found on offering.");
        }
        auditService.recordEvent(
                adminUserId,
                AuditAction.OFFERING_GROUP_UNMAPPED,
                "COURSE_OFFERING",
                offeringId.toString(),
                Map.of("groupId", groupId.toString()),
                ipAddress);
    }

    @Transactional(readOnly = true)
    public List<ControlPlaneDtos.EnrollmentResponse> listEnrollments(UUID offeringId, UUID studentUserId) {
        if (offeringId != null) {
            requireOffering(offeringId);
            return repository.listEnrollmentsByOffering(offeringId);
        }
        if (studentUserId != null) {
            return repository.listEnrollmentsByStudent(studentUserId);
        }
        throw new InvalidOperationException("Provide offeringId or studentUserId filter.");
    }

    @Transactional
    public ControlPlaneDtos.EnrollmentResponse enrollDirect(
            UUID offeringId,
            ControlPlaneDtos.DirectEnrollRequest request,
            UUID adminUserId,
            String ipAddress) {
        ControlPlaneDtos.OfferingResponse offering = requireOffering(offeringId);
        if (!"ACTIVE".equals(offering.status())) {
            throw new InvalidOperationException("Cannot enroll students into an archived offering.");
        }
        if (!repository.verifyActiveStudentExists(request.studentUserId())) {
            throw new InvalidOperationException("Target user must be an ACTIVE student account.");
        }
        ControlPlaneDtos.EnrollmentResponse enrolled = repository.upsertEnrollmentWithSource(
                offeringId, offering.courseId(), request.studentUserId(), "DIRECT", null, adminUserId);

        auditService.recordEvent(
                adminUserId,
                AuditAction.ENROLLMENT_CREATED,
                "COURSE_OFFERING_ENROLLMENT",
                enrolled.id().toString(),
                Map.of("offeringId", offeringId.toString(), "studentUserId", request.studentUserId().toString()),
                ipAddress);
        return enrolled;
    }

    @Transactional
    public ControlPlaneDtos.EnrollmentResponse dropEnrollment(
            UUID enrollmentId,
            ControlPlaneDtos.DropEnrollmentRequest request,
            UUID adminUserId,
            String ipAddress) {
        String reason = request == null || request.reason() == null || request.reason().isBlank()
                ? "ADMIN_DROPPED"
                : request.reason();
        ControlPlaneDtos.EnrollmentResponse dropped = repository.dropEnrollment(enrollmentId, reason)
                .orElseThrow(() -> new ResourceNotFoundException("Active enrollment not found."));

        auditService.recordEvent(
                adminUserId,
                AuditAction.ENROLLMENT_DROPPED,
                "COURSE_OFFERING_ENROLLMENT",
                enrollmentId.toString(),
                Map.of("offeringId", dropped.offeringId().toString(), "studentUserId", dropped.studentUserId().toString()),
                ipAddress);
        return dropped;
    }

    @Transactional
    public ControlPlaneDtos.EnrollmentTransferResponse transferStudent(
            ControlPlaneDtos.TransferEnrollmentRequest request,
            UUID adminUserId,
            String ipAddress) {
        if (request.fromOfferingId().equals(request.toOfferingId())) {
            throw new InvalidOperationException("Source and destination offerings must differ.");
        }
        ControlPlaneDtos.OfferingResponse fromOffering = requireOffering(request.fromOfferingId());
        ControlPlaneDtos.OfferingResponse toOffering = requireOffering(request.toOfferingId());
        if (!fromOffering.courseId().equals(toOffering.courseId())) {
            throw new InvalidOperationException("Transfers must occur between offerings of the same master course.");
        }
        if (!"ACTIVE".equals(toOffering.status())) {
            throw new InvalidOperationException("Destination offering must be ACTIVE.");
        }

        ControlPlaneDtos.EnrollmentTransferResponse transfer = repository.transferEnrollmentCanonicalLockOrder(
                request.studentUserId(),
                request.fromOfferingId(),
                request.toOfferingId(),
                fromOffering.courseId(),
                adminUserId,
                request.reason());
        if (transfer == null) {
            throw new ResourceNotFoundException("Active source enrollment not found for transfer.");
        }

        auditService.recordEvent(
                adminUserId,
                AuditAction.ENROLLMENT_TRANSFERRED,
                "COURSE_OFFERING_TRANSFER",
                transfer.id().toString(),
                Map.of(
                        "studentUserId", request.studentUserId().toString(),
                        "fromOfferingId", request.fromOfferingId().toString(),
                        "toOfferingId", request.toOfferingId().toString()),
                ipAddress);
        return transfer;
    }

    @Transactional(readOnly = true)
    public List<ControlPlaneDtos.EnrollmentTransferResponse> listTransfersByStudent(UUID studentUserId) {
        return repository.listTransfersByStudent(studentUserId);
    }

    private ControlPlaneDtos.OfferingResponse requireOffering(UUID offeringId) {
        return repository.findOfferingById(offeringId)
                .orElseThrow(() -> new ResourceNotFoundException("Course offering not found."));
    }
}
