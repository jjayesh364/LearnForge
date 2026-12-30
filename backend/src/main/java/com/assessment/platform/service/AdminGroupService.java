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
public class AdminGroupService {

    private final AdminOfferingAndGroupJdbcRepository repository;
    private final AuditService auditService;

    public AdminGroupService(AdminOfferingAndGroupJdbcRepository repository, AuditService auditService) {
        this.repository = repository;
        this.auditService = auditService;
    }

    @Transactional(readOnly = true)
    public List<ControlPlaneDtos.StudentGroupResponse> listGroups() {
        return repository.listGroups();
    }

    @Transactional(readOnly = true)
    public ControlPlaneDtos.StudentGroupResponse getGroup(UUID groupId) {
        return repository.findGroupById(groupId)
                .orElseThrow(() -> new ResourceNotFoundException("Student group not found."));
    }

    @Transactional
    public ControlPlaneDtos.StudentGroupResponse createGroup(
            ControlPlaneDtos.CreateStudentGroupRequest request,
            UUID adminUserId,
            String ipAddress) {
        ControlPlaneDtos.StudentGroupResponse created = repository.insertGroup(
                request.code(), request.name(), request.academicTerm(), adminUserId);

        auditService.recordEvent(
                adminUserId,
                AuditAction.STUDENT_GROUP_CREATED,
                "STUDENT_GROUP",
                created.id().toString(),
                Map.of("code", created.code()),
                ipAddress);
        return created;
    }

    @Transactional
    public ControlPlaneDtos.StudentGroupResponse updateGroup(
            UUID groupId,
            ControlPlaneDtos.UpdateStudentGroupRequest request,
            UUID adminUserId,
            String ipAddress) {
        getGroup(groupId);
        if (!"ACTIVE".equals(request.status()) && !"ARCHIVED".equals(request.status())) {
            throw new InvalidOperationException("Group status must be ACTIVE or ARCHIVED.");
        }
        ControlPlaneDtos.StudentGroupResponse updated = repository.updateGroup(
                groupId, request.name(), request.academicTerm(), request.status());

        auditService.recordEvent(
                adminUserId,
                AuditAction.STUDENT_GROUP_UPDATED,
                "STUDENT_GROUP",
                groupId.toString(),
                Map.of("status", request.status()),
                ipAddress);
        return updated;
    }

    @Transactional(readOnly = true)
    public List<ControlPlaneDtos.StudentGroupMemberResponse> listMembers(UUID groupId) {
        getGroup(groupId);
        return enrichMembersWithRegistrationNumbers(repository.listGroupMembers(groupId));
    }

    @Transactional
    public ControlPlaneDtos.StudentGroupMemberResponse addMember(
            UUID groupId,
            ControlPlaneDtos.GroupMemberRequest request,
            UUID adminUserId,
            String ipAddress) {
        ControlPlaneDtos.StudentGroupResponse group = getGroup(groupId);
        if (!"ACTIVE".equals(group.status())) {
            throw new InvalidOperationException("Cannot add members to an archived group.");
        }
        if (!repository.verifyActiveStudentExists(request.studentUserId())) {
            throw new InvalidOperationException("Member must be an ACTIVE student account.");
        }
        ControlPlaneDtos.StudentGroupMemberResponse member = repository.addStudentToGroupAndSync(
                groupId, request.studentUserId(), adminUserId);

        auditService.recordEvent(
                adminUserId,
                AuditAction.STUDENT_GROUP_MEMBERSHIP_UPDATED,
                "STUDENT_GROUP",
                groupId.toString(),
                Map.of("operation", "ADD_MEMBER", "studentUserId", request.studentUserId().toString()),
                ipAddress);
        return enrichMembersWithRegistrationNumbers(List.of(member)).get(0);
    }

    private List<ControlPlaneDtos.StudentGroupMemberResponse> enrichMembersWithRegistrationNumbers(
            List<ControlPlaneDtos.StudentGroupMemberResponse> rows) {
        if (rows.isEmpty()) {
            return rows;
        }
        Map<UUID, String> regMap = repository.findRegistrationNumbersByUserIds(
                rows.stream().map(ControlPlaneDtos.StudentGroupMemberResponse::studentUserId).toList());
        return rows.stream()
                .map(r -> r.withStudentRegistrationNumber(regMap.get(r.studentUserId())))
                .toList();
    }

    @Transactional
    public void removeMember(
            UUID groupId,
            UUID studentUserId,
            UUID adminUserId,
            String ipAddress) {
        getGroup(groupId);
        int removed = repository.removeStudentFromGroupAndSync(groupId, studentUserId);
        if (removed == 0) {
            throw new ResourceNotFoundException("Active group membership not found for student.");
        }
        auditService.recordEvent(
                adminUserId,
                AuditAction.STUDENT_GROUP_MEMBERSHIP_UPDATED,
                "STUDENT_GROUP",
                groupId.toString(),
                Map.of("operation", "REMOVE_MEMBER", "studentUserId", studentUserId.toString()),
                ipAddress);
    }
}
