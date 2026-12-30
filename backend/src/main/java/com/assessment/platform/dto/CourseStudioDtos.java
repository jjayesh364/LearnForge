package com.assessment.platform.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public final class CourseStudioDtos {

    private CourseStudioDtos() {
    }

    public record CreateCourseRequest(
            @NotBlank @Size(max = 64) String code,
            @NotBlank @Size(max = 255) String title,
            @Size(max = 10000) String description,
            @Size(max = 30) String creationSource) {
        public CreateCourseRequest {
            code = code != null ? code.trim() : null;
            title = title != null ? title.trim() : null;
        }
    }

    public record UpdateCourseRequest(
            @NotBlank @Size(max = 255) String title,
            @Size(max = 10000) String description) {
        public UpdateCourseRequest {
            title = title != null ? title.trim() : null;
        }
    }

    public record CourseSummaryResponse(
            UUID id,
            String code,
            String title,
            String description,
            UUID ownerAdminUserId,
            String creationSource,
            String status,
            Instant createdAt,
            Instant updatedAt,
            long versionCount,
            Integer latestVersionNumber,
            String latestVersionStatus) {
    }

    public record CreateCourseVersionRequest(
            @NotBlank @Size(max = 255) String title,
            @Size(max = 10000) String description,
            @Size(max = 30) String creationSource,
            @Size(max = 30) String reviewStatus) {
        public CreateCourseVersionRequest {
            title = title != null ? title.trim() : null;
        }
    }

    public record UpdateCourseVersionRequest(
            @NotBlank @Size(max = 255) String title,
            @Size(max = 10000) String description,
            @Size(max = 30) String reviewStatus) {
        public UpdateCourseVersionRequest {
            title = title != null ? title.trim() : null;
        }
    }

    public record CourseVersionResponse(
            UUID id,
            UUID courseId,
            int versionNumber,
            String title,
            String description,
            String creationSource,
            String reviewStatus,
            String status,
            UUID createdByUserId,
            UUID publishedByAdminUserId,
            Instant publishedAt,
            UUID archivedByAdminUserId,
            Instant archivedAt,
            Instant createdAt,
            Instant updatedAt) {
    }

    public record CreateChapterRequest(
            @NotBlank @Size(max = 255) String title,
            @Size(max = 10000) String summary,
            @Min(1) Integer chapterOrder,
            UUID lineageId) {
        public CreateChapterRequest {
            title = title != null ? title.trim() : null;
        }
    }

    public record UpdateChapterRequest(
            @NotBlank @Size(max = 255) String title,
            @Size(max = 10000) String summary) {
        public UpdateChapterRequest {
            title = title != null ? title.trim() : null;
        }
    }

    public record ReorderRequest(
            @NotEmpty List<UUID> orderedIds) {
    }

    public record ChapterResponse(
            UUID id,
            UUID courseVersionId,
            UUID lineageId,
            int chapterOrder,
            String title,
            String summary,
            Instant createdAt,
            Instant updatedAt) {
    }

    public record CreateLessonRequest(
            @NotBlank @Size(max = 255) String title,
            String contentMarkdown,
            @Min(1) Integer lessonOrder) {
        public CreateLessonRequest {
            title = title != null ? title.trim() : null;
        }
    }

    public record UpdateLessonRequest(
            @NotBlank @Size(max = 255) String title,
            String contentMarkdown) {
        public UpdateLessonRequest {
            title = title != null ? title.trim() : null;
        }
    }

    public record LessonResponse(
            UUID id,
            UUID chapterId,
            int lessonOrder,
            String title,
            String contentMarkdown,
            Instant createdAt,
            Instant updatedAt) {
    }

    public record CreateMaterialRequest(
            @NotBlank @Size(max = 30) String materialType,
            @NotBlank @Size(max = 255) String title,
            @Size(max = 2048) String contentUrl,
            @Size(max = 20000) String contentText,
            @Min(1) Integer materialOrder) {
        public CreateMaterialRequest {
            materialType = materialType != null ? materialType.trim().toUpperCase() : null;
            title = title != null ? title.trim() : null;
            contentUrl = contentUrl != null && !contentUrl.isBlank() ? contentUrl.trim() : null;
        }
    }

    public record UpdateMaterialRequest(
            @NotBlank @Size(max = 30) String materialType,
            @NotBlank @Size(max = 255) String title,
            @Size(max = 2048) String contentUrl,
            @Size(max = 20000) String contentText) {
        public UpdateMaterialRequest {
            materialType = materialType != null ? materialType.trim().toUpperCase() : null;
            title = title != null ? title.trim() : null;
            contentUrl = contentUrl != null && !contentUrl.isBlank() ? contentUrl.trim() : null;
        }
    }

    public record MaterialResponse(
            UUID id,
            UUID lessonId,
            int materialOrder,
            String materialType,
            String title,
            String contentUrl,
            String contentText,
            Instant createdAt,
            Instant updatedAt) {
    }

    public record UpsertCodingTestCaseRequest(
            @Min(1) Integer caseOrder,
            @NotNull Boolean isPublic,
            @NotNull @Size(max = 65536) String inputData,
            @NotNull @Size(max = 65536) String expectedOutput,
            @Min(1) @Max(1000) Integer weight) {
    }

    public record CodingTestCaseResponse(
            UUID id,
            UUID problemId,
            int caseOrder,
            boolean isPublic,
            String inputData,
            String expectedOutput,
            int weight,
            Instant createdAt) {
    }

    public record UpsertCodingProblemRequest(
            @NotBlank @Size(max = 200) String title,
            @NotBlank @Size(max = 20000) String promptMarkdown,
            @Size(max = 65536) String starterCode,
            @NotNull @Min(1) @Max(100) Integer passingScorePercent,
            @Min(500) @Max(2000) Integer timeLimitMs,
            @Min(128) @Max(512) Integer memoryLimitMb) {
        public UpsertCodingProblemRequest {
            title = title != null ? title.trim() : null;
        }
    }

    public record CodingProblemResponse(
            UUID id,
            UUID chapterId,
            String title,
            String promptMarkdown,
            String starterCode,
            int passingScorePercent,
            int timeLimitMs,
            int memoryLimitMb,
            UUID createdByUserId,
            Instant createdAt,
            Instant updatedAt,
            List<CodingTestCaseResponse> testCases) {
    }

    public record CreateAssessmentRequest(
            @NotBlank @Size(max = 20) String assessmentType,
            @NotBlank @Size(max = 255) String title,
            @Size(max = 20000) String instructionsMarkdown,
            @NotNull @Min(1) @Max(100) Integer passingScorePercent,
            Boolean isRequired,
            Boolean isActive,
            @Valid UpsertCodingProblemRequest codingProblem) {
        public CreateAssessmentRequest {
            assessmentType = assessmentType != null ? assessmentType.trim().toUpperCase() : null;
            title = title != null ? title.trim() : null;
        }
    }

    public record UpdateAssessmentRequest(
            @NotBlank @Size(max = 255) String title,
            @Size(max = 20000) String instructionsMarkdown,
            @NotNull @Min(1) @Max(100) Integer passingScorePercent,
            @NotNull Boolean isRequired,
            @NotNull Boolean isActive) {
        public UpdateAssessmentRequest {
            title = title != null ? title.trim() : null;
        }
    }

    public record QuestionOptionRequest(
            @NotBlank @Size(max = 4000) String optionText,
            @NotNull Boolean isCorrect,
            @Min(1) Integer optionOrder,
            Boolean isActive) {
        public QuestionOptionRequest {
            optionText = optionText != null ? optionText.trim() : null;
        }
    }

    public record QuestionOptionResponse(
            UUID id,
            UUID questionId,
            int optionOrder,
            String optionText,
            boolean isCorrect,
            boolean isActive,
            Instant createdAt) {
    }

    public record CreateQuestionRequest(
            @NotBlank @Size(max = 20) String questionType,
            @NotBlank @Size(max = 20000) String promptMarkdown,
            @NotNull @DecimalMin("0.01") BigDecimal points,
            @Size(max = 10000) String explanationMarkdown,
            @Min(1) Integer questionOrder,
            Boolean isActive,
            @Valid @NotEmpty List<QuestionOptionRequest> options) {
        public CreateQuestionRequest {
            questionType = questionType != null ? questionType.trim().toUpperCase() : null;
        }
    }

    public record UpdateQuestionRequest(
            @NotBlank @Size(max = 20) String questionType,
            @NotBlank @Size(max = 20000) String promptMarkdown,
            @NotNull @DecimalMin("0.01") BigDecimal points,
            @Size(max = 10000) String explanationMarkdown,
            @NotNull Boolean isActive) {
        public UpdateQuestionRequest {
            questionType = questionType != null ? questionType.trim().toUpperCase() : null;
        }
    }

    public record QuestionResponse(
            UUID id,
            UUID assessmentId,
            int questionOrder,
            String questionType,
            String promptMarkdown,
            BigDecimal points,
            String explanationMarkdown,
            boolean isActive,
            Instant createdAt,
            Instant updatedAt,
            List<QuestionOptionResponse> options) {
    }

    public record AssessmentResponse(
            UUID id,
            UUID courseVersionId,
            UUID chapterId,
            String assessmentType,
            String title,
            String instructionsMarkdown,
            int passingScorePercent,
            boolean isRequired,
            boolean isActive,
            UUID codingProblemId,
            CodingProblemResponse codingProblem,
            List<QuestionResponse> questions,
            Instant createdAt,
            Instant updatedAt) {
    }

    public record LessonPreviewResponse(
            LessonResponse lesson,
            List<MaterialResponse> materials) {
    }

    public record ChapterPreviewResponse(
            ChapterResponse chapter,
            List<LessonPreviewResponse> lessons,
            List<AssessmentResponse> assessments) {
    }

    public record CourseVersionPreviewResponse(
            CourseSummaryResponse course,
            CourseVersionResponse version,
            List<ChapterPreviewResponse> chapters) {
    }

    public record GrantEditPermissionRequest(
            @NotNull UUID facultyUserId,
            Instant expiresAt,
            @Size(max = 500) String notes,
            UUID courseVersionId) {
    }

    public record RevokeEditPermissionRequest(
            @Size(max = 500) String notes) {
    }

    public record EditPermissionResponse(
            UUID id,
            UUID courseId,
            UUID courseVersionId,
            UUID facultyUserId,
            UUID grantedByAdminUserId,
            String status,
            Instant grantedAt,
            Instant expiresAt,
            Instant revokedAt,
            UUID revokedByAdminUserId,
            String notes,
            String facultyIdentifier,
            String facultyName) {
        public EditPermissionResponse(
                UUID id,
                UUID courseId,
                UUID courseVersionId,
                UUID facultyUserId,
                UUID grantedByAdminUserId,
                String status,
                Instant grantedAt,
                Instant expiresAt,
                Instant revokedAt,
                UUID revokedByAdminUserId,
                String notes) {
            this(id, courseId, courseVersionId, facultyUserId, grantedByAdminUserId, status,
                    grantedAt, expiresAt, revokedAt, revokedByAdminUserId, notes, null, null);
        }

        public EditPermissionResponse withFacultyInfo(String facultyIdentifier, String facultyName) {
            return new EditPermissionResponse(
                    id, courseId, courseVersionId, facultyUserId, grantedByAdminUserId, status,
                    grantedAt, expiresAt, revokedAt, revokedByAdminUserId, notes, facultyIdentifier, facultyName);
        }
    }

    public record CreateAiGenerationJobRequest(
            @NotBlank @Size(max = 20) String sourceType,
            @Size(max = 255) String sourceTitle,
            @NotBlank @Size(max = 30000) String sourceText) {
        public CreateAiGenerationJobRequest {
            sourceType = sourceType != null ? sourceType.trim().toUpperCase() : null;
            sourceTitle = sourceTitle != null ? sourceTitle.trim() : null;
        }
    }

    public record ReviewAiProposalRequest(
            @NotBlank @Size(max = 20) String decision,
            String editedPayloadJson,
            @Size(max = 500) String reviewNotes,
            UUID targetChapterId,
            Instant expectedUpdatedAt) {
        public ReviewAiProposalRequest {
            decision = decision != null ? decision.trim().toUpperCase() : null;
        }
    }

    public record FacultyAiReviewRequest(
            @NotBlank @Size(max = 30) String decision,
            String editedPayloadJson,
            @Size(max = 500) String reviewNotes,
            @NotNull Instant expectedUpdatedAt) {
        public FacultyAiReviewRequest {
            decision = decision != null ? decision.trim().toUpperCase() : null;
        }
    }

    public record AiProposalReviewHistoryResponse(
            UUID id,
            UUID proposalId,
            String previousStatus,
            String newStatus,
            UUID reviewerUserId,
            String reviewerRole,
            String reviewNotes,
            Instant reviewedAt) {
    }

    public record RequestAiRegenerationRequest(
            @NotBlank @Size(max = 500) String reason,
            UUID targetProposalId) {
        public RequestAiRegenerationRequest {
            reason = reason != null ? reason.trim() : null;
        }
    }

    public record RequestAiRegenerationResponse(
            UUID jobId,
            UUID courseVersionId,
            UUID targetProposalId,
            UUID requestedByUserId,
            String requestedByRole,
            String reason,
            Instant requestedAt) {
    }

    public record AiProposalResponse(
            UUID id,
            UUID jobId,
            String proposalType,
            int proposalOrder,
            String proposedPayloadJson,
            String editedPayloadJson,
            String sourceTrace,
            String reviewStatus,
            UUID appliedEntityId,
            Instant createdAt,
            Instant updatedAt) {
    }

    public record AiJobResponse(
            UUID id,
            UUID targetCourseVersionId,
            UUID requestedByUserId,
            String providerName,
            String sourceType,
            String sanitizedFilename,
            String sourceTitle,
            String sourceText,
            String sourceFileSha256,
            String status,
            Instant createdAt,
            Instant updatedAt,
            List<AiProposalResponse> proposals) {
    }

    public record FacultyAiJobSummaryResponse(
            UUID id,
            UUID targetCourseVersionId,
            UUID requestedByUserId,
            String providerName,
            String sourceType,
            String sanitizedFilename,
            String sourceTitle,
            String sourceFileSha256,
            String status,
            Instant createdAt,
            Instant updatedAt,
            int proposalCount,
            int pendingCount,
            List<AiProposalResponse> proposals) {
    }

    public record AiUploadJobResponse(
            AiJobResponse job,
            String detectedSourceType,
            String sanitizedFilename,
            String documentTitle,
            int unitCount,
            int extractedCharCount,
            List<String> unitBoundaries,
            Map<String, String> extractionMetadata,
            List<String> warnings) {
    }
}
