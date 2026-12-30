package com.assessment.platform.controller;

import com.assessment.platform.dto.ControlPlaneDtos;
import com.assessment.platform.security.ClientIpResolver;
import com.assessment.platform.security.PlatformUserDetails;
import com.assessment.platform.service.AdminAssessmentService;
import com.assessment.platform.service.AdminEnrollmentService;
import com.assessment.platform.service.AdminGroupService;
import com.assessment.platform.service.AdminOfferingService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/admin")
@PreAuthorize("hasRole('ADMIN')")
public class AdminOfferingController {

    private final AdminOfferingService offeringService;
    private final AdminGroupService groupService;
    private final AdminEnrollmentService enrollmentService;
    private final AdminAssessmentService assessmentService;
    private final ClientIpResolver ipResolver;

    public AdminOfferingController(
            AdminOfferingService offeringService,
            AdminGroupService groupService,
            AdminEnrollmentService enrollmentService,
            AdminAssessmentService assessmentService,
            ClientIpResolver ipResolver) {
        this.offeringService = offeringService;
        this.groupService = groupService;
        this.enrollmentService = enrollmentService;
        this.assessmentService = assessmentService;
        this.ipResolver = ipResolver;
    }

    @GetMapping("/offerings")
    public ResponseEntity<List<ControlPlaneDtos.OfferingResponse>> listOfferings() {
        return ResponseEntity.ok(offeringService.listOfferings());
    }

    @PostMapping("/offerings")
    public ResponseEntity<ControlPlaneDtos.OfferingResponse> createOffering(
            @AuthenticationPrincipal PlatformUserDetails principal,
            @Valid @RequestBody ControlPlaneDtos.CreateOfferingRequest request,
            HttpServletRequest httpRequest) {
        ControlPlaneDtos.OfferingResponse created = offeringService.createOffering(
                request, principal.getUserId(), ipResolver.resolve(httpRequest));
        return ResponseEntity.status(HttpStatus.CREATED).body(created);
    }

    @GetMapping("/offerings/{offeringId}")
    public ResponseEntity<ControlPlaneDtos.OfferingResponse> getOffering(@PathVariable UUID offeringId) {
        return ResponseEntity.ok(offeringService.getOffering(offeringId));
    }

    @PutMapping("/offerings/{offeringId}")
    public ResponseEntity<ControlPlaneDtos.OfferingResponse> updateOffering(
            @AuthenticationPrincipal PlatformUserDetails principal,
            @PathVariable UUID offeringId,
            @Valid @RequestBody ControlPlaneDtos.UpdateOfferingRequest request,
            HttpServletRequest httpRequest) {
        return ResponseEntity.ok(offeringService.updateOffering(
                offeringId, request, principal.getUserId(), ipResolver.resolve(httpRequest)));
    }

    @GetMapping("/offerings/{offeringId}/versions")
    public ResponseEntity<List<ControlPlaneDtos.OfferingVersionHistoryResponse>> listOfferingVersions(
            @PathVariable UUID offeringId) {
        return ResponseEntity.ok(offeringService.listOfferingVersions(offeringId));
    }

    @PostMapping("/offerings/{offeringId}/upgrade")
    public ResponseEntity<ControlPlaneDtos.OfferingVersionHistoryResponse> upgradeOffering(
            @AuthenticationPrincipal PlatformUserDetails principal,
            @PathVariable UUID offeringId,
            @Valid @RequestBody ControlPlaneDtos.UpgradeOfferingVersionRequest request,
            HttpServletRequest httpRequest) {
        return ResponseEntity.ok(offeringService.upgradeOfferingVersion(
                offeringId, request, principal.getUserId(), ipResolver.resolve(httpRequest)));
    }

    @GetMapping("/offerings/{offeringId}/faculty")
    public ResponseEntity<List<ControlPlaneDtos.OfferingFacultyAssignmentResponse>> listOfferingFaculty(
            @PathVariable UUID offeringId) {
        return ResponseEntity.ok(offeringService.listOfferingFaculty(offeringId));
    }

    @PostMapping("/offerings/{offeringId}/faculty")
    public ResponseEntity<ControlPlaneDtos.OfferingFacultyAssignmentResponse> assignFaculty(
            @AuthenticationPrincipal PlatformUserDetails principal,
            @PathVariable UUID offeringId,
            @Valid @RequestBody ControlPlaneDtos.AssignOfferingFacultyRequest request,
            HttpServletRequest httpRequest) {
        return ResponseEntity.status(HttpStatus.CREATED).body(offeringService.assignFaculty(
                offeringId, request, principal.getUserId(), ipResolver.resolve(httpRequest)));
    }

    @DeleteMapping("/offerings/{offeringId}/faculty/{facultyUserId}")
    public ResponseEntity<Void> removeFaculty(
            @AuthenticationPrincipal PlatformUserDetails principal,
            @PathVariable UUID offeringId,
            @PathVariable UUID facultyUserId,
            HttpServletRequest httpRequest) {
        offeringService.removeFaculty(offeringId, facultyUserId, principal.getUserId(), ipResolver.resolve(httpRequest));
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/offerings/{offeringId}/deadlines")
    public ResponseEntity<List<ControlPlaneDtos.DeadlineResponse>> listDeadlines(@PathVariable UUID offeringId) {
        return ResponseEntity.ok(offeringService.listDeadlines(offeringId));
    }

    @PutMapping("/offerings/{offeringId}/deadlines")
    public ResponseEntity<ControlPlaneDtos.DeadlineResponse> upsertDeadline(
            @AuthenticationPrincipal PlatformUserDetails principal,
            @PathVariable UUID offeringId,
            @Valid @RequestBody ControlPlaneDtos.UpsertDeadlineRequest request,
            HttpServletRequest httpRequest) {
        return ResponseEntity.ok(offeringService.upsertDeadline(
                offeringId, request, principal.getUserId(), ipResolver.resolve(httpRequest)));
    }

    @GetMapping("/offerings/{offeringId}/deadlines/{chapterId}/history")
    public ResponseEntity<List<ControlPlaneDtos.DeadlineHistoryResponse>> listDeadlineHistory(
            @PathVariable UUID offeringId,
            @PathVariable UUID chapterId) {
        return ResponseEntity.ok(offeringService.listDeadlineHistory(offeringId, chapterId));
    }

    @GetMapping("/groups")
    public ResponseEntity<List<ControlPlaneDtos.StudentGroupResponse>> listGroups() {
        return ResponseEntity.ok(groupService.listGroups());
    }

    @PostMapping("/groups")
    public ResponseEntity<ControlPlaneDtos.StudentGroupResponse> createGroup(
            @AuthenticationPrincipal PlatformUserDetails principal,
            @Valid @RequestBody ControlPlaneDtos.CreateStudentGroupRequest request,
            HttpServletRequest httpRequest) {
        return ResponseEntity.status(HttpStatus.CREATED).body(groupService.createGroup(
                request, principal.getUserId(), ipResolver.resolve(httpRequest)));
    }

    @GetMapping("/groups/{groupId}")
    public ResponseEntity<ControlPlaneDtos.StudentGroupResponse> getGroup(@PathVariable UUID groupId) {
        return ResponseEntity.ok(groupService.getGroup(groupId));
    }

    @PutMapping("/groups/{groupId}")
    public ResponseEntity<ControlPlaneDtos.StudentGroupResponse> updateGroup(
            @AuthenticationPrincipal PlatformUserDetails principal,
            @PathVariable UUID groupId,
            @Valid @RequestBody ControlPlaneDtos.UpdateStudentGroupRequest request,
            HttpServletRequest httpRequest) {
        return ResponseEntity.ok(groupService.updateGroup(
                groupId, request, principal.getUserId(), ipResolver.resolve(httpRequest)));
    }

    @GetMapping("/groups/{groupId}/members")
    public ResponseEntity<List<ControlPlaneDtos.StudentGroupMemberResponse>> listGroupMembers(
            @PathVariable UUID groupId) {
        return ResponseEntity.ok(groupService.listMembers(groupId));
    }

    @PostMapping("/groups/{groupId}/members")
    public ResponseEntity<ControlPlaneDtos.StudentGroupMemberResponse> addGroupMember(
            @AuthenticationPrincipal PlatformUserDetails principal,
            @PathVariable UUID groupId,
            @Valid @RequestBody ControlPlaneDtos.GroupMemberRequest request,
            HttpServletRequest httpRequest) {
        return ResponseEntity.status(HttpStatus.CREATED).body(groupService.addMember(
                groupId, request, principal.getUserId(), ipResolver.resolve(httpRequest)));
    }

    @DeleteMapping("/groups/{groupId}/members/{studentUserId}")
    public ResponseEntity<Void> removeGroupMember(
            @AuthenticationPrincipal PlatformUserDetails principal,
            @PathVariable UUID groupId,
            @PathVariable UUID studentUserId,
            HttpServletRequest httpRequest) {
        groupService.removeMember(groupId, studentUserId, principal.getUserId(), ipResolver.resolve(httpRequest));
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/offerings/{offeringId}/groups")
    public ResponseEntity<List<ControlPlaneDtos.OfferingGroupMappingResponse>> listOfferingGroups(
            @PathVariable UUID offeringId) {
        return ResponseEntity.ok(enrollmentService.listGroupMappings(offeringId));
    }

    @PostMapping("/offerings/{offeringId}/groups")
    public ResponseEntity<ControlPlaneDtos.OfferingGroupMappingResponse> mapGroupToOffering(
            @AuthenticationPrincipal PlatformUserDetails principal,
            @PathVariable UUID offeringId,
            @Valid @RequestBody ControlPlaneDtos.MapGroupToOfferingRequest request,
            HttpServletRequest httpRequest) {
        return ResponseEntity.status(HttpStatus.CREATED).body(enrollmentService.mapGroupToOffering(
                offeringId, request, principal.getUserId(), ipResolver.resolve(httpRequest)));
    }

    @DeleteMapping("/offerings/{offeringId}/groups/{groupId}")
    public ResponseEntity<Void> unmapGroupFromOffering(
            @AuthenticationPrincipal PlatformUserDetails principal,
            @PathVariable UUID offeringId,
            @PathVariable UUID groupId,
            HttpServletRequest httpRequest) {
        enrollmentService.unmapGroupFromOffering(offeringId, groupId, principal.getUserId(), ipResolver.resolve(httpRequest));
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/offerings/{offeringId}/enrollments")
    public ResponseEntity<List<ControlPlaneDtos.EnrollmentResponse>> listOfferingEnrollments(
            @PathVariable UUID offeringId) {
        return ResponseEntity.ok(enrollmentService.listEnrollments(offeringId, null));
    }

    @PostMapping("/offerings/{offeringId}/enrollments")
    public ResponseEntity<ControlPlaneDtos.EnrollmentResponse> enrollDirect(
            @AuthenticationPrincipal PlatformUserDetails principal,
            @PathVariable UUID offeringId,
            @Valid @RequestBody ControlPlaneDtos.DirectEnrollRequest request,
            HttpServletRequest httpRequest) {
        return ResponseEntity.status(HttpStatus.CREATED).body(enrollmentService.enrollDirect(
                offeringId, request, principal.getUserId(), ipResolver.resolve(httpRequest)));
    }

    @GetMapping("/enrollments")
    public ResponseEntity<List<ControlPlaneDtos.EnrollmentResponse>> listEnrollments(
            @RequestParam(required = false) UUID offeringId,
            @RequestParam(required = false) UUID studentUserId) {
        return ResponseEntity.ok(enrollmentService.listEnrollments(offeringId, studentUserId));
    }

    @PostMapping("/enrollments/{enrollmentId}/drop")
    public ResponseEntity<ControlPlaneDtos.EnrollmentResponse> dropEnrollment(
            @AuthenticationPrincipal PlatformUserDetails principal,
            @PathVariable UUID enrollmentId,
            @Valid @RequestBody(required = false) ControlPlaneDtos.DropEnrollmentRequest request,
            HttpServletRequest httpRequest) {
        return ResponseEntity.ok(enrollmentService.dropEnrollment(
                enrollmentId, request, principal.getUserId(), ipResolver.resolve(httpRequest)));
    }

    @PostMapping("/enrollments/transfer")
    public ResponseEntity<ControlPlaneDtos.EnrollmentTransferResponse> transferStudent(
            @AuthenticationPrincipal PlatformUserDetails principal,
            @Valid @RequestBody ControlPlaneDtos.TransferEnrollmentRequest request,
            HttpServletRequest httpRequest) {
        return ResponseEntity.status(HttpStatus.CREATED).body(enrollmentService.transferStudent(
                request, principal.getUserId(), ipResolver.resolve(httpRequest)));
    }

    @GetMapping("/enrollments/transfers")
    public ResponseEntity<List<ControlPlaneDtos.EnrollmentTransferResponse>> listTransfersByStudent(
            @RequestParam UUID studentUserId) {
        return ResponseEntity.ok(enrollmentService.listTransfersByStudent(studentUserId));
    }

    @GetMapping("/offerings/{offeringId}/attempts")
    public ResponseEntity<List<ControlPlaneDtos.AdminAttemptLookupResponse>> listSubmittedAttemptsByRegistrationNumber(
            @PathVariable UUID offeringId,
            @RequestParam String registrationNumber) {
        return ResponseEntity.ok(
                assessmentService.listSubmittedAttemptsForOfferingByRegistrationNumber(offeringId, registrationNumber));
    }

    @GetMapping("/attempts/{attemptId}/adjustments")
    public ResponseEntity<List<ControlPlaneDtos.AttemptAdjustmentResponse>> listAttemptAdjustments(
            @PathVariable UUID attemptId) {
        return ResponseEntity.ok(assessmentService.listAttemptAdjustments(attemptId));
    }

    @PostMapping("/attempts/{attemptId}/adjustments")
    public ResponseEntity<ControlPlaneDtos.AttemptAdjustmentResponse> adjustAttemptScore(
            @AuthenticationPrincipal PlatformUserDetails principal,
            @PathVariable UUID attemptId,
            @Valid @RequestBody ControlPlaneDtos.AttemptAdjustmentRequest request,
            HttpServletRequest httpRequest) {
        return ResponseEntity.status(HttpStatus.CREATED).body(assessmentService.adjustAttemptScore(
                attemptId, request, principal.getUserId(), ipResolver.resolve(httpRequest)));
    }
}
