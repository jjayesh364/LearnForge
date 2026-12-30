package com.assessment.platform.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public final class StudentLearningDtos {

    private StudentLearningDtos() {
    }

    public record SubmitQuizAttemptRequest(
            @NotNull UUID attemptKey,
            @NotNull Map<UUID, List<UUID>> answers) {
    }

    public record SubmitCodingRequest(
            @NotBlank @Size(max = 255) String fileName,
            @NotBlank String sourceCode,
            @NotNull UUID idempotencyKey) {
        public SubmitCodingRequest {
            fileName = fileName != null ? fileName.trim() : null;
        }
    }

    public record StudentOfferingSummaryResponse(
            UUID offeringId,
            UUID courseId,
            String courseCode,
            String courseTitle,
            String offeringTitle,
            String academicTerm,
            String offeringStatus,
            UUID offeringVersionId,
            UUID courseVersionId,
            Integer versionNumber,
            String courseVersionStatus,
            UUID enrollmentId,
            String enrollmentStatus,
            Instant enrolledAt,
            Instant endedAt,
            String endedReason,
            int totalChapters,
            int unlockedChapters,
            Instant nextDeadlineAt,
            boolean accessibleForLearning) {
    }

    public record StudentChapterDeadlineResponse(
            UUID id,
            Instant dueAt,
            boolean blockAfterDeadline) {
    }

    public record StudentAssessmentSummaryResponse(
            UUID assessmentId,
            UUID chapterId,
            UUID courseVersionId,
            String assessmentType,
            String title,
            String instructionsMarkdown,
            int passingScorePercent,
            boolean required,
            boolean active,
            UUID codingProblemId,
            int attemptCount,
            Integer bestEffectiveScorePercent,
            Boolean passedEffectively,
            String latestCodingStatus) {
    }

    public record StudentWorkspaceChapterResponse(
            UUID chapterId,
            UUID courseVersionId,
            UUID lineageId,
            int chapterOrder,
            String title,
            String summary,
            boolean unlocked,
            Instant unlockedAt,
            String unlockReason,
            StudentChapterDeadlineResponse deadline,
            List<StudentAssessmentSummaryResponse> assessments) {
    }

    public record StudentWorkspaceResponse(
            StudentOfferingSummaryResponse offering,
            int completedChapters,
            int totalChapters,
            List<StudentWorkspaceChapterResponse> chapters) {
    }

    public record StudentMaterialResponse(
            UUID id,
            UUID lessonId,
            int materialOrder,
            String materialType,
            String title,
            String contentUrl,
            String contentText) {
    }

    public record StudentLessonResponse(
            UUID id,
            UUID chapterId,
            int lessonOrder,
            String title,
            String contentMarkdown,
            List<StudentMaterialResponse> materials) {
    }

    public record StudentPublicTestCaseResponse(
            UUID id,
            UUID problemId,
            int caseOrder,
            String inputData,
            String expectedOutput,
            int weight) {
    }

    public record StudentCodingProblemResponse(
            UUID id,
            UUID chapterId,
            String title,
            String promptMarkdown,
            String starterCode,
            int passingScorePercent,
            int timeLimitMs,
            int memoryLimitMb,
            List<StudentPublicTestCaseResponse> publicTestCases) {
    }

    public record StudentChapterCodingAssessmentResponse(
            UUID assessmentId,
            UUID chapterId,
            String title,
            String instructionsMarkdown,
            int passingScorePercent,
            boolean required,
            boolean active,
            StudentCodingProblemResponse problem,
            StudentCodingSubmissionSummaryResponse latestSubmission) {
    }

    public record StudentChapterDetailResponse(
            UUID offeringId,
            UUID offeringVersionId,
            UUID courseVersionId,
            UUID chapterId,
            UUID lineageId,
            int chapterOrder,
            String title,
            String summary,
            boolean unlocked,
            Instant unlockedAt,
            String unlockReason,
            StudentChapterDeadlineResponse deadline,
            List<StudentLessonResponse> lessons,
            List<StudentAssessmentSummaryResponse> quizzes,
            List<StudentChapterCodingAssessmentResponse> codingAssessments) {
    }

    public record StudentQuizOptionResponse(
            UUID id,
            UUID questionId,
            int optionOrder,
            String optionText) {
    }

    public record StudentQuizQuestionResponse(
            UUID id,
            UUID assessmentId,
            int questionOrder,
            String questionType,
            String promptMarkdown,
            BigDecimal points,
            List<StudentQuizOptionResponse> options) {
    }

    public record StudentAttemptAdjustmentResponse(
            UUID id,
            int previousScorePercent,
            int newScorePercent,
            boolean previousPassed,
            boolean newPassed,
            String adjustmentReason,
            Instant adjustedAt) {
    }

    public record StudentQuizAttemptSummaryResponse(
            UUID id,
            UUID assessmentId,
            UUID offeringId,
            UUID offeringVersionId,
            UUID enrollmentId,
            UUID attemptKey,
            String status,
            BigDecimal rawScore,
            BigDecimal maxScore,
            int scorePercent,
            boolean passed,
            int effectiveScorePercent,
            boolean effectivePassed,
            Instant adjustedAt,
            String adjustmentReason,
            Instant startedAt,
            Instant submittedAt) {
    }

    public record StudentQuizDetailResponse(
            UUID offeringId,
            UUID offeringVersionId,
            UUID courseVersionId,
            UUID chapterId,
            UUID assessmentId,
            String title,
            String instructionsMarkdown,
            int passingScorePercent,
            boolean required,
            boolean active,
            boolean canSubmit,
            StudentChapterDeadlineResponse deadline,
            List<StudentQuizQuestionResponse> questions,
            List<StudentQuizAttemptSummaryResponse> attemptHistory) {
    }

    public record StudentAttemptAnswerResultResponse(
            UUID id,
            UUID attemptId,
            UUID questionId,
            List<UUID> selectedOptionIds,
            BigDecimal questionPoints,
            BigDecimal earnedPoints,
            boolean fullyCorrect,
            Instant answeredAt) {
    }

    public record StudentChapterUnlockResponse(
            UUID offeringId,
            UUID chapterId,
            boolean unlocked,
            Instant unlockedAt,
            String reasonCode) {
    }

    public record StudentQuizAttemptResultResponse(
            UUID id,
            UUID assessmentId,
            UUID chapterId,
            UUID courseVersionId,
            UUID offeringId,
            UUID offeringVersionId,
            UUID enrollmentId,
            UUID attemptKey,
            String status,
            BigDecimal rawScore,
            BigDecimal maxScore,
            int scorePercent,
            boolean passed,
            int effectiveScorePercent,
            boolean effectivePassed,
            Instant startedAt,
            Instant submittedAt,
            List<StudentAttemptAdjustmentResponse> adjustments,
            List<StudentAttemptAnswerResultResponse> answers,
            StudentChapterUnlockResponse nextChapterUnlock) {
    }

    public record StudentPublicTestCaseResultResponse(
            UUID id,
            UUID submissionId,
            UUID testCaseId,
            int caseOrder,
            String outcome,
            boolean passed,
            Integer executionTimeMs,
            String actualOutputExcerpt,
            String errorExcerpt) {
    }

    public record StudentCodingSubmissionSummaryResponse(
            UUID id,
            UUID assessmentId,
            UUID problemId,
            UUID offeringId,
            UUID offeringVersionId,
            UUID enrollmentId,
            String fileName,
            String status,
            int scorePercent,
            boolean passed,
            String compilerOutput,
            Instant submittedAt,
            Instant startedAt,
            Instant completedAt,
            String sourceCode) {
    }

    public record StudentCodingSubmissionDetailResponse(
            UUID id,
            UUID assessmentId,
            UUID problemId,
            UUID offeringId,
            UUID offeringVersionId,
            UUID enrollmentId,
            String fileName,
            String status,
            int scorePercent,
            boolean passed,
            String compilerOutput,
            Instant submittedAt,
            Instant startedAt,
            Instant completedAt,
            String sourceCode,
            List<StudentPublicTestCaseResultResponse> publicTestCaseResults,
            StudentChapterUnlockResponse nextChapterUnlock) {
    }

    public record CodingAssessmentSubmissionsResponse(
            UUID offeringId,
            UUID offeringVersionId,
            UUID assessmentId,
            UUID chapterId,
            String title,
            String instructionsMarkdown,
            int passingScorePercent,
            boolean required,
            boolean active,
            boolean canSubmit,
            StudentChapterDeadlineResponse deadline,
            StudentCodingProblemResponse problem,
            List<StudentCodingSubmissionDetailResponse> submissions,
            StudentChapterUnlockResponse nextChapterUnlock) {
    }

    public record CancelCodingSubmissionResponse(
            boolean cancelledOrSignalled,
            StudentCodingSubmissionDetailResponse submission) {
    }

    public record RunCodingRequest(
            String fileName,
            String sourceCode,
            String stdin) {
    }

    public record StudentCodingRunResponse(
            String status,
            String stdout,
            String stderr,
            Integer exitCode,
            Integer executionTimeMs,
            Double memoryKb,
            boolean outputTruncated,
            boolean timedOut,
            boolean memoryExceeded,
            String message) {
    }
}
