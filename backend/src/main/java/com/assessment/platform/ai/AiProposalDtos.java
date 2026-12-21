package com.assessment.platform.ai;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

public final class AiProposalDtos {

    private AiProposalDtos() {
    }

    /**
     * Curriculum-only generation input. Never carries student identities, attempts, or grades.
     */
    public record AiGenerationContext(
            UUID courseVersionId,
            String courseCode,
            String courseTitle,
            String sourceType,
            String sourceTitle,
            String sourceText,
            Integer existingChapterCount) {
    }

    public record ChapterProposalPayload(
            String title,
            Integer chapterOrder,
            String summary,
            List<String> learningObjectives) {
    }

    public record CourseProposalSpec(List<ChapterProposalPayload> chapters) {
    }

    public record SuggestedMaterialPayload(
            String materialType,
            String title,
            String contentUrl,
            String contentText) {
    }

    public record LessonProposalPayload(
            String title,
            String contentMarkdown,
            List<String> learningObjectives,
            List<SuggestedMaterialPayload> suggestedMaterials) {
    }

    public record LessonProposalSpec(List<LessonProposalPayload> lessons) {
    }

    public record McqOptionPayload(
            String optionText,
            Boolean isCorrect) {
    }

    public record McqProposalPayload(
            String questionType,
            String promptMarkdown,
            List<McqOptionPayload> options,
            Boolean partialCreditEnabled,
            String explanationMarkdown,
            String difficulty,
            String topicTag,
            BigDecimal points) {
    }

    public record McqProposalSet(List<McqProposalPayload> questions) {
    }

    public record CodingTestCasePayload(
            String inputData,
            String expectedOutput,
            Integer weight) {
    }

    public record CodingProposalPayload(
            String title,
            String promptMarkdown,
            String inputFormat,
            String outputFormat,
            String constraints,
            String starterCode,
            Integer passingScorePercent,
            Integer timeLimitMs,
            Integer memoryLimitMb,
            List<CodingTestCasePayload> publicTestCases,
            List<CodingTestCasePayload> hiddenTestCases) {
    }

    public record CodingProposalSpec(List<CodingProposalPayload> problems) {
    }

    public record GeneratedProposalBundle(
            List<ChapterProposalPayload> chapters,
            List<LessonProposalPayload> lessons,
            List<McqProposalPayload> questions,
            List<CodingProposalPayload> codingProblems) {
    }

    public record ValidatedProposalRecord(
            String proposalType,
            String payloadJson,
            String sourceTrace) {
    }

    public record StudyMaterialContext(
            String filename,
            String sourceType,
            String sourceTitle,
            String extractedText,
            int unitCount) {
    }

    public record CourseGenerationContext(
            UUID courseVersionId,
            String courseCode,
            String courseTitle,
            String courseDescription,
            String syllabusFilename,
            String syllabusSourceType,
            String syllabusText,
            List<StudyMaterialContext> studyMaterials,
            String courseLanguage,
            String difficultyLevel,
            String programmingLanguage,
            boolean useUploadedDocuments,
            boolean useOnlineMaterials) {
    }

    public record BlueprintChapterPayload(
            Integer chapterOrder,
            String title,
            String summary,
            List<String> learningObjectives,
            List<String> topicsCovered,
            Integer estimatedLearningMinutes,
            String sourceTrace) {
    }

    public record CourseBlueprintSpec(List<BlueprintChapterPayload> chapters) {
    }

    public record RichMaterialPayload(
            String materialType,
            String title,
            String contentUrl,
            String contentText,
            String sourceFilename,
            String sourceReference,
            String verificationStatus) {
    }

    public record RichLessonPayload(
            String title,
            String contentMarkdown,
            List<String> learningObjectives,
            List<RichMaterialPayload> materials) {
    }

    public record RichCodingAssessmentPayload(
            String title,
            String promptMarkdown,
            String inputFormat,
            String outputFormat,
            String constraints,
            String difficulty,
            String starterCode,
            String referenceSolutionCode,
            Integer passingScorePercent,
            Integer timeLimitMs,
            Integer memoryLimitMb,
            List<CodingTestCasePayload> publicTestCases,
            List<CodingTestCasePayload> hiddenTestCases) {
    }

    public record ChapterContentSpec(
            List<RichLessonPayload> lessons,
            List<McqProposalPayload> questions,
            RichCodingAssessmentPayload codingAssessment) {
    }

    public record ChapterGenerationContext(
            UUID courseVersionId,
            String courseCode,
            String courseTitle,
            BlueprintChapterPayload targetChapter,
            List<String> allChapterTitles,
            String syllabusExcerpt,
            List<StudyMaterialContext> studyMaterials,
            String courseLanguage,
            String difficultyLevel,
            String programmingLanguage,
            boolean useUploadedDocuments,
            boolean useOnlineMaterials,
            int mcqTargetCount,
            String regenerationFeedback) {
    }

    /** Deliberately narrow context for an Admin-requested assessment repair. */
    public record CodingRepairContext(
            String courseCode,
            String chapterObjectives,
            String correctionScope,
            String instruction,
            RichCodingAssessmentPayload assessment,
            String diagnostics) {
    }
}
