package com.assessment.platform.ai;

/**
 * Replaceable backend abstraction for AI-assisted curriculum and assessment proposal generation.
 */
public interface AiProvider {

    String providerName();

    AiProposalDtos.CourseProposalSpec generateCourseProposals(AiProposalDtos.AiGenerationContext context);

    AiProposalDtos.LessonProposalSpec generateLessonProposals(AiProposalDtos.AiGenerationContext context);

    AiProposalDtos.McqProposalSet generateMcqQuestions(AiProposalDtos.AiGenerationContext context);

    AiProposalDtos.CodingProposalSpec generateCodingAssessment(AiProposalDtos.AiGenerationContext context);

    default AiProposalDtos.GeneratedProposalBundle generateCurriculumBundle(AiProposalDtos.AiGenerationContext context) {
        AiProposalDtos.CourseProposalSpec course = generateCourseProposals(context);
        AiProposalDtos.LessonProposalSpec lessons = generateLessonProposals(context);
        AiProposalDtos.McqProposalSet mcqs = generateMcqQuestions(context);
        AiProposalDtos.CodingProposalSpec coding = generateCodingAssessment(context);
        return new AiProposalDtos.GeneratedProposalBundle(
                course.chapters(),
                lessons.lessons(),
                mcqs.questions(),
                coding.problems());
    }

    default AiProposalDtos.CourseBlueprintSpec generateCourseBlueprint(AiProposalDtos.CourseGenerationContext context) {
        throw new UnsupportedOperationException("Course blueprint generation is not implemented by " + providerName());
    }

    default AiProposalDtos.ChapterContentSpec generateChapterContent(AiProposalDtos.ChapterGenerationContext context) {
        throw new UnsupportedOperationException("Chapter content generation is not implemented by " + providerName());
    }

    default AiProposalDtos.RichCodingAssessmentPayload generateCodingRepair(
            AiProposalDtos.CodingRepairContext context) {
        throw new UnsupportedOperationException("Coding repair generation is not implemented by " + providerName());
    }
}
