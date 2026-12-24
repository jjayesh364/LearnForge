package com.assessment.platform.ai;

import com.assessment.platform.dto.CourseStudioDtos;
import com.assessment.platform.exception.InvalidOperationException;
import com.assessment.platform.service.StudioValidationSupport;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Strict schema and domain validator for AI-generated and Admin-edited curriculum proposals.
 * Never silently substitutes missing or invalid data with generic fallbacks.
 */
public final class AiProposalValidator {

    private static final Set<String> DIFFICULTIES = Set.of("EASY", "MEDIUM", "HARD");
    private static final int MAX_TEST_CASE_BYTES = 65_536;
    private static final Pattern PUBLIC_TYPE_DECL = Pattern.compile(
            "(?m)^\\s*public\\s+(?:class|interface|enum|record)\\s+([A-Za-z_$][A-Za-z0-9_$]*)\\b");
    private static final Pattern PACKAGE_DECL = Pattern.compile("(?m)^\\s*package\\s+[a-zA-Z_]");

    private AiProposalValidator() {
    }

    public static ObjectMapper strictMapper(ObjectMapper base) {
        return base.copy()
                .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, true);
    }

    public static AiProposalDtos.CourseProposalSpec parseAndValidateCourseSpec(
            String rawJson,
            ObjectMapper objectMapper) {
        AiProposalDtos.CourseProposalSpec spec = readJson(
                rawJson, AiProposalDtos.CourseProposalSpec.class, objectMapper);
        if (spec.chapters() == null || spec.chapters().isEmpty()) {
            throw invalid("AI course proposal must include at least one chapter.");
        }
        List<AiProposalDtos.ChapterProposalPayload> validated = new ArrayList<>();
        Set<Integer> seenOrders = new HashSet<>();
        for (AiProposalDtos.ChapterProposalPayload chapter : spec.chapters()) {
            AiProposalDtos.ChapterProposalPayload clean = validateChapterProposal(chapter);
            if (!seenOrders.add(clean.chapterOrder())) {
                throw invalid("AI course proposal contains duplicate chapterOrder: " + clean.chapterOrder());
            }
            validated.add(clean);
        }
        return new AiProposalDtos.CourseProposalSpec(validated);
    }

    public static AiProposalDtos.LessonProposalSpec parseAndValidateLessonSpec(
            String rawJson,
            ObjectMapper objectMapper) {
        AiProposalDtos.LessonProposalSpec spec = readJson(
                rawJson, AiProposalDtos.LessonProposalSpec.class, objectMapper);
        if (spec.lessons() == null || spec.lessons().isEmpty()) {
            throw invalid("AI lesson proposal must include at least one lesson.");
        }
        List<AiProposalDtos.LessonProposalPayload> validated = new ArrayList<>();
        for (AiProposalDtos.LessonProposalPayload lesson : spec.lessons()) {
            validated.add(validateLessonProposal(lesson));
        }
        return new AiProposalDtos.LessonProposalSpec(validated);
    }

    public static AiProposalDtos.McqProposalSet parseAndValidateMcqSet(
            String rawJson,
            ObjectMapper objectMapper) {
        AiProposalDtos.McqProposalSet set = readJson(
                rawJson, AiProposalDtos.McqProposalSet.class, objectMapper);
        if (set.questions() == null || set.questions().isEmpty()) {
            throw invalid("AI MCQ proposal set must include at least one question.");
        }
        List<AiProposalDtos.McqProposalPayload> validated = new ArrayList<>();
        for (AiProposalDtos.McqProposalPayload q : set.questions()) {
            validated.add(validateMcqProposal(q));
        }
        return new AiProposalDtos.McqProposalSet(validated);
    }

    public static AiProposalDtos.CodingProposalSpec parseAndValidateCodingSpec(
            String rawJson,
            ObjectMapper objectMapper) {
        AiProposalDtos.CodingProposalSpec spec = readJson(
                rawJson, AiProposalDtos.CodingProposalSpec.class, objectMapper);
        if (spec.problems() == null || spec.problems().isEmpty()) {
            throw invalid("AI coding assessment proposal must include at least one coding problem.");
        }
        List<AiProposalDtos.CodingProposalPayload> validated = new ArrayList<>();
        for (AiProposalDtos.CodingProposalPayload p : spec.problems()) {
            validated.add(validateCodingProposal(p));
        }
        return new AiProposalDtos.CodingProposalSpec(validated);
    }

    public static AiProposalDtos.GeneratedProposalBundle parseAndValidateBundle(
            String rawJson,
            ObjectMapper objectMapper) {
        AiProposalDtos.GeneratedProposalBundle raw = readJson(
                rawJson, AiProposalDtos.GeneratedProposalBundle.class, objectMapper);
        if (raw.chapters() == null || raw.chapters().isEmpty()) {
            throw invalid("AI bundle must include at least one chapter proposal.");
        }
        if (raw.lessons() == null || raw.lessons().isEmpty()) {
            throw invalid("AI bundle must include at least one lesson proposal.");
        }
        if (raw.questions() == null || raw.questions().isEmpty()) {
            throw invalid("AI bundle must include at least one MCQ proposal.");
        }
        if (raw.codingProblems() == null || raw.codingProblems().isEmpty()) {
            throw invalid("AI bundle must include at least one Java coding proposal.");
        }

        List<AiProposalDtos.ChapterProposalPayload> chapters = new ArrayList<>();
        Set<Integer> chapterOrders = new HashSet<>();
        for (AiProposalDtos.ChapterProposalPayload c : raw.chapters()) {
            AiProposalDtos.ChapterProposalPayload clean = validateChapterProposal(c);
            if (!chapterOrders.add(clean.chapterOrder())) {
                throw invalid("AI bundle contains duplicate chapterOrder: " + clean.chapterOrder());
            }
            chapters.add(clean);
        }
        List<AiProposalDtos.LessonProposalPayload> lessons = raw.lessons().stream()
                .map(AiProposalValidator::validateLessonProposal)
                .toList();
        List<AiProposalDtos.McqProposalPayload> questions = raw.questions().stream()
                .map(AiProposalValidator::validateMcqProposal)
                .toList();
        List<AiProposalDtos.CodingProposalPayload> coding = raw.codingProblems().stream()
                .map(AiProposalValidator::validateCodingProposal)
                .toList();

        return new AiProposalDtos.GeneratedProposalBundle(chapters, lessons, questions, coding);
    }

    private static final Pattern PAGE_MARKER = Pattern.compile("(?m)^Page\\s+(\\d+):");
    private static final Pattern SLIDE_MARKER = Pattern.compile("(?m)^Slide\\s+(\\d+):");

    public static List<AiProposalDtos.ValidatedProposalRecord> toValidatedProposalRecords(
            AiProposalDtos.GeneratedProposalBundle bundle,
            ObjectMapper objectMapper) {
        return toValidatedProposalRecords(bundle, null, objectMapper);
    }

    public static List<AiProposalDtos.ValidatedProposalRecord> toValidatedProposalRecords(
            AiProposalDtos.GeneratedProposalBundle bundle,
            AiProposalDtos.AiGenerationContext context,
            ObjectMapper objectMapper) {
        List<String> provenanceUnits = extractProvenanceUnits(context);
        List<AiProposalDtos.ValidatedProposalRecord> records = new ArrayList<>();
        int idx = 0;
        int section = 1;
        for (AiProposalDtos.ChapterProposalPayload chapter : bundle.chapters()) {
            String unitPrefix = provenanceUnits.isEmpty()
                    ? ""
                    : provenanceUnits.get(idx % provenanceUnits.size()) + ";";
            records.add(new AiProposalDtos.ValidatedProposalRecord(
                    "CHAPTER_OUTLINE", writeJson(chapter, objectMapper), unitPrefix + "source:chapter=" + section++));
            idx++;
        }
        int lessonIdx = 1;
        for (AiProposalDtos.LessonProposalPayload lesson : bundle.lessons()) {
            String unitPrefix = provenanceUnits.isEmpty()
                    ? ""
                    : provenanceUnits.get(idx % provenanceUnits.size()) + ";";
            records.add(new AiProposalDtos.ValidatedProposalRecord(
                    "LESSON_OUTLINE", writeJson(lesson, objectMapper), unitPrefix + "source:lesson=" + lessonIdx++));
            idx++;
        }
        int mcqIdx = 1;
        for (AiProposalDtos.McqProposalPayload q : bundle.questions()) {
            String unitPrefix = provenanceUnits.isEmpty()
                    ? ""
                    : provenanceUnits.get(idx % provenanceUnits.size()) + ";";
            records.add(new AiProposalDtos.ValidatedProposalRecord(
                    "MCQ_QUESTION", writeJson(q, objectMapper), unitPrefix + "source:mcq=" + mcqIdx++));
            idx++;
        }
        int codeIdx = 1;
        for (AiProposalDtos.CodingProposalPayload p : bundle.codingProblems()) {
            String unitPrefix = provenanceUnits.isEmpty()
                    ? ""
                    : provenanceUnits.get(idx % provenanceUnits.size()) + ";";
            records.add(new AiProposalDtos.ValidatedProposalRecord(
                    "CODING_PROBLEM", writeJson(p, objectMapper), unitPrefix + "source:coding=" + codeIdx++));
            idx++;
        }
        return records;
    }

    private static List<String> extractProvenanceUnits(AiProposalDtos.AiGenerationContext context) {
        if (context == null || context.sourceText() == null) {
            return List.of();
        }
        List<String> units = new ArrayList<>();
        Matcher pageMatcher = PAGE_MARKER.matcher(context.sourceText());
        while (pageMatcher.find()) {
            units.add("page:" + pageMatcher.group(1));
        }
        if (!units.isEmpty()) {
            return units;
        }
        Matcher slideMatcher = SLIDE_MARKER.matcher(context.sourceText());
        while (slideMatcher.find()) {
            units.add("slide:" + slideMatcher.group(1));
        }
        return units;
    }

    public static AiProposalDtos.ChapterProposalPayload parseAndValidateSingleChapter(
            String rawJson, ObjectMapper objectMapper) {
        return validateChapterProposal(readForReview(rawJson, AiProposalDtos.ChapterProposalPayload.class, objectMapper));
    }

    public static AiProposalDtos.LessonProposalPayload parseAndValidateSingleLesson(
            String rawJson, ObjectMapper objectMapper) {
        return validateLessonProposal(readForReview(rawJson, AiProposalDtos.LessonProposalPayload.class, objectMapper));
    }

    public static AiProposalDtos.McqProposalPayload parseAndValidateSingleMcq(
            String rawJson, ObjectMapper objectMapper) {
        return validateMcqProposal(readForReview(rawJson, AiProposalDtos.McqProposalPayload.class, objectMapper));
    }

    public static AiProposalDtos.CodingProposalPayload parseAndValidateSingleCoding(
            String rawJson, ObjectMapper objectMapper) {
        return validateCodingProposal(readForReview(rawJson, AiProposalDtos.CodingProposalPayload.class, objectMapper));
    }

    public static AiProposalDtos.ChapterProposalPayload validateChapterProposal(
            AiProposalDtos.ChapterProposalPayload chapter) {
        if (chapter == null) {
            throw invalid("Chapter proposal must not be null.");
        }
        String title = requireNonBlank(chapter.title(), "Chapter title", 255);
        String summary = requireNonBlank(chapter.summary(), "Chapter summary", 5000);
        if (chapter.chapterOrder() == null || chapter.chapterOrder() < 1 || chapter.chapterOrder() > 500) {
            throw invalid("Chapter order must be between 1 and 500.");
        }
        List<String> objectives = normalizeNonEmptyList(chapter.learningObjectives(), "Chapter learningObjectives", 20, 500);
        return new AiProposalDtos.ChapterProposalPayload(title, chapter.chapterOrder(), summary, objectives);
    }

    public static AiProposalDtos.LessonProposalPayload validateLessonProposal(
            AiProposalDtos.LessonProposalPayload lesson) {
        if (lesson == null) {
            throw invalid("Lesson proposal must not be null.");
        }
        String title = requireNonBlank(lesson.title(), "Lesson title", 255);
        String content = requireNonBlank(lesson.contentMarkdown(), "Lesson contentMarkdown", 30000);
        List<String> objectives = normalizeNonEmptyList(lesson.learningObjectives(), "Lesson learningObjectives", 20, 500);

        List<AiProposalDtos.SuggestedMaterialPayload> cleanMaterials = new ArrayList<>();
        if (lesson.suggestedMaterials() != null) {
            if (lesson.suggestedMaterials().size() > 10) {
                throw invalid("Lesson suggestedMaterials cannot exceed 10 items.");
            }
            for (AiProposalDtos.SuggestedMaterialPayload m : lesson.suggestedMaterials()) {
                if (m == null) {
                    throw invalid("Suggested material entry cannot be null.");
                }
                String mType = m.materialType() == null ? null : m.materialType().trim().toUpperCase(Locale.ROOT);
                String mTitle = requireNonBlank(m.title(), "Material title", 255);
                String mUrl = m.contentUrl() != null && !m.contentUrl().isBlank() ? m.contentUrl().trim() : null;
                String mText = m.contentText() != null && !m.contentText().isBlank() ? m.contentText().trim() : null;
                StudioValidationSupport.validateMaterial(mType, mUrl, mText);
                cleanMaterials.add(new AiProposalDtos.SuggestedMaterialPayload(mType, mTitle, mUrl, mText));
            }
        }
        return new AiProposalDtos.LessonProposalPayload(title, content, objectives, cleanMaterials);
    }

    public static AiProposalDtos.McqProposalPayload validateMcqProposal(
            AiProposalDtos.McqProposalPayload question) {
        if (question == null) {
            throw invalid("MCQ proposal must not be null.");
        }
        String type = question.questionType() == null ? null : question.questionType().trim().toUpperCase(Locale.ROOT);
        String prompt = requireNonBlank(question.promptMarkdown(), "MCQ promptMarkdown", 20000);
        String explanation = requireNonBlank(question.explanationMarkdown(), "MCQ explanationMarkdown", 10000);
        String difficulty = question.difficulty() == null ? null : question.difficulty().trim().toUpperCase(Locale.ROOT);
        if (difficulty == null || !DIFFICULTIES.contains(difficulty)) {
            throw invalid("MCQ difficulty must be EASY, MEDIUM, or HARD.");
        }
        String topicTag = requireNonBlank(question.topicTag(), "MCQ topicTag", 120);
        if (question.points() == null
                || question.points().compareTo(BigDecimal.ZERO) <= 0
                || question.points().compareTo(new BigDecimal("1000")) > 0) {
            throw invalid("MCQ points must be > 0 and <= 1000.");
        }
        if (question.partialCreditEnabled() == null) {
            throw invalid("MCQ partialCreditEnabled must be explicitly specified.");
        }
        if ("SINGLE_CHOICE".equals(type) && Boolean.TRUE.equals(question.partialCreditEnabled())) {
            throw invalid("SINGLE_CHOICE questions cannot enable partial credit.");
        }
        if (question.options() == null || question.options().size() < 2 || question.options().size() > 10) {
            throw invalid("MCQ must have between 2 and 10 options.");
        }

        List<CourseStudioDtos.QuestionOptionRequest> optionRequests = new ArrayList<>();
        List<AiProposalDtos.McqOptionPayload> cleanOptions = new ArrayList<>();
        Set<String> seenTexts = new HashSet<>();
        for (int i = 0; i < question.options().size(); i++) {
            AiProposalDtos.McqOptionPayload opt = question.options().get(i);
            if (opt == null) {
                throw invalid("MCQ option cannot be null.");
            }
            String text = requireNonBlank(opt.optionText(), "MCQ optionText", 2000);
            if (opt.isCorrect() == null) {
                throw invalid("MCQ option isCorrect must be explicitly boolean.");
            }
            if (!seenTexts.add(text.toLowerCase(Locale.ROOT))) {
                throw invalid("MCQ options contain duplicate option text.");
            }
            cleanOptions.add(new AiProposalDtos.McqOptionPayload(text, opt.isCorrect()));
            optionRequests.add(new CourseStudioDtos.QuestionOptionRequest(text, opt.isCorrect(), i + 1, true));
        }

        StudioValidationSupport.validateQuestionPayload(type, optionRequests);
        return new AiProposalDtos.McqProposalPayload(
                type,
                prompt,
                cleanOptions,
                question.partialCreditEnabled(),
                explanation,
                difficulty,
                topicTag,
                question.points());
    }

    public static AiProposalDtos.CodingProposalPayload validateCodingProposal(
            AiProposalDtos.CodingProposalPayload problem) {
        if (problem == null) {
            throw invalid("Coding proposal must not be null.");
        }
        String title = requireNonBlank(problem.title(), "Coding problem title", 200);
        String prompt = CodingTextFormatter.formatProse(
                requireNonBlank(problem.promptMarkdown(), "Coding promptMarkdown", 30000));
        String inputFormat = CodingTextFormatter.formatProse(
                requireNonBlank(problem.inputFormat(), "Coding inputFormat", 5000));
        String outputFormat = CodingTextFormatter.formatProse(
                requireNonBlank(problem.outputFormat(), "Coding outputFormat", 5000));
        String constraints = CodingTextFormatter.formatProse(
                requireNonBlank(problem.constraints(), "Coding constraints", 5000));
        String starterCode = validateJava21SingleFileStarter(problem.starterCode());
        Java21ProposalConsistencyValidator.validateStarterCodeCompiles(starterCode);

        if (problem.passingScorePercent() == null
                || problem.passingScorePercent() < 1
                || problem.passingScorePercent() > 100) {
            throw invalid("Coding passingScorePercent must be between 1 and 100.");
        }
        if (problem.timeLimitMs() == null
                || problem.timeLimitMs() < 500
                || problem.timeLimitMs() > 2000) {
            throw invalid("Coding timeLimitMs must be between 500 and 2000.");
        }
        if (problem.memoryLimitMb() == null
                || problem.memoryLimitMb() < 128
                || problem.memoryLimitMb() > 512) {
            throw invalid("Coding memoryLimitMb must be between 128 and 512.");
        }

        List<AiProposalDtos.CodingTestCasePayload> publicCases = validateTestCases(
                problem.publicTestCases(), "publicTestCases");
        List<AiProposalDtos.CodingTestCasePayload> hiddenCases = validateTestCases(
                problem.hiddenTestCases(), "hiddenTestCases");

        List<com.assessment.platform.service.CodingAssessmentQualityService.TestCaseInput> qualityCases = new ArrayList<>();
        publicCases.forEach(c -> qualityCases.add(new com.assessment.platform.service.CodingAssessmentQualityService.TestCaseInput(
                true, c.inputData(), c.expectedOutput(), c.weight())));
        hiddenCases.forEach(c -> qualityCases.add(new com.assessment.platform.service.CodingAssessmentQualityService.TestCaseInput(
                false, c.inputData(), c.expectedOutput(), c.weight())));
        var qualityReport = new com.assessment.platform.service.CodingAssessmentQualityService()
                .validateTestCaseQuality(qualityCases, inputFormat, outputFormat, constraints);
        if (!qualityReport.passed()) {
            throw invalid(String.join(" ", qualityReport.errors()));
        }
        var spec = com.assessment.platform.service.CodingProblemSpecification.inferAndValidate(
                title, prompt, inputFormat, outputFormat, constraints);
        if (!spec.valid()) {
            throw invalid(String.join(" ", spec.ambiguityErrors()));
        }
        var oracle = com.assessment.platform.service.CodingProblemOracleEngine.verifyProblem(
                spec, title, prompt, outputFormat, qualityCases);
        if (!oracle.passed()) {
            throw invalid("Independent oracle verification failed: " + String.join(" ", oracle.errors()));
        }

        return new AiProposalDtos.CodingProposalPayload(
                title,
                prompt,
                inputFormat,
                outputFormat,
                constraints,
                starterCode,
                problem.passingScorePercent(),
                problem.timeLimitMs(),
                problem.memoryLimitMb(),
                publicCases,
                hiddenCases);
    }

    private static String validateJava21SingleFileStarter(String rawCode) {
        return validateJava21SingleFileCode(rawCode, "Coding starterCode");
    }

    public static String validateJava21SingleFileCode(String rawCode, String fieldLabel) {
        String code = requireNonBlank(rawCode, fieldLabel, 65536);
        if (PACKAGE_DECL.matcher(code).find()) {
            throw invalid("Java 21 Main.java " + fieldLabel + " must not declare a package.");
        }
        if (!code.contains("class Main")) {
            throw invalid("Java 21 " + fieldLabel + " must define class Main for single-file Main.java execution.");
        }
        Matcher publicMatcher = PUBLIC_TYPE_DECL.matcher(code);
        int publicCount = 0;
        while (publicMatcher.find()) {
            publicCount++;
            String typeName = publicMatcher.group(1);
            if (!"Main".equals(typeName)) {
                throw invalid("Single-file Main.java cannot declare public top-level type: " + typeName);
            }
        }
        if (publicCount == 0) {
            throw invalid("Java 21 " + fieldLabel + " must declare public class Main.");
        }
        if (!code.contains("main(")) {
            throw invalid("Java 21 Main.java " + fieldLabel + " must contain a main entry method.");
        }
        return code;
    }

    public static AiProposalDtos.CourseBlueprintSpec parseAndValidateBlueprint(
            String rawJson,
            ObjectMapper objectMapper) {
        AiProposalDtos.CourseBlueprintSpec spec = readJson(
                rawJson, AiProposalDtos.CourseBlueprintSpec.class, objectMapper);
        if (spec.chapters() == null || spec.chapters().isEmpty()) {
            throw invalid("AI course blueprint must include at least one chapter.");
        }
        if (spec.chapters().size() > 24) {
            throw invalid("AI course blueprint cannot exceed 24 chapters.");
        }
        List<AiProposalDtos.BlueprintChapterPayload> clean = new ArrayList<>();
        Set<Integer> seenOrders = new HashSet<>();
        Set<String> seenTitles = new HashSet<>();
        for (AiProposalDtos.BlueprintChapterPayload ch : spec.chapters()) {
            if (ch == null) {
                throw invalid("Blueprint chapter entry must not be null.");
            }
            if (ch.chapterOrder() == null || ch.chapterOrder() < 1 || ch.chapterOrder() > 500) {
                throw invalid("Blueprint chapterOrder must be between 1 and 500.");
            }
            if (!seenOrders.add(ch.chapterOrder())) {
                throw invalid("Duplicate chapterOrder in course blueprint: " + ch.chapterOrder());
            }
            String title = requireNonBlank(ch.title(), "Blueprint chapter title", 255);
            if (!seenTitles.add(title.toLowerCase(Locale.ROOT))) {
                throw invalid("Duplicate chapter title in course blueprint: " + title);
            }
            String summary = requireNonBlank(ch.summary(), "Blueprint chapter summary", 5000);
            List<String> objectives = normalizeNonEmptyList(ch.learningObjectives(), "Chapter learningObjectives", 20, 500);
            List<String> topics = normalizeNonEmptyList(ch.topicsCovered(), "Chapter topicsCovered", 30, 300);
            Integer minutes = ch.estimatedLearningMinutes() != null ? ch.estimatedLearningMinutes() : 90;
            if (minutes < 10 || minutes > 10000) {
                throw invalid("Chapter estimatedLearningMinutes must be between 10 and 10000.");
            }
            String sourceTrace = ch.sourceTrace() != null && !ch.sourceTrace().isBlank()
                    ? ch.sourceTrace().trim()
                    : "Syllabus Unit " + ch.chapterOrder();
            if (sourceTrace.length() > 500) {
                sourceTrace = sourceTrace.substring(0, 500);
            }
            clean.add(new AiProposalDtos.BlueprintChapterPayload(
                    ch.chapterOrder(), title, summary, objectives, topics, minutes, sourceTrace));
        }
        return new AiProposalDtos.CourseBlueprintSpec(clean);
    }

    public record ValidatedChapterScaffold(
            List<AiProposalDtos.RichLessonPayload> lessons,
            AiProposalDtos.RichCodingAssessmentPayload codingAssessment) {
    }

    public static AiProposalDtos.ChapterContentSpec parseRawChapterContent(
            String rawJson,
            ObjectMapper objectMapper) {
        return readJson(rawJson, AiProposalDtos.ChapterContentSpec.class, objectMapper);
    }

    public static List<AiProposalDtos.RichLessonPayload> validateChapterLessons(
            List<AiProposalDtos.RichLessonPayload> rawLessons) {
        if (rawLessons == null || rawLessons.isEmpty()) {
            throw invalid("AI chapter bundle must include at least one lesson.");
        }
        List<AiProposalDtos.RichLessonPayload> cleanLessons = new ArrayList<>();
        Set<String> seenLessonTitles = new HashSet<>();
        for (AiProposalDtos.RichLessonPayload lesson : rawLessons) {
            if (lesson == null) {
                throw invalid("Lesson entry must not be null.");
            }
            String title = requireNonBlank(lesson.title(), "Lesson title", 255);
            if (!seenLessonTitles.add(title.toLowerCase(Locale.ROOT))) {
                throw invalid("Duplicate lesson title in chapter: " + title);
            }
            String content = requireNonBlank(lesson.contentMarkdown(), "Lesson contentMarkdown", 30000);
            List<String> objectives = normalizeNonEmptyList(lesson.learningObjectives(), "Lesson learningObjectives", 20, 500);
            List<AiProposalDtos.RichMaterialPayload> cleanMaterials = new ArrayList<>();
            if (lesson.materials() != null) {
                if (lesson.materials().size() > 10) {
                    throw invalid("Lesson materials cannot exceed 10 items.");
                }
                for (AiProposalDtos.RichMaterialPayload m : lesson.materials()) {
                    if (m == null) {
                        throw invalid("Learning material entry must not be null.");
                    }
                    String mType = m.materialType() == null ? null : m.materialType().trim().toUpperCase(Locale.ROOT);
                    String mTitle = requireNonBlank(m.title(), "Material title", 255);
                    String mUrl = m.contentUrl() != null && !m.contentUrl().isBlank() ? m.contentUrl().trim() : null;
                    String mText = m.contentText() != null && !m.contentText().isBlank() ? m.contentText().trim() : null;
                    StudioValidationSupport.validateMaterial(mType, mUrl, mText);
                    String sourceFilename = m.sourceFilename() != null && !m.sourceFilename().isBlank()
                            ? m.sourceFilename().trim()
                            : null;
                    if (sourceFilename != null && sourceFilename.length() > 255) {
                        sourceFilename = sourceFilename.substring(0, 255);
                    }
                    String sourceRef = m.sourceReference() != null && !m.sourceReference().isBlank()
                            ? m.sourceReference().trim()
                            : null;
                    if (sourceRef != null && sourceRef.length() > 255) {
                        sourceRef = sourceRef.substring(0, 255);
                    }
                    String verStatus = normalizeMaterialVerification(m.verificationStatus(), sourceFilename);
                    cleanMaterials.add(new AiProposalDtos.RichMaterialPayload(
                            mType, mTitle, mUrl, mText, sourceFilename, sourceRef, verStatus));
                }
            }
            cleanLessons.add(new AiProposalDtos.RichLessonPayload(title, content, objectives, cleanMaterials));
        }
        return cleanLessons;
    }

    public static ValidatedChapterScaffold validateChapterLessonsAndCoding(
            AiProposalDtos.ChapterContentSpec spec) {
        if (spec == null) {
            throw invalid("AI chapter bundle must not be null.");
        }
        List<AiProposalDtos.RichLessonPayload> cleanLessons = validateChapterLessons(spec.lessons());
        if (spec.codingAssessment() == null) {
            throw invalid("AI chapter bundle must include a Java 21 coding assessment.");
        }
        AiProposalDtos.RichCodingAssessmentPayload cleanCoding = validateRichCodingAssessment(spec.codingAssessment());
        return new ValidatedChapterScaffold(cleanLessons, cleanCoding);
    }

    public static List<AiProposalDtos.McqProposalPayload> validateChapterQuestions(
            List<AiProposalDtos.McqProposalPayload> rawQuestions) {
        if (rawQuestions == null || rawQuestions.isEmpty()) {
            throw invalid("AI chapter bundle must include MCQ questions.");
        }
        List<AiProposalDtos.McqProposalPayload> cleanQuestions = new ArrayList<>();
        Set<String> seenQuestionStems = new HashSet<>();
        for (AiProposalDtos.McqProposalPayload q : rawQuestions) {
            AiProposalDtos.McqProposalPayload validated = validateFourOptionSingleChoiceMcq(q);
            String normalizedStem = validated.promptMarkdown().toLowerCase(Locale.ROOT).replaceAll("\\s+", " ").trim();
            if (!seenQuestionStems.add(normalizedStem)) {
                throw invalid("Duplicate MCQ prompt detected inside generated chapter.");
            }
            cleanQuestions.add(validated);
        }
        return cleanQuestions;
    }

    public static AiProposalDtos.McqProposalSet parseAndValidateChapterMcqSet(
            String rawJson,
            ObjectMapper objectMapper) {
        AiProposalDtos.McqProposalSet set = readJson(
                rawJson, AiProposalDtos.McqProposalSet.class, objectMapper);
        return new AiProposalDtos.McqProposalSet(validateChapterQuestions(set.questions()));
    }

    public static AiProposalDtos.RichCodingAssessmentPayload parseAndValidateChapterCodingAssessment(
            String rawJson,
            ObjectMapper objectMapper) {
        AiProposalDtos.RichCodingAssessmentPayload coding = readJson(
                rawJson, AiProposalDtos.RichCodingAssessmentPayload.class, objectMapper);
        return validateRichCodingAssessment(coding);
    }

    public static AiProposalDtos.ChapterContentSpec parseAndValidateChapterContent(
            String rawJson,
            ObjectMapper objectMapper) {
        AiProposalDtos.ChapterContentSpec spec = parseRawChapterContent(rawJson, objectMapper);
        ValidatedChapterScaffold scaffold = validateChapterLessonsAndCoding(spec);
        List<AiProposalDtos.McqProposalPayload> cleanQuestions = validateChapterQuestions(spec.questions());
        return new AiProposalDtos.ChapterContentSpec(scaffold.lessons(), cleanQuestions, scaffold.codingAssessment());
    }

    public static AiProposalDtos.McqProposalPayload validateFourOptionSingleChoiceMcq(
            AiProposalDtos.McqProposalPayload question) {
        if (question == null) {
            throw invalid("MCQ proposal must not be null.");
        }
        if (question.questionType() == null || question.questionType().isBlank()) {
            throw invalid("Chapter MCQ questionType is required and must be SINGLE_CHOICE.");
        }
        String type = question.questionType().trim().toUpperCase(Locale.ROOT);
        if (!"SINGLE_CHOICE".equals(type)) {
            throw invalid("Chapter MCQ generation requires SINGLE_CHOICE questions (received '" + type + "').");
        }
        if (Boolean.TRUE.equals(question.partialCreditEnabled())) {
            throw invalid("Chapter SINGLE_CHOICE MCQs cannot enable partialCreditEnabled=true.");
        }
        if (question.options() == null || question.options().size() != 4) {
            throw invalid("Every generated MCQ question must contain exactly 4 answer options (A, B, C, D).");
        }
        AiProposalDtos.McqProposalPayload normalized = new AiProposalDtos.McqProposalPayload(
                "SINGLE_CHOICE",
                question.promptMarkdown(),
                question.options(),
                Boolean.FALSE,
                question.explanationMarkdown(),
                question.difficulty(),
                question.topicTag(),
                question.points() != null ? question.points() : new BigDecimal("10.00"));
        return validateMcqProposal(normalized);
    }

    public static AiProposalDtos.RichCodingAssessmentPayload validateRichCodingAssessment(
            AiProposalDtos.RichCodingAssessmentPayload problem) {
        if (problem == null) {
            throw invalid("Coding assessment must not be null.");
        }
        String title = requireNonBlank(problem.title(), "Coding problem title", 200);
        String prompt = CodingTextFormatter.formatProse(
                requireNonBlank(problem.promptMarkdown(), "Coding promptMarkdown", 30000));
        String inputFormat = CodingTextFormatter.formatProse(
                requireNonBlank(problem.inputFormat(), "Coding inputFormat", 5000));
        String outputFormat = CodingTextFormatter.formatProse(
                requireNonBlank(problem.outputFormat(), "Coding outputFormat", 5000));
        String constraints = CodingTextFormatter.formatProse(
                requireNonBlank(problem.constraints(), "Coding constraints", 5000));
        String difficulty = problem.difficulty() == null
                ? "MEDIUM"
                : problem.difficulty().trim().toUpperCase(Locale.ROOT);
        if (!DIFFICULTIES.contains(difficulty)) {
            throw invalid("Coding difficulty must be EASY, MEDIUM, or HARD.");
        }
        String starterCode = validateJava21SingleFileCode(problem.starterCode(), "starterCode");
        String referenceSolution = validateJava21SingleFileCode(
                problem.referenceSolutionCode(), "referenceSolutionCode");
        Java21ProposalConsistencyValidator.validateCodingAssessmentConsistency(
                prompt, starterCode, referenceSolution);

        int passingScore = problem.passingScorePercent() != null ? problem.passingScorePercent() : 70;
        if (passingScore < 1 || passingScore > 100) {
            throw invalid("Coding passingScorePercent must be between 1 and 100.");
        }
        int timeLimitMs = problem.timeLimitMs() != null ? problem.timeLimitMs() : 2000;
        if (timeLimitMs < 500 || timeLimitMs > 2000) {
            throw invalid("Coding timeLimitMs must be between 500 and 2000.");
        }
        int memoryLimitMb = problem.memoryLimitMb() != null ? problem.memoryLimitMb() : 256;
        if (memoryLimitMb < 128 || memoryLimitMb > 512) {
            throw invalid("Coding memoryLimitMb must be between 128 and 512.");
        }

        List<AiProposalDtos.CodingTestCasePayload> publicCases = validateTestCases(
                problem.publicTestCases(), "publicTestCases");
        List<AiProposalDtos.CodingTestCasePayload> hiddenCases = validateTestCases(
                problem.hiddenTestCases(), "hiddenTestCases");

        List<com.assessment.platform.service.CodingAssessmentQualityService.TestCaseInput> qualityCases = new ArrayList<>();
        publicCases.forEach(c -> qualityCases.add(new com.assessment.platform.service.CodingAssessmentQualityService.TestCaseInput(
                true, c.inputData(), c.expectedOutput(), c.weight())));
        hiddenCases.forEach(c -> qualityCases.add(new com.assessment.platform.service.CodingAssessmentQualityService.TestCaseInput(
                false, c.inputData(), c.expectedOutput(), c.weight())));
        var qualityReport = new com.assessment.platform.service.CodingAssessmentQualityService()
                .validateTestCaseQuality(qualityCases, inputFormat, outputFormat, constraints);
        if (!qualityReport.passed()) {
            throw invalid(String.join(" ", qualityReport.errors()));
        }
        var spec = com.assessment.platform.service.CodingProblemSpecification.inferAndValidate(
                title, prompt, inputFormat, outputFormat, constraints);
        if (!spec.valid()) {
            throw invalid(String.join(" ", spec.ambiguityErrors()));
        }
        var oracle = com.assessment.platform.service.CodingProblemOracleEngine.verifyProblem(
                spec, title, prompt, outputFormat, qualityCases);
        if (!oracle.passed()) {
            throw invalid("Independent oracle verification failed: " + String.join(" ", oracle.errors()));
        }

        return new AiProposalDtos.RichCodingAssessmentPayload(
                title,
                prompt,
                inputFormat,
                outputFormat,
                constraints,
                difficulty,
                starterCode,
                referenceSolution,
                passingScore,
                timeLimitMs,
                memoryLimitMb,
                publicCases,
                hiddenCases);
    }

    private static String normalizeMaterialVerification(String raw, String sourceFilename) {
        if (raw != null && !raw.isBlank()) {
            String upper = raw.trim().toUpperCase(Locale.ROOT);
            if ("VERIFIED".equals(upper) || "UNVERIFIED".equals(upper) || "NEEDS_REVIEW".equals(upper)) {
                return upper;
            }
        }
        return sourceFilename != null ? "VERIFIED" : "NEEDS_REVIEW";
    }

    private static List<AiProposalDtos.CodingTestCasePayload> validateTestCases(
            List<AiProposalDtos.CodingTestCasePayload> cases,
            String fieldName) {
        if (cases == null || cases.isEmpty()) {
            throw invalid("Coding proposal must include at least one test case in " + fieldName + ".");
        }
        if (cases.size() > 25) {
            throw invalid("Coding " + fieldName + " cannot exceed 25 test cases.");
        }
        List<AiProposalDtos.CodingTestCasePayload> clean = new ArrayList<>();
        for (AiProposalDtos.CodingTestCasePayload tc : cases) {
            if (tc == null) {
                throw invalid("Test case entry in " + fieldName + " cannot be null.");
            }
            if (tc.inputData() == null || tc.expectedOutput() == null) {
                throw invalid("Test case in " + fieldName + " requires non-null inputData and expectedOutput.");
            }
            if (tc.inputData().getBytes(StandardCharsets.UTF_8).length > MAX_TEST_CASE_BYTES
                    || tc.expectedOutput().getBytes(StandardCharsets.UTF_8).length > MAX_TEST_CASE_BYTES) {
                throw invalid("Test case data in " + fieldName + " exceeds 64 KB limit.");
            }
            if (tc.expectedOutput().isBlank()) {
                throw invalid("Test case expectedOutput in " + fieldName + " must not be blank.");
            }
            if (tc.weight() == null || tc.weight() < 1 || tc.weight() > 1000) {
                throw invalid("Test case weight in " + fieldName + " must be between 1 and 1000.");
            }
            clean.add(new AiProposalDtos.CodingTestCasePayload(tc.inputData(), tc.expectedOutput(), tc.weight()));
        }
        return clean;
    }

    private static List<String> normalizeNonEmptyList(
            List<String> items,
            String fieldName,
            int maxItems,
            int maxLen) {
        if (items == null || items.isEmpty()) {
            throw invalid(fieldName + " must contain at least one entry.");
        }
        if (items.size() > maxItems) {
            throw invalid(fieldName + " cannot exceed " + maxItems + " items.");
        }
        List<String> clean = new ArrayList<>();
        for (String item : items) {
            clean.add(requireNonBlank(item, fieldName + " entry", maxLen));
        }
        return clean;
    }

    private static String requireNonBlank(String value, String label, int maxLen) {
        if (value == null || value.isBlank()) {
            throw invalid(label + " must not be blank.");
        }
        String trimmed = value.trim();
        if (trimmed.length() > maxLen) {
            throw invalid(label + " exceeds maximum length of " + maxLen + " characters.");
        }
        return trimmed;
    }

    private static <T> T readJson(String rawJson, Class<T> type, ObjectMapper objectMapper) {
        if (rawJson == null || rawJson.isBlank()) {
            throw invalid("AI response payload was empty.");
        }
        try {
            return strictMapper(objectMapper).readValue(rawJson, type);
        } catch (JsonProcessingException ex) {
            throw invalid("Malformed AI JSON structure: " + ex.getOriginalMessage());
        }
    }

    private static <T> T readForReview(String rawJson, Class<T> type, ObjectMapper objectMapper) {
        if (rawJson == null || rawJson.isBlank()) {
            throw new InvalidOperationException("Proposal payload must not be blank.");
        }
        try {
            return strictMapper(objectMapper).readValue(rawJson, type);
        } catch (JsonProcessingException ex) {
            throw new InvalidOperationException("Invalid proposal JSON payload: " + ex.getOriginalMessage());
        } catch (IllegalArgumentException ex) {
            throw new InvalidOperationException("Invalid proposal JSON payload.");
        }
    }

    public static void validateForProposalReview(
            String proposalType,
            String rawJson,
            ObjectMapper objectMapper) {
        try {
            switch (proposalType) {
                case "CHAPTER_OUTLINE" -> parseAndValidateSingleChapter(rawJson, objectMapper);
                case "LESSON_OUTLINE" -> parseAndValidateSingleLesson(rawJson, objectMapper);
                case "MCQ_QUESTION" -> parseAndValidateSingleMcq(rawJson, objectMapper);
                case "CODING_PROBLEM" -> parseAndValidateSingleCoding(rawJson, objectMapper);
                default -> throw new InvalidOperationException("Unsupported AI proposal type.");
            }
        } catch (AiProviderException ex) {
            throw new InvalidOperationException(ex.getMessage());
        }
    }

    public static String writeJson(Object value, ObjectMapper objectMapper) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Failed to serialize AI proposal JSON", ex);
        }
    }

    private static AiProviderException invalid(String message) {
        return new AiProviderException(AiProviderException.ErrorCategory.INVALID_RESPONSE, message);
    }
}
