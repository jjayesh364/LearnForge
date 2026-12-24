package com.assessment.platform.controller;

import com.assessment.platform.dto.AiCourseStudioDtos;
import com.assessment.platform.dto.CourseStudioDtos;
import com.assessment.platform.security.ClientIpResolver;
import com.assessment.platform.security.PlatformUserDetails;
import com.assessment.platform.service.AdminCodingValidationService;
import com.assessment.platform.service.AdminReviewStudioService;
import com.assessment.platform.service.AssessmentRevisionService;
import com.assessment.platform.service.CodingAssessmentRepairService;
import com.assessment.platform.service.AiCourseGenerationService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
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
public class AdminAiCourseStudioController {

    private final AiCourseGenerationService generationService;
    private final AdminReviewStudioService reviewStudioService;
    private final AdminCodingValidationService codingValidationService;
    private final ClientIpResolver ipResolver;
    private final CodingAssessmentRepairService repairService;
    private final AssessmentRevisionService assessmentRevisionService;

    public AdminAiCourseStudioController(
            AiCourseGenerationService generationService,
            AdminReviewStudioService reviewStudioService,
            AdminCodingValidationService codingValidationService,
            ClientIpResolver ipResolver,
            CodingAssessmentRepairService repairService) {
        this(generationService, reviewStudioService, codingValidationService, ipResolver, repairService, null);
    }

    @org.springframework.beans.factory.annotation.Autowired
    public AdminAiCourseStudioController(
            AiCourseGenerationService generationService,
            AdminReviewStudioService reviewStudioService,
            AdminCodingValidationService codingValidationService,
            ClientIpResolver ipResolver,
            CodingAssessmentRepairService repairService,
            AssessmentRevisionService assessmentRevisionService) {
        this.generationService = generationService;
        this.reviewStudioService = reviewStudioService;
        this.codingValidationService = codingValidationService;
        this.ipResolver = ipResolver;
        this.repairService = repairService;
        this.assessmentRevisionService = assessmentRevisionService;
    }

    @PostMapping(value = "/courses/{courseId}/ai-generate", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<AiCourseStudioDtos.AiCourseGenerationStatusResponse> startCourseGeneration(
            @AuthenticationPrincipal PlatformUserDetails principal,
            @PathVariable UUID courseId,
            @RequestParam("syllabusFile") MultipartFile syllabusFile,
            @RequestParam(value = "studyMaterials", required = false) List<MultipartFile> studyMaterials,
            @RequestParam(value = "useUploadedDocuments", defaultValue = "true") boolean useUploadedDocuments,
            @RequestParam(value = "useOnlineMaterials", defaultValue = "false") boolean useOnlineMaterials,
            @RequestParam(value = "courseLanguage", defaultValue = "English") String courseLanguage,
            @RequestParam(value = "difficultyLevel", defaultValue = "University undergraduate") String difficultyLevel,
            @RequestParam(value = "programmingLanguage", defaultValue = "Java 21") String programmingLanguage,
            HttpServletRequest httpRequest) {
        AiCourseStudioDtos.AiCourseGenerationStatusResponse status = generationService.startFullCourseGeneration(
                courseId,
                syllabusFile,
                studyMaterials,
                useUploadedDocuments,
                useOnlineMaterials,
                courseLanguage,
                difficultyLevel,
                programmingLanguage,
                principal.getUserId(),
                ipResolver.resolve(httpRequest));
        return ResponseEntity.status(HttpStatus.ACCEPTED).body(status);
    }

    @GetMapping("/ai-jobs/{jobId}/status")
    public ResponseEntity<AiCourseStudioDtos.AiCourseGenerationStatusResponse> getJobStatus(
            @PathVariable UUID jobId) {
        return ResponseEntity.ok(generationService.getJobStatus(jobId));
    }

    @PostMapping("/ai-jobs/{jobId}/retry")
    public ResponseEntity<AiCourseStudioDtos.AiCourseGenerationStatusResponse> retryJob(
            @AuthenticationPrincipal PlatformUserDetails principal,
            @PathVariable UUID jobId,
            HttpServletRequest httpRequest) {
        return ResponseEntity.status(HttpStatus.ACCEPTED).body(generationService.retryFailedJob(
                jobId, principal.getUserId(), ipResolver.resolve(httpRequest)));
    }

    @PostMapping("/chapters/{chapterId}/ai-regenerate")
    public ResponseEntity<AiCourseStudioDtos.AiCourseGenerationStatusResponse> regenerateChapter(
            @AuthenticationPrincipal PlatformUserDetails principal,
            @PathVariable UUID chapterId,
            @Valid @RequestBody(required = false) AiCourseStudioDtos.RegenerateChapterRequest request,
            HttpServletRequest httpRequest) {
        return ResponseEntity.ok(generationService.regenerateChapter(
                chapterId,
                request != null ? request.feedback() : null,
                principal.getUserId(),
                ipResolver.resolve(httpRequest)));
    }

    @GetMapping("/versions/{versionId}/review-studio")
    public ResponseEntity<AiCourseStudioDtos.ReviewStudioWorkspaceResponse> getReviewStudioWorkspace(
            @AuthenticationPrincipal PlatformUserDetails principal,
            @PathVariable UUID versionId) {
        return ResponseEntity.ok(reviewStudioService.getReviewStudioWorkspace(
                versionId, principal.getUserId()));
    }

    @PutMapping("/chapters/{chapterId}/review")
    public ResponseEntity<AiCourseStudioDtos.ReviewStudioChapterDto> saveChapterReview(
            @AuthenticationPrincipal PlatformUserDetails principal,
            @PathVariable UUID chapterId,
            @Valid @RequestBody AiCourseStudioDtos.UpdateChapterReviewRequest request,
            HttpServletRequest httpRequest) {
        return ResponseEntity.ok(reviewStudioService.saveChapterReview(
                chapterId, request, principal.getUserId(), ipResolver.resolve(httpRequest)));
    }

    @PutMapping("/lessons/{lessonId}/review")
    public ResponseEntity<AiCourseStudioDtos.ReviewStudioLessonDto> saveLessonReview(
            @AuthenticationPrincipal PlatformUserDetails principal,
            @PathVariable UUID lessonId,
            @Valid @RequestBody AiCourseStudioDtos.UpdateLessonReviewRequest request,
            HttpServletRequest httpRequest) {
        return ResponseEntity.ok(reviewStudioService.saveLessonReview(
                lessonId, request, principal.getUserId(), ipResolver.resolve(httpRequest)));
    }

    @PostMapping("/lessons/{lessonId}/review-materials")
    public ResponseEntity<AiCourseStudioDtos.ReviewStudioMaterialDto> addReviewMaterial(
            @AuthenticationPrincipal PlatformUserDetails principal,
            @PathVariable UUID lessonId,
            @Valid @RequestBody AiCourseStudioDtos.SaveMaterialMetadataRequest request,
            HttpServletRequest httpRequest) {
        return ResponseEntity.status(HttpStatus.CREATED).body(reviewStudioService.addMaterial(
                lessonId, request, principal.getUserId(), ipResolver.resolve(httpRequest)));
    }

    @PutMapping("/review-materials/{materialId}")
    public ResponseEntity<AiCourseStudioDtos.ReviewStudioMaterialDto> updateReviewMaterial(
            @AuthenticationPrincipal PlatformUserDetails principal,
            @PathVariable UUID materialId,
            @Valid @RequestBody AiCourseStudioDtos.SaveMaterialMetadataRequest request,
            HttpServletRequest httpRequest) {
        return ResponseEntity.ok(reviewStudioService.updateMaterial(
                materialId, request, principal.getUserId(), ipResolver.resolve(httpRequest)));
    }

    @PutMapping("/assessments/{assessmentId}/review")
    public ResponseEntity<AiCourseStudioDtos.ReviewStudioAssessmentDto> saveAssessmentReview(
            @AuthenticationPrincipal PlatformUserDetails principal,
            @PathVariable UUID assessmentId,
            @Valid @RequestBody AiCourseStudioDtos.UpdateAssessmentReviewRequest request,
            HttpServletRequest httpRequest) {
        return ResponseEntity.ok(reviewStudioService.saveAssessmentReview(
                assessmentId, request, principal.getUserId(), ipResolver.resolve(httpRequest)));
    }

    @PostMapping("/assessments/{assessmentId}/full-questions")
    public ResponseEntity<CourseStudioDtos.QuestionResponse> createFullMcqQuestion(
            @AuthenticationPrincipal PlatformUserDetails principal,
            @PathVariable UUID assessmentId,
            @Valid @RequestBody AiCourseStudioDtos.SaveFullMcqQuestionRequest request,
            HttpServletRequest httpRequest) {
        return ResponseEntity.status(HttpStatus.CREATED).body(reviewStudioService.createFullMcqQuestion(
                assessmentId, request, principal.getUserId(), ipResolver.resolve(httpRequest)));
    }

    @PutMapping("/questions/{questionId}/full")
    public ResponseEntity<CourseStudioDtos.QuestionResponse> saveFullMcqQuestion(
            @AuthenticationPrincipal PlatformUserDetails principal,
            @PathVariable UUID questionId,
            @Valid @RequestBody AiCourseStudioDtos.SaveFullMcqQuestionRequest request,
            HttpServletRequest httpRequest) {
        return ResponseEntity.ok(reviewStudioService.saveFullMcqQuestion(
                questionId, request, principal.getUserId(), ipResolver.resolve(httpRequest)));
    }

    @PutMapping("/coding-problems/{problemId}/full")
    public ResponseEntity<AiCourseStudioDtos.ReviewStudioCodingProblemDto> saveFullCodingProblem(
            @AuthenticationPrincipal PlatformUserDetails principal,
            @PathVariable UUID problemId,
            @Valid @RequestBody AiCourseStudioDtos.SaveFullCodingProblemRequest request,
            HttpServletRequest httpRequest) {
        return ResponseEntity.ok(reviewStudioService.saveFullCodingProblem(
                problemId, request, principal.getUserId(), ipResolver.resolve(httpRequest)));
    }

    @PostMapping("/coding-problems/{problemId}/validate")
    public ResponseEntity<AiCourseStudioDtos.CodingValidationStatusResponse> validateCodingProblem(
            @AuthenticationPrincipal PlatformUserDetails principal,
            @PathVariable UUID problemId,
            HttpServletRequest httpRequest) {
        return ResponseEntity.ok(codingValidationService.enqueueValidation(
                problemId, principal.getUserId(), ipResolver.resolve(httpRequest)));
    }

    @GetMapping("/coding-problems/{problemId}/validation")
    public ResponseEntity<AiCourseStudioDtos.CodingValidationStatusResponse> getCodingProblemValidation(
            @AuthenticationPrincipal PlatformUserDetails principal,
            @PathVariable UUID problemId) {
        return ResponseEntity.ok(codingValidationService.syncAndGetValidationStatus(
                problemId, principal.getUserId()));
    }

    @GetMapping("/coding-problems/{problemId}/repair-proposals/pending")
    public ResponseEntity<AiCourseStudioDtos.CodingRepairProposalDto> getPendingCodingRepairProposal(
            @PathVariable UUID problemId) {
        return repairService.pendingProposal(problemId)
                .map(ResponseEntity::ok)
                .orElseGet(() -> ResponseEntity.noContent().build());
    }

    @PostMapping("/coding-problems/{problemId}/repair-proposals/ai")
    public ResponseEntity<AiCourseStudioDtos.CodingRepairProposalDto> generateCodingRepairProposal(
            @AuthenticationPrincipal PlatformUserDetails principal, @PathVariable UUID problemId,
            @Valid @RequestBody AiCourseStudioDtos.CreateCodingRepairProposalRequest request, HttpServletRequest httpRequest) {
        return ResponseEntity.status(HttpStatus.CREATED).body(repairService.generate(problemId, request, principal.getUserId(), ipResolver.resolve(httpRequest)));
    }

    @PostMapping("/coding-problems/{problemId}/repair-proposals/manual")
    public ResponseEntity<AiCourseStudioDtos.CodingRepairProposalDto> createManualCodingRepairProposal(
            @AuthenticationPrincipal PlatformUserDetails principal, @PathVariable UUID problemId,
            @Valid @RequestBody AiCourseStudioDtos.CreateManualCodingRepairProposalRequest request, HttpServletRequest httpRequest) {
        return ResponseEntity.status(HttpStatus.CREATED).body(repairService.manual(problemId, request, principal.getUserId(), ipResolver.resolve(httpRequest)));
    }

    @PostMapping("/coding-repair-proposals/{proposalId}/accept")
    public ResponseEntity<AiCourseStudioDtos.ReviewStudioCodingProblemDto> acceptCodingRepairProposal(
            @AuthenticationPrincipal PlatformUserDetails principal, @PathVariable UUID proposalId,
            @Valid @RequestBody AiCourseStudioDtos.AcceptCodingRepairProposalRequest request, HttpServletRequest httpRequest) {
        return ResponseEntity.ok(repairService.accept(proposalId, request.expectedUpdatedAt(), principal.getUserId(), ipResolver.resolve(httpRequest)));
    }

    @PostMapping("/coding-repair-proposals/{proposalId}/refresh")
    public ResponseEntity<AiCourseStudioDtos.CodingRepairProposalDto> refreshCodingRepairProposal(
            @AuthenticationPrincipal PlatformUserDetails principal, @PathVariable UUID proposalId, HttpServletRequest httpRequest) {
        return ResponseEntity.ok(repairService.refresh(proposalId, principal.getUserId(), ipResolver.resolve(httpRequest)));
    }

    @PostMapping("/coding-repair-proposals/{proposalId}/rebase")
    public ResponseEntity<AiCourseStudioDtos.CodingRepairProposalDto> rebaseCodingRepairProposal(
            @AuthenticationPrincipal PlatformUserDetails principal, @PathVariable UUID proposalId,
            @Valid @RequestBody AiCourseStudioDtos.RebaseCodingRepairProposalRequest request, HttpServletRequest httpRequest) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(repairService.rebase(proposalId, request.expectedUpdatedAt(), request.conflictResolutions(),
                        principal.getUserId(), ipResolver.resolve(httpRequest)));
    }

    @GetMapping("/assessments/{assessmentId}/repair-proposals/pending")
    public ResponseEntity<AiCourseStudioDtos.AssessmentRepairProposalDto> getActiveAssessmentRepairProposal(
            @PathVariable UUID assessmentId) {
        return assessmentRevisionService.activeProposal(assessmentId)
                .map(ResponseEntity::ok)
                .orElseGet(() -> ResponseEntity.noContent().build());
    }

    @PostMapping("/assessments/{assessmentId}/repair-proposals/manual")
    public ResponseEntity<AiCourseStudioDtos.AssessmentRepairProposalDto> createManualAssessmentRepairProposal(
            @AuthenticationPrincipal PlatformUserDetails principal, @PathVariable UUID assessmentId,
            @Valid @RequestBody AiCourseStudioDtos.CreateManualAssessmentRepairProposalRequest request, HttpServletRequest httpRequest) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(assessmentRevisionService.createManualProposal(assessmentId, request, principal.getUserId(), ipResolver.resolve(httpRequest)));
    }

    @PostMapping("/assessment-repair-proposals/{proposalId}/refresh")
    public ResponseEntity<AiCourseStudioDtos.AssessmentRepairProposalDto> refreshAssessmentRepairProposal(
            @AuthenticationPrincipal PlatformUserDetails principal, @PathVariable UUID proposalId, HttpServletRequest httpRequest) {
        return ResponseEntity.ok(assessmentRevisionService.refresh(proposalId, principal.getUserId(), ipResolver.resolve(httpRequest)));
    }

    @PostMapping("/assessment-repair-proposals/{proposalId}/rebase")
    public ResponseEntity<AiCourseStudioDtos.AssessmentRepairProposalDto> rebaseAssessmentRepairProposal(
            @AuthenticationPrincipal PlatformUserDetails principal, @PathVariable UUID proposalId,
            @Valid @RequestBody AiCourseStudioDtos.AcceptAssessmentRepairProposalRequest request, HttpServletRequest httpRequest) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(assessmentRevisionService.rebase(proposalId, request.expectedUpdatedAt(), request.conflictResolutions(),
                        principal.getUserId(), ipResolver.resolve(httpRequest)));
    }

    @PostMapping("/assessment-repair-proposals/{proposalId}/accept")
    public ResponseEntity<java.util.Map<String, Object>> acceptAssessmentRepairProposal(
            @AuthenticationPrincipal PlatformUserDetails principal, @PathVariable UUID proposalId,
            @Valid @RequestBody AiCourseStudioDtos.AcceptAssessmentRepairProposalRequest request, HttpServletRequest httpRequest) {
        long rev = assessmentRevisionService.accept(proposalId, request.expectedUpdatedAt(), principal.getUserId(), ipResolver.resolve(httpRequest));
        return ResponseEntity.ok(java.util.Map.of("accepted", true, "revisionNumber", rev));
    }

    @PostMapping("/assessment-repair-proposals/{proposalId}/reject")
    public ResponseEntity<Void> rejectAssessmentRepairProposal(
            @AuthenticationPrincipal PlatformUserDetails principal, @PathVariable UUID proposalId, HttpServletRequest httpRequest) {
        assessmentRevisionService.reject(proposalId, principal.getUserId(), ipResolver.resolve(httpRequest));
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/assessments/{assessmentId}/revisions")
    public ResponseEntity<List<AiCourseStudioDtos.AssessmentRevisionDto>> listAssessmentRevisions(
            @PathVariable UUID assessmentId) {
        return ResponseEntity.ok(assessmentRevisionService.revisions(assessmentId));
    }

    @PostMapping("/coding-repair-proposals/{proposalId}/reject")
    public ResponseEntity<Void> rejectCodingRepairProposal(@AuthenticationPrincipal PlatformUserDetails principal,
            @PathVariable UUID proposalId, HttpServletRequest httpRequest) {
        repairService.reject(proposalId, principal.getUserId(), ipResolver.resolve(httpRequest));
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/coding-problems/{problemId}/revisions")
    public ResponseEntity<List<AiCourseStudioDtos.CodingAssessmentRevisionDto>> codingRepairHistory(@PathVariable UUID problemId) {
        return ResponseEntity.ok(repairService.revisions(problemId));
    }

    @PostMapping("/coding-assessment-revisions/{revisionId}/restore")
    public ResponseEntity<AiCourseStudioDtos.ReviewStudioCodingProblemDto> restoreCodingRepairRevision(
            @AuthenticationPrincipal PlatformUserDetails principal, @PathVariable UUID revisionId,
            @Valid @RequestBody AiCourseStudioDtos.AcceptCodingRepairProposalRequest request, HttpServletRequest httpRequest) {
        return ResponseEntity.ok(repairService.restore(revisionId, request.expectedUpdatedAt(), principal.getUserId(), ipResolver.resolve(httpRequest)));
    }

    @PostMapping("/versions/{versionId}/review-publish")
    public ResponseEntity<CourseStudioDtos.CourseVersionResponse> publishReviewedCourse(
            @AuthenticationPrincipal PlatformUserDetails principal,
            @PathVariable UUID versionId,
            HttpServletRequest httpRequest) {
        return ResponseEntity.ok(reviewStudioService.publishReviewedCourse(
                versionId, principal.getUserId(), ipResolver.resolve(httpRequest)));
    }
}
