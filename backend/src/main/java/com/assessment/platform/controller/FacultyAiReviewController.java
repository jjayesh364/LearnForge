package com.assessment.platform.controller;

import com.assessment.platform.dto.CourseStudioDtos;
import com.assessment.platform.security.ClientIpResolver;
import com.assessment.platform.security.PlatformUserDetails;
import com.assessment.platform.service.FacultyAiReviewService;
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
@RequestMapping("/api/v1/faculty")
@PreAuthorize("hasRole('FACULTY')")
public class FacultyAiReviewController {

    private final FacultyAiReviewService facultyAiReviewService;
    private final ClientIpResolver ipResolver;

    public FacultyAiReviewController(
            FacultyAiReviewService facultyAiReviewService,
            ClientIpResolver ipResolver) {
        this.facultyAiReviewService = facultyAiReviewService;
        this.ipResolver = ipResolver;
    }

    @GetMapping("/versions/{versionId}/ai-jobs")
    public ResponseEntity<List<CourseStudioDtos.FacultyAiJobSummaryResponse>> listAiJobsByVersion(
            @AuthenticationPrincipal PlatformUserDetails principal,
            @PathVariable UUID versionId,
            HttpSession session) {
        return ResponseEntity.ok(facultyAiReviewService.listAiJobsByVersion(principal, session, versionId));
    }

    @GetMapping("/ai-jobs/{jobId}")
    public ResponseEntity<CourseStudioDtos.AiJobResponse> getAiJob(
            @AuthenticationPrincipal PlatformUserDetails principal,
            @PathVariable UUID jobId,
            HttpSession session) {
        return ResponseEntity.ok(facultyAiReviewService.getAiJob(principal, session, jobId));
    }

    @GetMapping("/ai-proposals/{proposalId}/history")
    public ResponseEntity<List<CourseStudioDtos.AiProposalReviewHistoryResponse>> listProposalHistory(
            @AuthenticationPrincipal PlatformUserDetails principal,
            @PathVariable UUID proposalId,
            HttpSession session) {
        return ResponseEntity.ok(facultyAiReviewService.listProposalHistory(principal, session, proposalId));
    }

    @PostMapping("/ai-proposals/{proposalId}/review")
    public ResponseEntity<CourseStudioDtos.AiProposalResponse> reviewProposal(
            @AuthenticationPrincipal PlatformUserDetails principal,
            @PathVariable UUID proposalId,
            @Valid @RequestBody CourseStudioDtos.FacultyAiReviewRequest request,
            HttpSession session,
            HttpServletRequest httpRequest) {
        return ResponseEntity.ok(facultyAiReviewService.reviewProposal(
                principal, session, proposalId, request, ipResolver.resolve(httpRequest)));
    }

    @PostMapping("/ai-jobs/{jobId}/request-regeneration")
    public ResponseEntity<CourseStudioDtos.RequestAiRegenerationResponse> requestRegeneration(
            @AuthenticationPrincipal PlatformUserDetails principal,
            @PathVariable UUID jobId,
            @Valid @RequestBody CourseStudioDtos.RequestAiRegenerationRequest request,
            HttpSession session,
            HttpServletRequest httpRequest) {
        return ResponseEntity.status(HttpStatus.CREATED).body(facultyAiReviewService.requestRegeneration(
                principal, session, jobId, request, ipResolver.resolve(httpRequest)));
    }
}
