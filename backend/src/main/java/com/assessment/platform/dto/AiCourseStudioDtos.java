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
import java.util.Locale;
import java.util.UUID;

public final class AiCourseStudioDtos {

    private AiCourseStudioDtos() {
    }

    public record AiGenerationJobSourceResponse(
            UUID id,
            int sourceOrder,
            String sourceRole,
            String sourceType,
            String sanitizedFilename,
            String sourceTitle,
            String fileSha256,
            int unitCount,
            int extractedCharCount,
            List<String> unitBoundaries,
            List<String> warnings,
            Instant createdAt) {
    }

    public record AiCourseGenerationStatusResponse(
            UUID jobId,
            UUID courseId,
            UUID courseVersionId,
            String jobScope,
            UUID targetChapterId,
            String status,
            String currentStage,
            String stageMessage,
            int chaptersPlanned,
            int chaptersCompleted,
            String courseLanguage,
            String difficultyLevel,
            String programmingLanguage,
            boolean useUploadedDocuments,
            boolean useOnlineMaterials,
            String providerName,
            String errorCategory,
            String errorMessage,
            String onlineRetrievalLimitationNotice,
            List<AiGenerationJobSourceResponse> sources,
            Instant createdAt,
            Instant updatedAt,
            Instant completedAt) {
    }

    public record ReviewStudioMaterialDto(
            UUID id,
            UUID lessonId,
            int materialOrder,
            String materialType,
            String title,
            String contentUrl,
            String contentText,
            String sourceFilename,
            String sourceReference,
            String verificationStatus,
            Instant createdAt,
            Instant updatedAt) {
    }

    public record ReviewStudioLessonDto(
            UUID id,
            UUID chapterId,
            int lessonOrder,
            String title,
            String contentMarkdown,
            List<String> learningObjectives,
            String reviewStatus,
            String reviewNotes,
            Instant reviewedAt,
            List<ReviewStudioMaterialDto> materials,
            Instant createdAt,
            Instant updatedAt) {
    }

    public record ReviewStudioCodingCaseDto(
            UUID id,
            UUID problemId,
            int caseOrder,
            boolean isPublic,
            String inputData,
            String expectedOutput,
            int weight,
            Instant createdAt) {
    }

    public record ReviewStudioCodingValidationCaseResultDto(
            int caseOrder,
            boolean isPublic,
            String outcome,
            String actualOutputExcerpt,
            String errorExcerpt,
            Integer durationMs) {
    }

    public record ReviewStudioCodingProblemDto(
            UUID id,
            UUID chapterId,
            String title,
            String promptMarkdown,
            String inputFormat,
            String outputFormat,
            String constraintsText,
            String difficulty,
            String starterCode,
            String referenceSolutionCode,
            int passingScorePercent,
            int timeLimitMs,
            int memoryLimitMb,
            String validationStatus,
            String validationStage,
            String lastValidationSummary,
            Instant lastValidatedAt,
            List<ReviewStudioCodingCaseDto> publicTestCases,
            List<ReviewStudioCodingCaseDto> hiddenTestCases,
            List<ReviewStudioCodingValidationCaseResultDto> latestValidationResults,
            Instant createdAt,
            Instant updatedAt,
            String latestSubmissionStatus,
            String executionJobStatus,
            boolean workerUnavailable) {
        public ReviewStudioCodingProblemDto(
                UUID id,
                UUID chapterId,
                String title,
                String promptMarkdown,
                String inputFormat,
                String outputFormat,
                String constraintsText,
                String difficulty,
                String starterCode,
                String referenceSolutionCode,
                int passingScorePercent,
                int timeLimitMs,
                int memoryLimitMb,
                String validationStatus,
                String validationStage,
                String lastValidationSummary,
                Instant lastValidatedAt,
                List<ReviewStudioCodingCaseDto> publicTestCases,
                List<ReviewStudioCodingCaseDto> hiddenTestCases,
                List<ReviewStudioCodingValidationCaseResultDto> latestValidationResults,
                Instant createdAt,
                Instant updatedAt) {
            this(id, chapterId, title, promptMarkdown, inputFormat, outputFormat, constraintsText,
                    difficulty, starterCode, referenceSolutionCode, passingScorePercent, timeLimitMs,
                    memoryLimitMb, validationStatus, validationStage, lastValidationSummary, lastValidatedAt,
                    publicTestCases, hiddenTestCases, latestValidationResults, createdAt, updatedAt,
                    null, null, false);
        }
    }

    public record ReviewStudioAssessmentDto(
            UUID id,
            UUID courseVersionId,
            UUID chapterId,
            String assessmentType,
            String title,
            String instructionsMarkdown,
            int passingScorePercent,
            boolean isRequired,
            boolean isActive,
            String reviewStatus,
            String reviewNotes,
            Instant reviewedAt,
            UUID codingProblemId,
            ReviewStudioCodingProblemDto codingProblem,
            List<CourseStudioDtos.QuestionResponse> questions,
            Instant createdAt,
            Instant updatedAt) {
    }

    public record ReviewStudioChapterDto(
            UUID id,
            UUID courseVersionId,
            UUID lineageId,
            int chapterOrder,
            String title,
            String summary,
            List<String> learningObjectives,
            List<String> topicsCovered,
            Integer estimatedLearningMinutes,
            String reviewStatus,
            String reviewNotes,
            Instant reviewedAt,
            List<ReviewStudioLessonDto> lessons,
            List<ReviewStudioAssessmentDto> assessments,
            List<String> warnings,
            Instant createdAt,
            Instant updatedAt) {
    }

    public record ReviewStudioSummaryCountsDto(
            int chaptersTotal,
            int chaptersReviewed,
            int chaptersApproved,
            int chaptersChangesRequired,
            int lessonsTotal,
            int lessonsApproved,
            int materialsTotal,
            int quizzesTotal,
            int quizzesApproved,
            int mcqQuestionsTotal,
            int codingTotal,
            int codingApproved,
            int codingValidated) {
    }

    public record PublicationCheckItemDto(
            String key,
            String label,
            boolean satisfied,
            String detail) {
    }

    public record PublicationChecklistDto(
            boolean canPublish,
            List<String> blockingReasons,
            List<String> warnings,
            List<PublicationCheckItemDto> checks) {
    }

    public record ReviewStudioWorkspaceResponse(
            CourseStudioDtos.CourseSummaryResponse course,
            CourseStudioDtos.CourseVersionResponse version,
            AiCourseGenerationStatusResponse latestGenerationJob,
            ReviewStudioSummaryCountsDto summary,
            PublicationChecklistDto checklist,
            List<ReviewStudioChapterDto> chapters) {
    }

    public record UpdateChapterReviewRequest(
            @NotBlank @Size(max = 255) String title,
            @Size(max = 10000) String summary,
            List<@NotBlank @Size(max = 500) String> learningObjectives,
            List<@NotBlank @Size(max = 300) String> topicsCovered,
            @Min(1) @Max(10000) Integer estimatedLearningMinutes,
            @NotBlank @Size(max = 30) String reviewStatus,
            @Size(max = 1000) String reviewNotes) {
        public UpdateChapterReviewRequest {
            title = title != null ? title.trim() : null;
            reviewStatus = reviewStatus != null ? reviewStatus.trim().toUpperCase() : null;
        }
    }

    public record UpdateLessonReviewRequest(
            @NotBlank @Size(max = 255) String title,
            @NotBlank @Size(max = 50000) String contentMarkdown,
            List<@NotBlank @Size(max = 500) String> learningObjectives,
            @NotBlank @Size(max = 30) String reviewStatus,
            @Size(max = 1000) String reviewNotes) {
        public UpdateLessonReviewRequest {
            title = title != null ? title.trim() : null;
            reviewStatus = reviewStatus != null ? reviewStatus.trim().toUpperCase() : null;
        }
    }

    public record SaveMaterialMetadataRequest(
            @NotBlank @Size(max = 30) String materialType,
            @NotBlank @Size(max = 255) String title,
            @Size(max = 2048) String contentUrl,
            @Size(max = 20000) String contentText,
            @Size(max = 255) String sourceFilename,
            @Size(max = 255) String sourceReference,
            @Size(max = 30) String verificationStatus) {
        public SaveMaterialMetadataRequest {
            materialType = materialType != null ? materialType.trim().toUpperCase() : null;
            title = title != null ? title.trim() : null;
            contentUrl = contentUrl != null && !contentUrl.isBlank() ? contentUrl.trim() : null;
            verificationStatus = verificationStatus != null && !verificationStatus.isBlank()
                    ? verificationStatus.trim().toUpperCase()
                    : null;
        }
    }

    public record UpdateAssessmentReviewRequest(
            @NotBlank @Size(max = 255) String title,
            @Size(max = 20000) String instructionsMarkdown,
            @NotNull @Min(1) @Max(100) Integer passingScorePercent,
            @NotBlank @Size(max = 30) String reviewStatus,
            @Size(max = 1000) String reviewNotes) {
        public UpdateAssessmentReviewRequest {
            title = title != null ? title.trim() : null;
            reviewStatus = reviewStatus != null ? reviewStatus.trim().toUpperCase() : null;
        }
    }

    public record FullMcqOptionRequest(
            @NotBlank @Size(max = 4000) String optionText,
            @NotNull Boolean isCorrect) {
        public FullMcqOptionRequest {
            optionText = optionText != null ? optionText.trim() : null;
        }
    }

    public record SaveFullMcqQuestionRequest(
            @NotBlank @Size(max = 20000) String promptMarkdown,
            @NotBlank @Size(max = 10000) String explanationMarkdown,
            @Size(max = 20) String difficulty,
            @NotNull @DecimalMin("0.01") BigDecimal points,
            Boolean isActive,
            @Valid @NotEmpty @Size(min = 4, max = 4) List<FullMcqQuestionOptionSafe> options) {
    }

    public record FullMcqQuestionOptionSafe(
            @NotBlank @Size(max = 4000) String optionText,
            @NotNull Boolean isCorrect) {
        public FullMcqQuestionOptionSafe {
            optionText = optionText != null ? optionText.trim() : null;
        }
    }

    public record SaveCodingTestCaseItemRequest(
            @NotNull Boolean isPublic,
            @NotNull @Size(max = 65536) String inputData,
            @NotBlank @Size(max = 65536) String expectedOutput,
            @NotNull @Min(1) @Max(1000) Integer weight) {
    }

    public record SaveFullCodingProblemRequest(
            @NotBlank @Size(max = 200) String title,
            @NotBlank @Size(max = 30000) String promptMarkdown,
            @NotBlank @Size(max = 5000) String inputFormat,
            @NotBlank @Size(max = 5000) String outputFormat,
            @NotBlank @Size(max = 5000) String constraintsText,
            @Size(max = 20) String difficulty,
            @NotBlank @Size(max = 65536) String starterCode,
            @NotBlank @Size(max = 65536) String referenceSolutionCode,
            @NotNull @Min(1) @Max(100) Integer passingScorePercent,
            @NotNull @Min(500) @Max(2000) Integer timeLimitMs,
            @NotNull @Min(128) @Max(512) Integer memoryLimitMb,
            @Valid @NotEmpty List<SaveCodingTestCaseItemRequest> publicTestCases,
            @Valid @NotEmpty List<SaveCodingTestCaseItemRequest> hiddenTestCases) {
        public SaveFullCodingProblemRequest {
            title = title != null ? title.trim() : null;
            difficulty = difficulty != null ? difficulty.trim().toUpperCase() : "MEDIUM";
        }
    }

    public record CodingValidationStatusResponse(
            UUID problemId,
            String validationStatus,
            String validationStage,
            String lastValidationSummary,
            Instant lastValidatedAt,
            String latestSubmissionStatus,
            String compilerOutput,
            Integer passedCount,
            Integer totalCount,
            List<ReviewStudioCodingValidationCaseResultDto> caseResults,
            String executionJobStatus,
            boolean workerUnavailable) {
        public CodingValidationStatusResponse(
                UUID problemId,
                String validationStatus,
                String validationStage,
                String lastValidationSummary,
                Instant lastValidatedAt,
                String latestSubmissionStatus,
                String compilerOutput,
                Integer passedCount,
                Integer totalCount,
                List<ReviewStudioCodingValidationCaseResultDto> caseResults) {
            this(problemId, validationStatus, validationStage, lastValidationSummary, lastValidatedAt,
                    latestSubmissionStatus, compilerOutput, passedCount, totalCount, caseResults, null, false);
        }
    }

    public record CreateCodingRepairProposalRequest(
            @NotBlank @Size(max = 30) String correctionScope,
            @Size(max = 4000) String instruction) {
        public CreateCodingRepairProposalRequest {
            correctionScope = correctionScope == null ? null : correctionScope.trim().toUpperCase(Locale.ROOT);
            instruction = instruction == null || instruction.isBlank() ? null : instruction.trim();
        }
    }

    public record CreateManualCodingRepairProposalRequest(
            @NotBlank @Size(max = 30) String correctionScope,
            @NotNull @Valid SaveFullCodingProblemRequest assessment) {
        public CreateManualCodingRepairProposalRequest {
            correctionScope = correctionScope == null ? null : correctionScope.trim().toUpperCase(Locale.ROOT);
        }
    }

    public record AcceptCodingRepairProposalRequest(@NotNull Instant expectedUpdatedAt) { }

    public record RebaseCodingRepairProposalRequest(
            @NotNull Instant expectedUpdatedAt,
            java.util.Map<String, String> conflictResolutions) { }

    public record CodingRepairProposalDto(
            UUID id, UUID problemId, String correctionScope, String source, String status,
            Instant baseUpdatedAt, SaveFullCodingProblemRequest proposedAssessment, List<String> changedFields,
            UUID createdByUserId, Instant createdAt, UUID resolvedByUserId, Instant resolvedAt,
            Long baseRevisionNumber, Long currentRevisionNumber,
            SaveFullCodingProblemRequest baseAssessment,
            com.assessment.platform.service.AssessmentThreeWayMerge.ConflictReport conflictReport) {
        public CodingRepairProposalDto(
                UUID id, UUID problemId, String correctionScope, String source, String status,
                Instant baseUpdatedAt, SaveFullCodingProblemRequest proposedAssessment, List<String> changedFields,
                UUID createdByUserId, Instant createdAt, UUID resolvedByUserId, Instant resolvedAt) {
            this(id, problemId, correctionScope, source, status, baseUpdatedAt, proposedAssessment,
                    changedFields, createdByUserId, createdAt, resolvedByUserId, resolvedAt,
                    null, null, null, null);
        }
    }

    public record AssessmentRevisionDto(
            UUID id, UUID assessmentId, String assessmentType, long revisionNumber, String source,
            List<String> changedFields, UUID actorUserId, Instant createdAt,
            com.assessment.platform.service.AssessmentThreeWayMerge.AssessmentSnapshot snapshot) { }

    public record AssessmentRepairProposalDto(
            UUID id, UUID assessmentId, String source, String status,
            long baseRevisionNumber, long currentRevisionNumber,
            Instant baseUpdatedAt, Instant currentUpdatedAt,
            com.assessment.platform.service.AssessmentThreeWayMerge.AssessmentSnapshot baseAssessment,
            com.assessment.platform.service.AssessmentThreeWayMerge.AssessmentSnapshot proposedAssessment,
            List<String> changedFields,
            com.assessment.platform.service.AssessmentThreeWayMerge.ConflictReport conflictReport,
            UUID createdByUserId, Instant createdAt, UUID resolvedByUserId, Instant resolvedAt) { }

    public record CreateManualAssessmentRepairProposalRequest(
            @NotNull com.assessment.platform.service.AssessmentThreeWayMerge.AssessmentSnapshot assessment) { }

    public record AcceptAssessmentRepairProposalRequest(
            @NotNull Instant expectedUpdatedAt,
            java.util.Map<String, String> conflictResolutions) { }

    public record CodingAssessmentRevisionDto(UUID id, UUID problemId, int revisionNumber, String source,
            List<String> changedFields, String validationStatus, String approvalStatus, UUID actorUserId,
            Instant createdAt, SaveFullCodingProblemRequest assessment) { }

    public record RegenerateChapterRequest(
            @Size(max = 500) String feedback) {
    }
}
