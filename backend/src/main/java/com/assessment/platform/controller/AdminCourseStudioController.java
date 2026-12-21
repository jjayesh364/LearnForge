package com.assessment.platform.controller;

import com.assessment.platform.dto.CourseStudioDtos;
import com.assessment.platform.security.ClientIpResolver;
import com.assessment.platform.security.PlatformUserDetails;
import com.assessment.platform.service.AdminAssessmentService;
import com.assessment.platform.service.AdminChapterService;
import com.assessment.platform.service.AdminCourseService;
import com.assessment.platform.service.AdminCourseVersionService;
import com.assessment.platform.service.AdminLearningMaterialService;
import com.assessment.platform.service.AdminLessonService;
import com.assessment.platform.service.AdminQuestionService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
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
import org.springframework.web.multipart.MultipartFile;

@RestController
@RequestMapping("/api/v1/admin")
@PreAuthorize("hasRole('ADMIN')")
public class AdminCourseStudioController {

    private final AdminCourseService courseService;
    private final AdminCourseVersionService versionService;
    private final AdminChapterService chapterService;
    private final AdminLessonService lessonService;
    private final AdminLearningMaterialService materialService;
    private final AdminAssessmentService assessmentService;
    private final AdminQuestionService questionService;
    private final ClientIpResolver ipResolver;

    public AdminCourseStudioController(
            AdminCourseService courseService,
            AdminCourseVersionService versionService,
            AdminChapterService chapterService,
            AdminLessonService lessonService,
            AdminLearningMaterialService materialService,
            AdminAssessmentService assessmentService,
            AdminQuestionService questionService,
            ClientIpResolver ipResolver) {
        this.courseService = courseService;
        this.versionService = versionService;
        this.chapterService = chapterService;
        this.lessonService = lessonService;
        this.materialService = materialService;
        this.assessmentService = assessmentService;
        this.questionService = questionService;
        this.ipResolver = ipResolver;
    }

    @GetMapping("/courses")
    public ResponseEntity<List<CourseStudioDtos.CourseSummaryResponse>> listCourses(
            @RequestParam(required = false) String status,
            @RequestParam(required = false) String search) {
        return ResponseEntity.ok(courseService.listCourses(status, search));
    }

    @PostMapping("/courses")
    public ResponseEntity<CourseStudioDtos.CourseSummaryResponse> createCourse(
            @AuthenticationPrincipal PlatformUserDetails principal,
            @Valid @RequestBody CourseStudioDtos.CreateCourseRequest request,
            HttpServletRequest httpRequest) {
        CourseStudioDtos.CourseSummaryResponse created = courseService.createCourse(
                request, principal.getUserId(), ipResolver.resolve(httpRequest));
        return ResponseEntity.status(HttpStatus.CREATED).body(created);
    }

    @GetMapping("/courses/{courseId}")
    public ResponseEntity<CourseStudioDtos.CourseSummaryResponse> getCourse(@PathVariable UUID courseId) {
        return ResponseEntity.ok(courseService.getCourse(courseId));
    }

    @PutMapping("/courses/{courseId}")
    public ResponseEntity<CourseStudioDtos.CourseSummaryResponse> updateCourse(
            @AuthenticationPrincipal PlatformUserDetails principal,
            @PathVariable UUID courseId,
            @Valid @RequestBody CourseStudioDtos.UpdateCourseRequest request,
            HttpServletRequest httpRequest) {
        return ResponseEntity.ok(courseService.updateCourse(
                courseId, request, principal.getUserId(), ipResolver.resolve(httpRequest)));
    }

    @PostMapping("/courses/{courseId}/archive")
    public ResponseEntity<CourseStudioDtos.CourseSummaryResponse> archiveCourse(
            @AuthenticationPrincipal PlatformUserDetails principal,
            @PathVariable UUID courseId,
            HttpServletRequest httpRequest) {
        return ResponseEntity.ok(courseService.archiveCourse(
                courseId, principal.getUserId(), ipResolver.resolve(httpRequest)));
    }

    @GetMapping("/courses/{courseId}/edit-permissions")
    public ResponseEntity<List<CourseStudioDtos.EditPermissionResponse>> listEditPermissions(
            @PathVariable UUID courseId) {
        return ResponseEntity.ok(courseService.listEditPermissions(courseId));
    }

    @PostMapping("/courses/{courseId}/edit-permissions")
    public ResponseEntity<CourseStudioDtos.EditPermissionResponse> grantEditPermission(
            @AuthenticationPrincipal PlatformUserDetails principal,
            @PathVariable UUID courseId,
            @Valid @RequestBody CourseStudioDtos.GrantEditPermissionRequest request,
            HttpServletRequest httpRequest) {
        CourseStudioDtos.EditPermissionResponse granted = courseService.grantEditPermission(
                courseId, request, principal.getUserId(), ipResolver.resolve(httpRequest));
        return ResponseEntity.status(HttpStatus.CREATED).body(granted);
    }

    @PostMapping("/courses/{courseId}/edit-permissions/{permissionId}/revoke")
    public ResponseEntity<CourseStudioDtos.EditPermissionResponse> revokeEditPermission(
            @AuthenticationPrincipal PlatformUserDetails principal,
            @PathVariable UUID courseId,
            @PathVariable UUID permissionId,
            @Valid @RequestBody(required = false) CourseStudioDtos.RevokeEditPermissionRequest request,
            HttpServletRequest httpRequest) {
        return ResponseEntity.ok(courseService.revokeEditPermission(
                courseId, permissionId, request, principal.getUserId(), ipResolver.resolve(httpRequest)));
    }

    @GetMapping("/courses/{courseId}/versions")
    public ResponseEntity<List<CourseStudioDtos.CourseVersionResponse>> listVersions(@PathVariable UUID courseId) {
        return ResponseEntity.ok(versionService.listVersions(courseId));
    }

    @PostMapping("/courses/{courseId}/versions")
    public ResponseEntity<CourseStudioDtos.CourseVersionResponse> createVersion(
            @AuthenticationPrincipal PlatformUserDetails principal,
            @PathVariable UUID courseId,
            @Valid @RequestBody CourseStudioDtos.CreateCourseVersionRequest request,
            HttpServletRequest httpRequest) {
        CourseStudioDtos.CourseVersionResponse created = versionService.createVersion(
                courseId, request, principal.getUserId(), ipResolver.resolve(httpRequest));
        return ResponseEntity.status(HttpStatus.CREATED).body(created);
    }

    @GetMapping("/versions/{versionId}")
    public ResponseEntity<CourseStudioDtos.CourseVersionResponse> getVersion(@PathVariable UUID versionId) {
        return ResponseEntity.ok(versionService.getVersion(versionId));
    }

    @PutMapping("/versions/{versionId}")
    public ResponseEntity<CourseStudioDtos.CourseVersionResponse> updateDraftVersion(
            @AuthenticationPrincipal PlatformUserDetails principal,
            @PathVariable UUID versionId,
            @Valid @RequestBody CourseStudioDtos.UpdateCourseVersionRequest request,
            HttpServletRequest httpRequest) {
        return ResponseEntity.ok(versionService.updateDraftVersion(
                versionId, request, principal.getUserId(), ipResolver.resolve(httpRequest)));
    }

    @PostMapping("/versions/{versionId}/publish")
    public ResponseEntity<CourseStudioDtos.CourseVersionResponse> publishVersion(
            @AuthenticationPrincipal PlatformUserDetails principal,
            @PathVariable UUID versionId,
            HttpServletRequest httpRequest) {
        return ResponseEntity.ok(versionService.publishVersion(
                versionId, principal.getUserId(), ipResolver.resolve(httpRequest)));
    }

    @PostMapping("/versions/{versionId}/archive")
    public ResponseEntity<CourseStudioDtos.CourseVersionResponse> archiveVersion(
            @AuthenticationPrincipal PlatformUserDetails principal,
            @PathVariable UUID versionId,
            HttpServletRequest httpRequest) {
        return ResponseEntity.ok(versionService.archiveVersion(
                versionId, principal.getUserId(), ipResolver.resolve(httpRequest)));
    }

    @GetMapping("/versions/{versionId}/preview")
    public ResponseEntity<CourseStudioDtos.CourseVersionPreviewResponse> previewVersion(@PathVariable UUID versionId) {
        return ResponseEntity.ok(versionService.getVersionPreview(versionId));
    }

    @GetMapping("/versions/{versionId}/chapters")
    public ResponseEntity<List<CourseStudioDtos.ChapterResponse>> listChapters(@PathVariable UUID versionId) {
        return ResponseEntity.ok(chapterService.listChapters(versionId));
    }

    @PostMapping("/versions/{versionId}/chapters")
    public ResponseEntity<CourseStudioDtos.ChapterResponse> createChapter(
            @AuthenticationPrincipal PlatformUserDetails principal,
            @PathVariable UUID versionId,
            @Valid @RequestBody CourseStudioDtos.CreateChapterRequest request,
            HttpServletRequest httpRequest) {
        return ResponseEntity.status(HttpStatus.CREATED).body(chapterService.createChapter(
                versionId, request, principal.getUserId(), ipResolver.resolve(httpRequest)));
    }

    @PutMapping("/versions/{versionId}/chapters/reorder")
    public ResponseEntity<List<CourseStudioDtos.ChapterResponse>> reorderChapters(
            @AuthenticationPrincipal PlatformUserDetails principal,
            @PathVariable UUID versionId,
            @Valid @RequestBody CourseStudioDtos.ReorderRequest request,
            HttpServletRequest httpRequest) {
        return ResponseEntity.ok(chapterService.reorderChapters(
                versionId, request, principal.getUserId(), ipResolver.resolve(httpRequest)));
    }

    @PutMapping("/chapters/{chapterId}")
    public ResponseEntity<CourseStudioDtos.ChapterResponse> updateChapter(
            @AuthenticationPrincipal PlatformUserDetails principal,
            @PathVariable UUID chapterId,
            @Valid @RequestBody CourseStudioDtos.UpdateChapterRequest request,
            HttpServletRequest httpRequest) {
        return ResponseEntity.ok(chapterService.updateChapter(
                chapterId, request, principal.getUserId(), ipResolver.resolve(httpRequest)));
    }

    @DeleteMapping("/chapters/{chapterId}")
    public ResponseEntity<Void> deleteChapter(
            @AuthenticationPrincipal PlatformUserDetails principal,
            @PathVariable UUID chapterId,
            HttpServletRequest httpRequest) {
        chapterService.deleteChapter(chapterId, principal.getUserId(), ipResolver.resolve(httpRequest));
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/chapters/{chapterId}/lessons")
    public ResponseEntity<List<CourseStudioDtos.LessonResponse>> listLessons(@PathVariable UUID chapterId) {
        return ResponseEntity.ok(lessonService.listLessons(chapterId));
    }

    @PostMapping("/chapters/{chapterId}/lessons")
    public ResponseEntity<CourseStudioDtos.LessonResponse> createLesson(
            @AuthenticationPrincipal PlatformUserDetails principal,
            @PathVariable UUID chapterId,
            @Valid @RequestBody CourseStudioDtos.CreateLessonRequest request,
            HttpServletRequest httpRequest) {
        return ResponseEntity.status(HttpStatus.CREATED).body(lessonService.createLesson(
                chapterId, request, principal.getUserId(), ipResolver.resolve(httpRequest)));
    }

    @PutMapping("/chapters/{chapterId}/lessons/reorder")
    public ResponseEntity<List<CourseStudioDtos.LessonResponse>> reorderLessons(
            @AuthenticationPrincipal PlatformUserDetails principal,
            @PathVariable UUID chapterId,
            @Valid @RequestBody CourseStudioDtos.ReorderRequest request,
            HttpServletRequest httpRequest) {
        return ResponseEntity.ok(lessonService.reorderLessons(
                chapterId, request, principal.getUserId(), ipResolver.resolve(httpRequest)));
    }

    @PutMapping("/lessons/{lessonId}")
    public ResponseEntity<CourseStudioDtos.LessonResponse> updateLesson(
            @AuthenticationPrincipal PlatformUserDetails principal,
            @PathVariable UUID lessonId,
            @Valid @RequestBody CourseStudioDtos.UpdateLessonRequest request,
            HttpServletRequest httpRequest) {
        return ResponseEntity.ok(lessonService.updateLesson(
                lessonId, request, principal.getUserId(), ipResolver.resolve(httpRequest)));
    }

    @DeleteMapping("/lessons/{lessonId}")
    public ResponseEntity<Void> deleteLesson(
            @AuthenticationPrincipal PlatformUserDetails principal,
            @PathVariable UUID lessonId,
            HttpServletRequest httpRequest) {
        lessonService.deleteLesson(lessonId, principal.getUserId(), ipResolver.resolve(httpRequest));
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/lessons/{lessonId}/materials")
    public ResponseEntity<List<CourseStudioDtos.MaterialResponse>> listMaterials(@PathVariable UUID lessonId) {
        return ResponseEntity.ok(materialService.listMaterials(lessonId));
    }

    @PostMapping("/lessons/{lessonId}/materials")
    public ResponseEntity<CourseStudioDtos.MaterialResponse> createMaterial(
            @AuthenticationPrincipal PlatformUserDetails principal,
            @PathVariable UUID lessonId,
            @Valid @RequestBody CourseStudioDtos.CreateMaterialRequest request,
            HttpServletRequest httpRequest) {
        return ResponseEntity.status(HttpStatus.CREATED).body(materialService.createMaterial(
                lessonId, request, principal.getUserId(), ipResolver.resolve(httpRequest)));
    }

    @PutMapping("/materials/{materialId}")
    public ResponseEntity<CourseStudioDtos.MaterialResponse> updateMaterial(
            @AuthenticationPrincipal PlatformUserDetails principal,
            @PathVariable UUID materialId,
            @Valid @RequestBody CourseStudioDtos.UpdateMaterialRequest request,
            HttpServletRequest httpRequest) {
        return ResponseEntity.ok(materialService.updateMaterial(
                materialId, request, principal.getUserId(), ipResolver.resolve(httpRequest)));
    }

    @DeleteMapping("/materials/{materialId}")
    public ResponseEntity<Void> deleteMaterial(
            @AuthenticationPrincipal PlatformUserDetails principal,
            @PathVariable UUID materialId,
            HttpServletRequest httpRequest) {
        materialService.deleteMaterial(materialId, principal.getUserId(), ipResolver.resolve(httpRequest));
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/chapters/{chapterId}/assessments")
    public ResponseEntity<List<CourseStudioDtos.AssessmentResponse>> listAssessments(@PathVariable UUID chapterId) {
        return ResponseEntity.ok(assessmentService.listAssessmentsByChapter(chapterId));
    }

    @PostMapping("/chapters/{chapterId}/assessments")
    public ResponseEntity<CourseStudioDtos.AssessmentResponse> createAssessment(
            @AuthenticationPrincipal PlatformUserDetails principal,
            @PathVariable UUID chapterId,
            @Valid @RequestBody CourseStudioDtos.CreateAssessmentRequest request,
            HttpServletRequest httpRequest) {
        return ResponseEntity.status(HttpStatus.CREATED).body(assessmentService.createAssessment(
                chapterId, request, principal.getUserId(), ipResolver.resolve(httpRequest)));
    }

    @GetMapping("/assessments/{assessmentId}")
    public ResponseEntity<CourseStudioDtos.AssessmentResponse> getAssessment(@PathVariable UUID assessmentId) {
        return ResponseEntity.ok(assessmentService.getAssessment(assessmentId));
    }

    @PutMapping("/assessments/{assessmentId}")
    public ResponseEntity<CourseStudioDtos.AssessmentResponse> updateAssessment(
            @AuthenticationPrincipal PlatformUserDetails principal,
            @PathVariable UUID assessmentId,
            @Valid @RequestBody CourseStudioDtos.UpdateAssessmentRequest request,
            HttpServletRequest httpRequest) {
        return ResponseEntity.ok(assessmentService.updateAssessment(
                assessmentId, request, principal.getUserId(), ipResolver.resolve(httpRequest)));
    }

    @DeleteMapping("/assessments/{assessmentId}")
    public ResponseEntity<Void> deleteAssessment(
            @AuthenticationPrincipal PlatformUserDetails principal,
            @PathVariable UUID assessmentId,
            HttpServletRequest httpRequest) {
        assessmentService.deleteAssessment(assessmentId, principal.getUserId(), ipResolver.resolve(httpRequest));
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/assessments/{assessmentId}/questions")
    public ResponseEntity<List<CourseStudioDtos.QuestionResponse>> listQuestions(@PathVariable UUID assessmentId) {
        return ResponseEntity.ok(questionService.listQuestions(assessmentId));
    }

    @PostMapping("/assessments/{assessmentId}/questions")
    public ResponseEntity<CourseStudioDtos.QuestionResponse> createQuestion(
            @AuthenticationPrincipal PlatformUserDetails principal,
            @PathVariable UUID assessmentId,
            @Valid @RequestBody CourseStudioDtos.CreateQuestionRequest request,
            HttpServletRequest httpRequest) {
        return ResponseEntity.status(HttpStatus.CREATED).body(questionService.createQuestion(
                assessmentId, request, principal.getUserId(), ipResolver.resolve(httpRequest)));
    }

    @PutMapping("/questions/{questionId}")
    public ResponseEntity<CourseStudioDtos.QuestionResponse> updateQuestion(
            @AuthenticationPrincipal PlatformUserDetails principal,
            @PathVariable UUID questionId,
            @Valid @RequestBody CourseStudioDtos.UpdateQuestionRequest request,
            HttpServletRequest httpRequest) {
        return ResponseEntity.ok(questionService.updateQuestion(
                questionId, request, principal.getUserId(), ipResolver.resolve(httpRequest)));
    }

    @DeleteMapping("/questions/{questionId}")
    public ResponseEntity<Void> deleteQuestion(
            @AuthenticationPrincipal PlatformUserDetails principal,
            @PathVariable UUID questionId,
            HttpServletRequest httpRequest) {
        questionService.deleteQuestion(questionId, principal.getUserId(), ipResolver.resolve(httpRequest));
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/questions/{questionId}/options")
    public ResponseEntity<CourseStudioDtos.QuestionResponse> addOption(
            @AuthenticationPrincipal PlatformUserDetails principal,
            @PathVariable UUID questionId,
            @Valid @RequestBody CourseStudioDtos.QuestionOptionRequest request,
            HttpServletRequest httpRequest) {
        return ResponseEntity.status(HttpStatus.CREATED).body(questionService.addOption(
                questionId, request, principal.getUserId(), ipResolver.resolve(httpRequest)));
    }

    @DeleteMapping("/options/{optionId}")
    public ResponseEntity<Void> deleteOption(
            @AuthenticationPrincipal PlatformUserDetails principal,
            @PathVariable UUID optionId,
            HttpServletRequest httpRequest) {
        questionService.deleteOption(optionId, principal.getUserId(), ipResolver.resolve(httpRequest));
        return ResponseEntity.noContent().build();
    }

    @PutMapping("/coding-problems/{problemId}")
    public ResponseEntity<CourseStudioDtos.CodingProblemResponse> updateCodingProblem(
            @AuthenticationPrincipal PlatformUserDetails principal,
            @PathVariable UUID problemId,
            @Valid @RequestBody CourseStudioDtos.UpsertCodingProblemRequest request,
            HttpServletRequest httpRequest) {
        return ResponseEntity.ok(assessmentService.updateCodingProblem(
                problemId, request, principal.getUserId(), ipResolver.resolve(httpRequest)));
    }

    @PostMapping("/coding-problems/{problemId}/test-cases")
    public ResponseEntity<CourseStudioDtos.CodingTestCaseResponse> createTestCase(
            @AuthenticationPrincipal PlatformUserDetails principal,
            @PathVariable UUID problemId,
            @Valid @RequestBody CourseStudioDtos.UpsertCodingTestCaseRequest request,
            HttpServletRequest httpRequest) {
        return ResponseEntity.status(HttpStatus.CREATED).body(assessmentService.createTestCase(
                problemId, request, principal.getUserId(), ipResolver.resolve(httpRequest)));
    }

    @PutMapping("/coding-test-cases/{testCaseId}")
    public ResponseEntity<CourseStudioDtos.CodingTestCaseResponse> updateTestCase(
            @AuthenticationPrincipal PlatformUserDetails principal,
            @PathVariable UUID testCaseId,
            @Valid @RequestBody CourseStudioDtos.UpsertCodingTestCaseRequest request,
            HttpServletRequest httpRequest) {
        return ResponseEntity.ok(assessmentService.updateTestCase(
                testCaseId, request, principal.getUserId(), ipResolver.resolve(httpRequest)));
    }

    @DeleteMapping("/coding-test-cases/{testCaseId}")
    public ResponseEntity<Void> deleteTestCase(
            @AuthenticationPrincipal PlatformUserDetails principal,
            @PathVariable UUID testCaseId,
            HttpServletRequest httpRequest) {
        assessmentService.deleteTestCase(testCaseId, principal.getUserId(), ipResolver.resolve(httpRequest));
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/versions/{versionId}/ai-jobs")
    public ResponseEntity<List<CourseStudioDtos.AiJobResponse>> listAiJobs(@PathVariable UUID versionId) {
        return ResponseEntity.ok(assessmentService.listAiJobs(versionId));
    }

    @PostMapping("/versions/{versionId}/ai-jobs")
    public ResponseEntity<CourseStudioDtos.AiJobResponse> createAiJob(
            @AuthenticationPrincipal PlatformUserDetails principal,
            @PathVariable UUID versionId,
            @Valid @RequestBody CourseStudioDtos.CreateAiGenerationJobRequest request,
            HttpServletRequest httpRequest) {
        return ResponseEntity.status(HttpStatus.CREATED).body(assessmentService.createAiGenerationJob(
                versionId, request, principal.getUserId(), ipResolver.resolve(httpRequest)));
    }

    @PostMapping(value = "/versions/{versionId}/ai-jobs/pdf", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<CourseStudioDtos.AiUploadJobResponse> createAiJobFromPdf(
            @AuthenticationPrincipal PlatformUserDetails principal,
            @PathVariable UUID versionId,
            @RequestParam("file") MultipartFile file,
            @RequestParam(value = "sourceTitle", required = false) String sourceTitle,
            HttpServletRequest httpRequest) {
        return ResponseEntity.status(HttpStatus.CREATED).body(assessmentService.createAiGenerationJobFromPdf(
                versionId, file, sourceTitle, principal.getUserId(), ipResolver.resolve(httpRequest)));
    }

    @PostMapping(value = "/versions/{versionId}/ai-jobs/presentation", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<CourseStudioDtos.AiUploadJobResponse> createAiJobFromPresentation(
            @AuthenticationPrincipal PlatformUserDetails principal,
            @PathVariable UUID versionId,
            @RequestParam("file") MultipartFile file,
            @RequestParam(value = "sourceTitle", required = false) String sourceTitle,
            HttpServletRequest httpRequest) {
        return ResponseEntity.status(HttpStatus.CREATED).body(assessmentService.createAiGenerationJobFromPresentation(
                versionId, file, sourceTitle, principal.getUserId(), ipResolver.resolve(httpRequest)));
    }

    @GetMapping("/ai-proposals/{proposalId}/history")
    public ResponseEntity<List<CourseStudioDtos.AiProposalReviewHistoryResponse>> listAiProposalHistory(
            @PathVariable UUID proposalId) {
        return ResponseEntity.ok(assessmentService.listAiProposalHistory(proposalId));
    }

    @PostMapping("/ai-proposals/{proposalId}/review")
    public ResponseEntity<CourseStudioDtos.AiProposalResponse> reviewAiProposal(
            @AuthenticationPrincipal PlatformUserDetails principal,
            @PathVariable UUID proposalId,
            @Valid @RequestBody CourseStudioDtos.ReviewAiProposalRequest request,
            HttpServletRequest httpRequest) {
        return ResponseEntity.ok(assessmentService.reviewAiProposal(
                proposalId, request, principal.getUserId(), ipResolver.resolve(httpRequest)));
    }
}
