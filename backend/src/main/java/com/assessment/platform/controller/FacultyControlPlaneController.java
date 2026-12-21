package com.assessment.platform.controller;

import com.assessment.platform.dto.ControlPlaneDtos;
import com.assessment.platform.dto.CourseStudioDtos;
import com.assessment.platform.security.ClientIpResolver;
import com.assessment.platform.security.PlatformUserDetails;
import com.assessment.platform.service.FacultyOfferingService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;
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
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/faculty")
@PreAuthorize("hasRole('FACULTY')")
public class FacultyControlPlaneController {

    private final FacultyOfferingService facultyService;
    private final ClientIpResolver ipResolver;

    public FacultyControlPlaneController(FacultyOfferingService facultyService, ClientIpResolver ipResolver) {
        this.facultyService = facultyService;
        this.ipResolver = ipResolver;
    }

    @GetMapping("/courses")
    public ResponseEntity<List<CourseStudioDtos.CourseSummaryResponse>> listCourses(
            @AuthenticationPrincipal PlatformUserDetails principal,
            HttpSession session) {
        return ResponseEntity.ok(facultyService.listVisibleCourses(principal, session));
    }

    @GetMapping("/courses/{courseId}/versions")
    public ResponseEntity<List<CourseStudioDtos.CourseVersionResponse>> listCourseVersions(
            @AuthenticationPrincipal PlatformUserDetails principal,
            @PathVariable UUID courseId,
            HttpSession session) {
        return ResponseEntity.ok(facultyService.listVisibleVersions(principal, session, courseId));
    }

    @GetMapping("/versions/{versionId}/preview")
    public ResponseEntity<CourseStudioDtos.CourseVersionPreviewResponse> previewVersion(
            @AuthenticationPrincipal PlatformUserDetails principal,
            @PathVariable UUID versionId,
            HttpSession session) {
        return ResponseEntity.ok(facultyService.getVersionPreview(principal, session, versionId));
    }

    @GetMapping("/edit-permissions")
    public ResponseEntity<List<CourseStudioDtos.EditPermissionResponse>> listMyEditPermissions(
            @AuthenticationPrincipal PlatformUserDetails principal,
            HttpSession session) {
        return ResponseEntity.ok(facultyService.listMyEditPermissions(principal, session));
    }

    @PutMapping("/versions/{versionId}")
    public ResponseEntity<CourseStudioDtos.CourseVersionResponse> updateDraftVersion(
            @AuthenticationPrincipal PlatformUserDetails principal,
            @PathVariable UUID versionId,
            @Valid @RequestBody CourseStudioDtos.UpdateCourseVersionRequest request,
            HttpSession session,
            HttpServletRequest httpRequest) {
        return ResponseEntity.ok(facultyService.updatePermittedDraftVersion(
                principal, session, versionId, request, ipResolver.resolve(httpRequest)));
    }

    @PostMapping("/versions/{versionId}/chapters")
    public ResponseEntity<CourseStudioDtos.ChapterResponse> createDraftChapter(
            @AuthenticationPrincipal PlatformUserDetails principal,
            @PathVariable UUID versionId,
            @Valid @RequestBody CourseStudioDtos.CreateChapterRequest request,
            HttpSession session,
            HttpServletRequest httpRequest) {
        return ResponseEntity.status(HttpStatus.CREATED).body(facultyService.createPermittedDraftChapter(
                principal, session, versionId, request, ipResolver.resolve(httpRequest)));
    }

    @PutMapping("/versions/{versionId}/chapters/reorder")
    public ResponseEntity<List<CourseStudioDtos.ChapterResponse>> reorderDraftChapters(
            @AuthenticationPrincipal PlatformUserDetails principal,
            @PathVariable UUID versionId,
            @Valid @RequestBody CourseStudioDtos.ReorderRequest request,
            HttpSession session,
            HttpServletRequest httpRequest) {
        return ResponseEntity.ok(facultyService.reorderPermittedDraftChapters(
                principal, session, versionId, request, ipResolver.resolve(httpRequest)));
    }

    @PutMapping("/chapters/{chapterId}")
    public ResponseEntity<CourseStudioDtos.ChapterResponse> updateDraftChapter(
            @AuthenticationPrincipal PlatformUserDetails principal,
            @PathVariable UUID chapterId,
            @Valid @RequestBody CourseStudioDtos.UpdateChapterRequest request,
            HttpSession session,
            HttpServletRequest httpRequest) {
        return ResponseEntity.ok(facultyService.updatePermittedDraftChapter(
                principal, session, chapterId, request, ipResolver.resolve(httpRequest)));
    }

    @DeleteMapping("/chapters/{chapterId}")
    public ResponseEntity<Void> deleteDraftChapter(
            @AuthenticationPrincipal PlatformUserDetails principal,
            @PathVariable UUID chapterId,
            HttpSession session,
            HttpServletRequest httpRequest) {
        facultyService.deletePermittedDraftChapter(principal, session, chapterId, ipResolver.resolve(httpRequest));
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/chapters/{chapterId}/lessons")
    public ResponseEntity<CourseStudioDtos.LessonResponse> createDraftLesson(
            @AuthenticationPrincipal PlatformUserDetails principal,
            @PathVariable UUID chapterId,
            @Valid @RequestBody CourseStudioDtos.CreateLessonRequest request,
            HttpSession session,
            HttpServletRequest httpRequest) {
        return ResponseEntity.status(HttpStatus.CREATED).body(facultyService.createPermittedDraftLesson(
                principal, session, chapterId, request, ipResolver.resolve(httpRequest)));
    }

    @PutMapping("/lessons/{lessonId}")
    public ResponseEntity<CourseStudioDtos.LessonResponse> updateDraftLesson(
            @AuthenticationPrincipal PlatformUserDetails principal,
            @PathVariable UUID lessonId,
            @Valid @RequestBody CourseStudioDtos.UpdateLessonRequest request,
            HttpSession session,
            HttpServletRequest httpRequest) {
        return ResponseEntity.ok(facultyService.updatePermittedDraftLesson(
                principal, session, lessonId, request, ipResolver.resolve(httpRequest)));
    }

    @DeleteMapping("/lessons/{lessonId}")
    public ResponseEntity<Void> deleteDraftLesson(
            @AuthenticationPrincipal PlatformUserDetails principal,
            @PathVariable UUID lessonId,
            HttpSession session,
            HttpServletRequest httpRequest) {
        facultyService.deletePermittedDraftLesson(principal, session, lessonId, ipResolver.resolve(httpRequest));
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/lessons/{lessonId}/materials")
    public ResponseEntity<CourseStudioDtos.MaterialResponse> createDraftMaterial(
            @AuthenticationPrincipal PlatformUserDetails principal,
            @PathVariable UUID lessonId,
            @Valid @RequestBody CourseStudioDtos.CreateMaterialRequest request,
            HttpSession session,
            HttpServletRequest httpRequest) {
        return ResponseEntity.status(HttpStatus.CREATED).body(facultyService.createPermittedDraftMaterial(
                principal, session, lessonId, request, ipResolver.resolve(httpRequest)));
    }

    @PostMapping("/chapters/{chapterId}/assessments")
    public ResponseEntity<CourseStudioDtos.AssessmentResponse> createDraftAssessment(
            @AuthenticationPrincipal PlatformUserDetails principal,
            @PathVariable UUID chapterId,
            @Valid @RequestBody CourseStudioDtos.CreateAssessmentRequest request,
            HttpSession session,
            HttpServletRequest httpRequest) {
        return ResponseEntity.status(HttpStatus.CREATED).body(facultyService.createPermittedDraftAssessment(
                principal, session, chapterId, request, ipResolver.resolve(httpRequest)));
    }

    @PostMapping("/assessments/{assessmentId}/questions")
    public ResponseEntity<CourseStudioDtos.QuestionResponse> createDraftQuestion(
            @AuthenticationPrincipal PlatformUserDetails principal,
            @PathVariable UUID assessmentId,
            @Valid @RequestBody CourseStudioDtos.CreateQuestionRequest request,
            HttpSession session,
            HttpServletRequest httpRequest) {
        return ResponseEntity.status(HttpStatus.CREATED).body(facultyService.createPermittedDraftQuestion(
                principal, session, assessmentId, request, ipResolver.resolve(httpRequest)));
    }

    @PostMapping("/coding-problems/{problemId}/test-cases")
    public ResponseEntity<CourseStudioDtos.CodingTestCaseResponse> createDraftTestCase(
            @AuthenticationPrincipal PlatformUserDetails principal,
            @PathVariable UUID problemId,
            @Valid @RequestBody CourseStudioDtos.UpsertCodingTestCaseRequest request,
            HttpSession session,
            HttpServletRequest httpRequest) {
        return ResponseEntity.status(HttpStatus.CREATED).body(facultyService.createPermittedDraftTestCase(
                principal, session, problemId, request, ipResolver.resolve(httpRequest)));
    }

    @GetMapping("/offerings")
    public ResponseEntity<List<ControlPlaneDtos.OfferingResponse>> listOfferings(
            @AuthenticationPrincipal PlatformUserDetails principal,
            HttpSession session) {
        return ResponseEntity.ok(facultyService.listAuthorizedOfferings(principal, session));
    }

    @PostMapping("/offerings")
    public ResponseEntity<ControlPlaneDtos.OfferingResponse> createOffering(
            @AuthenticationPrincipal PlatformUserDetails principal,
            @Valid @RequestBody ControlPlaneDtos.FacultyCreateOfferingRequest request,
            HttpSession session) {
        return ResponseEntity.status(HttpStatus.CREATED).body(
                facultyService.createOffering(principal, session, request));
    }

    @GetMapping("/offerings/{offeringId}")
    public ResponseEntity<ControlPlaneDtos.OfferingResponse> getOffering(
            @AuthenticationPrincipal PlatformUserDetails principal,
            @PathVariable UUID offeringId,
            HttpSession session) {
        return ResponseEntity.ok(facultyService.getAuthorizedOffering(principal, session, offeringId));
    }

    @GetMapping("/offerings/{offeringId}/versions")
    public ResponseEntity<List<ControlPlaneDtos.OfferingVersionHistoryResponse>> listOfferingVersions(
            @AuthenticationPrincipal PlatformUserDetails principal,
            @PathVariable UUID offeringId,
            HttpSession session) {
        return ResponseEntity.ok(facultyService.listOfferingVersions(principal, session, offeringId));
    }

    @PostMapping("/offerings/{offeringId}/upgrade")
    public ResponseEntity<ControlPlaneDtos.OfferingVersionHistoryResponse> upgradeOffering(
            @AuthenticationPrincipal PlatformUserDetails principal,
            @PathVariable UUID offeringId,
            @Valid @RequestBody ControlPlaneDtos.UpgradeOfferingVersionRequest request,
            HttpSession session) {
        return ResponseEntity.ok(facultyService.upgradeOfferingVersion(principal, session, offeringId, request));
    }

    @GetMapping("/groups")
    public ResponseEntity<List<ControlPlaneDtos.StudentGroupResponse>> listActiveGroups(
            @AuthenticationPrincipal PlatformUserDetails principal,
            HttpSession session) {
        return ResponseEntity.ok(facultyService.listActiveGroups(principal, session));
    }

    @GetMapping("/offerings/{offeringId}/groups")
    public ResponseEntity<List<ControlPlaneDtos.OfferingGroupMappingResponse>> listOfferingGroups(
            @AuthenticationPrincipal PlatformUserDetails principal,
            @PathVariable UUID offeringId,
            HttpSession session) {
        return ResponseEntity.ok(facultyService.listOfferingGroupMappings(principal, session, offeringId));
    }

    @GetMapping("/offerings/{offeringId}/groups/{groupId}/members")
    public ResponseEntity<List<ControlPlaneDtos.StudentGroupMemberResponse>> listMappedGroupMembers(
            @AuthenticationPrincipal PlatformUserDetails principal,
            @PathVariable UUID offeringId,
            @PathVariable UUID groupId,
            HttpSession session) {
        return ResponseEntity.ok(facultyService.listMappedGroupMembers(principal, session, offeringId, groupId));
    }

    @PostMapping("/offerings/{offeringId}/groups")
    public ResponseEntity<ControlPlaneDtos.OfferingGroupMappingResponse> mapGroupToOffering(
            @AuthenticationPrincipal PlatformUserDetails principal,
            @PathVariable UUID offeringId,
            @Valid @RequestBody ControlPlaneDtos.MapGroupToOfferingRequest request,
            HttpSession session,
            HttpServletRequest httpRequest) {
        return ResponseEntity.status(HttpStatus.CREATED).body(facultyService.mapGroupToOffering(
                principal, session, offeringId, request, ipResolver.resolve(httpRequest)));
    }

    @DeleteMapping("/offerings/{offeringId}/groups/{groupId}")
    public ResponseEntity<Void> unmapGroupFromOffering(
            @AuthenticationPrincipal PlatformUserDetails principal,
            @PathVariable UUID offeringId,
            @PathVariable UUID groupId,
            HttpSession session,
            HttpServletRequest httpRequest) {
        facultyService.unmapGroupFromOffering(
                principal, session, offeringId, groupId, ipResolver.resolve(httpRequest));
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/offerings/{offeringId}/enrollments")
    public ResponseEntity<List<ControlPlaneDtos.EnrollmentResponse>> listEnrollments(
            @AuthenticationPrincipal PlatformUserDetails principal,
            @PathVariable UUID offeringId,
            HttpSession session) {
        return ResponseEntity.ok(facultyService.listEnrollments(principal, session, offeringId));
    }

    @PostMapping("/offerings/{offeringId}/enrollments")
    public ResponseEntity<ControlPlaneDtos.EnrollmentResponse> enrollDirect(
            @AuthenticationPrincipal PlatformUserDetails principal,
            @PathVariable UUID offeringId,
            @Valid @RequestBody ControlPlaneDtos.DirectEnrollRequest request,
            HttpSession session,
            HttpServletRequest httpRequest) {
        return ResponseEntity.status(HttpStatus.CREATED).body(facultyService.enrollStudentDirect(
                principal, session, offeringId, request, ipResolver.resolve(httpRequest)));
    }

    @PostMapping("/offerings/{offeringId}/enrollments/{enrollmentId}/drop")
    public ResponseEntity<ControlPlaneDtos.EnrollmentResponse> dropEnrollment(
            @AuthenticationPrincipal PlatformUserDetails principal,
            @PathVariable UUID offeringId,
            @PathVariable UUID enrollmentId,
            @Valid @RequestBody(required = false) ControlPlaneDtos.DropEnrollmentRequest request,
            HttpSession session,
            HttpServletRequest httpRequest) {
        return ResponseEntity.ok(facultyService.dropEnrollment(
                principal, session, offeringId, enrollmentId, request, ipResolver.resolve(httpRequest)));
    }

    @PostMapping("/offerings/transfer")
    public ResponseEntity<ControlPlaneDtos.EnrollmentTransferResponse> transferJointOfferingStudent(
            @AuthenticationPrincipal PlatformUserDetails principal,
            @Valid @RequestBody ControlPlaneDtos.TransferEnrollmentRequest request,
            HttpSession session,
            HttpServletRequest httpRequest) {
        return ResponseEntity.status(HttpStatus.CREATED).body(facultyService.transferJointOfferingStudent(
                principal, session, request, ipResolver.resolve(httpRequest)));
    }

    @GetMapping("/offerings/{offeringId}/deadlines")
    public ResponseEntity<List<ControlPlaneDtos.DeadlineResponse>> listDeadlines(
            @AuthenticationPrincipal PlatformUserDetails principal,
            @PathVariable UUID offeringId,
            HttpSession session) {
        return ResponseEntity.ok(facultyService.listDeadlines(principal, session, offeringId));
    }

    @PutMapping("/offerings/{offeringId}/deadlines")
    public ResponseEntity<ControlPlaneDtos.DeadlineResponse> upsertDeadline(
            @AuthenticationPrincipal PlatformUserDetails principal,
            @PathVariable UUID offeringId,
            @Valid @RequestBody ControlPlaneDtos.UpsertDeadlineRequest request,
            HttpSession session,
            HttpServletRequest httpRequest) {
        return ResponseEntity.ok(facultyService.upsertDeadline(
                principal, session, offeringId, request, ipResolver.resolve(httpRequest)));
    }

    @GetMapping("/offerings/{offeringId}/deadlines/{chapterId}/history")
    public ResponseEntity<List<ControlPlaneDtos.DeadlineHistoryResponse>> listDeadlineHistory(
            @AuthenticationPrincipal PlatformUserDetails principal,
            @PathVariable UUID offeringId,
            @PathVariable UUID chapterId,
            HttpSession session) {
        return ResponseEntity.ok(facultyService.listDeadlineHistory(principal, session, offeringId, chapterId));
    }

    @GetMapping("/offerings/{offeringId}/progress")
    public ResponseEntity<ControlPlaneDtos.OfferingProgressResponse> getOfferingProgress(
            @AuthenticationPrincipal PlatformUserDetails principal,
            @PathVariable UUID offeringId,
            HttpSession session) {
        return ResponseEntity.ok(facultyService.getOfferingProgress(principal, session, offeringId));
    }
}
