package com.assessment.platform.controller;

import com.assessment.platform.dto.StudentLearningDtos;
import com.assessment.platform.security.ClientIpResolver;
import com.assessment.platform.security.PlatformUserDetails;
import com.assessment.platform.service.StudentLearningService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;
import jakarta.validation.Valid;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/student")
@PreAuthorize("hasRole('STUDENT')")
public class StudentLearningController {

    private final StudentLearningService studentLearningService;
    private final ClientIpResolver ipResolver;

    public StudentLearningController(
            StudentLearningService studentLearningService,
            ClientIpResolver ipResolver) {
        this.studentLearningService = studentLearningService;
        this.ipResolver = ipResolver;
    }

    @GetMapping("/offerings")
    public ResponseEntity<List<StudentLearningDtos.StudentOfferingSummaryResponse>> listOfferings(
            @AuthenticationPrincipal PlatformUserDetails principal,
            HttpSession session) {
        return ResponseEntity.ok(studentLearningService.listMyOfferings(principal, session));
    }

    @GetMapping("/offerings/{offeringId}/workspace")
    public ResponseEntity<StudentLearningDtos.StudentWorkspaceResponse> getWorkspace(
            @AuthenticationPrincipal PlatformUserDetails principal,
            @PathVariable UUID offeringId,
            HttpSession session) {
        return ResponseEntity.ok(studentLearningService.getWorkspace(principal, session, offeringId));
    }

    @GetMapping("/offerings/{offeringId}/chapters/{chapterId}")
    public ResponseEntity<StudentLearningDtos.StudentChapterDetailResponse> getChapterDetail(
            @AuthenticationPrincipal PlatformUserDetails principal,
            @PathVariable UUID offeringId,
            @PathVariable UUID chapterId,
            HttpSession session) {
        return ResponseEntity.ok(
                studentLearningService.getChapterDetail(principal, session, offeringId, chapterId));
    }

    @GetMapping("/offerings/{offeringId}/quizzes/{assessmentId}")
    public ResponseEntity<StudentLearningDtos.StudentQuizDetailResponse> getQuizDetail(
            @AuthenticationPrincipal PlatformUserDetails principal,
            @PathVariable UUID offeringId,
            @PathVariable UUID assessmentId,
            HttpSession session) {
        return ResponseEntity.ok(
                studentLearningService.getQuizDetail(principal, session, offeringId, assessmentId));
    }

    @PostMapping("/offerings/{offeringId}/quizzes/{assessmentId}/attempts")
    public ResponseEntity<StudentLearningDtos.StudentQuizAttemptResultResponse> submitQuizAttempt(
            @AuthenticationPrincipal PlatformUserDetails principal,
            @PathVariable UUID offeringId,
            @PathVariable UUID assessmentId,
            @Valid @RequestBody StudentLearningDtos.SubmitQuizAttemptRequest request,
            HttpSession session) {
        return ResponseEntity.status(HttpStatus.CREATED).body(
                studentLearningService.submitQuizAttempt(principal, session, offeringId, assessmentId, request));
    }

    @GetMapping("/offerings/{offeringId}/quizzes/{assessmentId}/attempts/{attemptId}")
    public ResponseEntity<StudentLearningDtos.StudentQuizAttemptResultResponse> getQuizAttemptDetail(
            @AuthenticationPrincipal PlatformUserDetails principal,
            @PathVariable UUID offeringId,
            @PathVariable UUID assessmentId,
            @PathVariable UUID attemptId,
            HttpSession session) {
        return ResponseEntity.ok(studentLearningService.getQuizAttemptDetail(
                principal, session, offeringId, assessmentId, attemptId));
    }

    @PostMapping("/offerings/{offeringId}/coding/{assessmentId}/run")
    public ResponseEntity<StudentLearningDtos.StudentCodingRunResponse> runCodingPreview(
            @AuthenticationPrincipal PlatformUserDetails principal,
            @PathVariable UUID offeringId,
            @PathVariable UUID assessmentId,
            @Valid @RequestBody StudentLearningDtos.RunCodingRequest request,
            HttpSession session) {
        return ResponseEntity.ok(
                studentLearningService.runCodingPreview(principal, session, offeringId, assessmentId, request));
    }

    @PostMapping("/offerings/{offeringId}/coding/{assessmentId}/submissions")
    public ResponseEntity<StudentLearningDtos.StudentCodingSubmissionDetailResponse> submitCodingSolution(
            @AuthenticationPrincipal PlatformUserDetails principal,
            @PathVariable UUID offeringId,
            @PathVariable UUID assessmentId,
            @Valid @RequestBody StudentLearningDtos.SubmitCodingRequest request,
            HttpSession session) {
        return ResponseEntity.status(HttpStatus.CREATED).body(
                studentLearningService.submitCodingSolution(principal, session, offeringId, assessmentId, request));
    }

    @GetMapping("/offerings/{offeringId}/coding/{assessmentId}/submissions")
    public ResponseEntity<StudentLearningDtos.CodingAssessmentSubmissionsResponse> listCodingSubmissions(
            @AuthenticationPrincipal PlatformUserDetails principal,
            @PathVariable UUID offeringId,
            @PathVariable UUID assessmentId,
            HttpSession session) {
        return ResponseEntity.ok(studentLearningService.listCodingAssessmentSubmissions(
                principal, session, offeringId, assessmentId));
    }

    @GetMapping("/coding-submissions/{submissionId}")
    public ResponseEntity<StudentLearningDtos.StudentCodingSubmissionDetailResponse> getCodingSubmission(
            @AuthenticationPrincipal PlatformUserDetails principal,
            @PathVariable UUID submissionId,
            HttpSession session) {
        return ResponseEntity.ok(
                studentLearningService.getCodingSubmissionDetail(principal, session, submissionId));
    }

    @PostMapping("/coding-submissions/{submissionId}/cancel")
    public ResponseEntity<StudentLearningDtos.CancelCodingSubmissionResponse> cancelCodingSubmission(
            @AuthenticationPrincipal PlatformUserDetails principal,
            @PathVariable UUID submissionId,
            HttpSession session) {
        return ResponseEntity.ok(
                studentLearningService.cancelCodingSubmission(principal, session, submissionId));
    }

    @PostMapping("/offerings/{offeringId}/chapters/{chapterId}/evaluate-unlock")
    public ResponseEntity<StudentLearningDtos.StudentChapterUnlockResponse> evaluateChapterUnlock(
            @AuthenticationPrincipal PlatformUserDetails principal,
            @PathVariable UUID offeringId,
            @PathVariable UUID chapterId,
            HttpSession session,
            HttpServletRequest httpRequest) {
        return ResponseEntity.ok(studentLearningService.evaluateChapterUnlock(
                principal, session, offeringId, chapterId, ipResolver.resolve(httpRequest)));
    }
}
