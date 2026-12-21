package com.assessment.platform.ai;

import com.assessment.platform.ai.AiProposalDtos.AiGenerationContext;
import com.assessment.platform.ai.AiProposalDtos.BlueprintChapterPayload;
import com.assessment.platform.ai.AiProposalDtos.ChapterContentSpec;
import com.assessment.platform.ai.AiProposalDtos.ChapterGenerationContext;
import com.assessment.platform.ai.AiProposalDtos.ChapterProposalPayload;
import com.assessment.platform.ai.AiProposalDtos.CodingProposalPayload;
import com.assessment.platform.ai.AiProposalDtos.CodingProposalSpec;
import com.assessment.platform.ai.AiProposalDtos.CodingTestCasePayload;
import com.assessment.platform.ai.AiProposalDtos.CourseBlueprintSpec;
import com.assessment.platform.ai.AiProposalDtos.CourseGenerationContext;
import com.assessment.platform.ai.AiProposalDtos.CourseProposalSpec;
import com.assessment.platform.ai.AiProposalDtos.LessonProposalPayload;
import com.assessment.platform.ai.AiProposalDtos.LessonProposalSpec;
import com.assessment.platform.ai.AiProposalDtos.McqOptionPayload;
import com.assessment.platform.ai.AiProposalDtos.McqProposalPayload;
import com.assessment.platform.ai.AiProposalDtos.McqProposalSet;
import com.assessment.platform.ai.AiProposalDtos.RichCodingAssessmentPayload;
import com.assessment.platform.ai.AiProposalDtos.RichLessonPayload;
import com.assessment.platform.ai.AiProposalDtos.RichMaterialPayload;
import com.assessment.platform.ai.AiProposalDtos.StudyMaterialContext;
import com.assessment.platform.ai.AiProposalDtos.SuggestedMaterialPayload;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

/**
 * Deterministic offline AI provider for test profiles and offline development verification.
 * Emits schema-valid proposals passing all {@link AiProposalValidator} rules without external HTTP calls.
 */
public class MockDeterministicAiProvider implements AiProvider {

    public static final String PROVIDER_NAME = "MOCK_DETERMINISTIC";

    @Override
    public String providerName() {
        return PROVIDER_NAME;
    }

    @Override
    public CourseProposalSpec generateCourseProposals(AiGenerationContext context) {
        String topic = resolveTopic(context);
        String excerpt = excerpt(context.sourceText());
        int nextOrder = context.existingChapterCount() != null && context.existingChapterCount() >= 0
                ? context.existingChapterCount() + 1
                : 1;
        ChapterProposalPayload chapter = AiProposalValidator.validateChapterProposal(
                new ChapterProposalPayload(
                        topic + " — Foundations",
                        nextOrder,
                        "Auto-outlined chapter from syllabus: " + excerpt,
                        List.of(
                                "Explain the core invariants of " + topic,
                                "Implement and verify solutions for " + topic + " in Java 21")));
        return new CourseProposalSpec(List.of(chapter));
    }

    @Override
    public LessonProposalSpec generateLessonProposals(AiGenerationContext context) {
        String topic = resolveTopic(context);
        String excerpt = excerpt(context.sourceText());
        LessonProposalPayload lesson = AiProposalValidator.validateLessonProposal(
                new LessonProposalPayload(
                        "Conceptual Walkthrough: " + topic,
                        "## Overview\n\n" + excerpt + "\n\n## Key Principles\n\nFocus on correctness and complexity bounds.",
                        List.of("Trace step-by-step execution on representative inputs for " + topic),
                        List.of(new SuggestedMaterialPayload(
                                "REFERENCE_LINK",
                                topic + " Study Guide",
                                "https://docs.oracle.com/en/java/javase/21/",
                                null))));
        return new LessonProposalSpec(List.of(lesson));
    }

    @Override
    public McqProposalSet generateMcqQuestions(AiGenerationContext context) {
        String topic = resolveTopic(context);
        McqProposalPayload single = AiProposalValidator.validateMcqProposal(new McqProposalPayload(
                "SINGLE_CHOICE",
                "Which statement accurately reflects the primary invariant of **" + topic + "**?",
                List.of(
                        new McqOptionPayload("Structural and semantic invariants are preserved across operations", true),
                        new McqOptionPayload("Invariants only apply after program termination", false),
                        new McqOptionPayload("Boundary inputs may bypass validation constraints", false)),
                false,
                "Core invariants must hold before and after every valid operation.",
                "MEDIUM",
                topic,
                new BigDecimal("10.00")));

        McqProposalPayload multi = AiProposalValidator.validateMcqProposal(new McqProposalPayload(
                "MULTIPLE_CHOICE",
                "Select all practices required when verifying **" + topic + "** implementations.",
                List.of(
                        new McqOptionPayload("Test representative base cases and boundary inputs", true),
                        new McqOptionPayload("Verify time and memory limits under worst-case inputs", true),
                        new McqOptionPayload("Ignore negative or empty input specifications", false)),
                true,
                "Complete verification checks both functional edge cases and complexity constraints.",
                "MEDIUM",
                topic,
                new BigDecimal("10.00")));

        return new McqProposalSet(List.of(single, multi));
    }

    @Override
    public CodingProposalSpec generateCodingAssessment(AiGenerationContext context) {
        String topic = resolveTopic(context);
        CodingProposalPayload problem = AiProposalValidator.validateCodingProposal(new CodingProposalPayload(
                truncate(topic + " Verification Lab", 200),
                "Write a single-file Java 21 program (`Main.java`) that reads an integer `N` from standard input "
                        + "and outputs `N` to verify baseline I/O correctness for " + topic + ".",
                "A single integer N read from stdin.",
                "Print N followed by a newline on stdout.",
                "-10^6 <= N <= 10^6; single-file Main.java in Java 21.",
                "import java.util.Scanner;\n\npublic class Main {\n  public static void main(String[] args) {\n"
                        + "    Scanner scanner = new Scanner(System.in);\n"
                        + "    if (scanner.hasNextInt()) {\n      System.out.println(scanner.nextInt());\n    }\n  }\n}\n",
                70,
                2000,
                256,
                List.of(new CodingTestCasePayload("5\n", "5\n", 50)),
                List.of(new CodingTestCasePayload("-42\n", "-42\n", 50))));
        return new CodingProposalSpec(List.of(problem));
    }

    @Override
    public CourseBlueprintSpec generateCourseBlueprint(CourseGenerationContext context) {
        List<String> unitTitles = extractSyllabusUnits(context.syllabusText(), context.courseTitle());
        List<BlueprintChapterPayload> chapters = new ArrayList<>();
        for (int i = 0; i < unitTitles.size(); i++) {
            int order = i + 1;
            String title = truncate(unitTitles.get(i), 255);
            chapters.add(new BlueprintChapterPayload(
                    order,
                    title,
                    "Structured academic module covering " + title + " for " + context.difficultyLevel()
                            + " learners (" + context.courseLanguage() + ").",
                    List.of(
                            "Explain foundational principles and formal invariants of " + title,
                            "Design and verify " + context.programmingLanguage() + " programs solving " + title + " problems"),
                    List.of(title, "Core invariants", "Complexity & edge cases"),
                    90,
                    "Syllabus Unit " + order + " (" + context.syllabusFilename() + ")"));
        }
        return new CourseBlueprintSpec(chapters);
    }

    @Override
    public ChapterContentSpec generateChapterContent(ChapterGenerationContext context) {
        BlueprintChapterPayload ch = context.targetChapter();
        String chTitle = ch.title();
        int order = ch.chapterOrder() != null ? ch.chapterOrder() : 1;
        int mcqCount = Math.max(4, Math.min(context.mcqTargetCount(), 12));

        List<RichMaterialPayload> lesson1Materials = new ArrayList<>();
        if (context.useUploadedDocuments() && context.studyMaterials() != null && !context.studyMaterials().isEmpty()) {
            StudyMaterialContext mat = context.studyMaterials().get((order - 1) % context.studyMaterials().size());
            String matType = mat.sourceType().contains("PPT") ? "SLIDES" : "DOCUMENT";
            String refLabel = mat.sourceType().contains("PPT") ? "Slide 1" : "Page 1";
            lesson1Materials.add(new RichMaterialPayload(
                    matType,
                    truncate(mat.sourceTitle() != null && !mat.sourceTitle().isBlank() ? mat.sourceTitle() : mat.filename(), 255),
                    null,
                    "University reference excerpt from " + mat.filename() + ": " + excerpt(mat.extractedText()),
                    truncate(mat.filename(), 255),
                    refLabel,
                    "VERIFIED"));
        } else {
            lesson1Materials.add(new RichMaterialPayload(
                    "DOCUMENT",
                    truncate(chTitle + " Syllabus Notes", 255),
                    null,
                    "Primary syllabus notes for Chapter " + order + ": " + excerpt(context.syllabusExcerpt()),
                    null,
                    "Chapter " + order + " Syllabus Outline",
                    "VERIFIED"));
        }
        if (context.useOnlineMaterials()) {
            lesson1Materials.add(new RichMaterialPayload(
                    "REFERENCE_LINK",
                    "Official Java SE 21 Documentation",
                    "https://docs.oracle.com/en/java/javase/21/",
                    "Official Oracle Java 21 language and standard library reference.",
                    null,
                    "Official Oracle Docs",
                    "NEEDS_REVIEW"));
        }

        List<RichLessonPayload> lessons = List.of(
                new RichLessonPayload(
                        truncate("Core Concepts of " + chTitle, 255),
                        "## Conceptual Foundations\n\nThis lesson examines **" + chTitle + "** in "
                                + context.courseLanguage() + " at the " + context.difficultyLevel()
                                + " level.\n\n### Core Walkthrough\n\n"
                                + excerpt(context.syllabusExcerpt())
                                + "\n\n### Java 21 Example\n\n```java\npublic class Example {\n  public static int compute(int n) {\n    return n + " + order + ";\n  }\n}\n```\n\n"
                                + "### Key Takeaways\n\n- Preserve invariants across valid and boundary inputs.\n- Reason explicitly about time and memory complexity.",
                        List.of("Define core invariants for " + chTitle, "Analyze boundary conditions before coding"),
                        lesson1Materials),
                new RichLessonPayload(
                        truncate("Applied Problem Solving in " + chTitle, 255),
                        "## Applied Design & Edge Cases\n\nTranslate theoretical properties of **" + chTitle
                                + "** into deterministic, testable **" + context.programmingLanguage()
                                + "** code.\n\n### Worked Pattern\n\n- Validate stdin boundaries cleanly.\n- Avoid hidden global state.\n\n"
                                + "### Key Takeaways\n\n- Always test zero, negative, and upper-bound inputs.",
                        List.of("Apply " + chTitle + " algorithms to stdin/stdout test suites"),
                        List.of(new RichMaterialPayload(
                                "CODE_SAMPLE",
                                truncate(chTitle + " Starter Pattern", 255),
                                null,
                                "Single-file Main.java input/output reading pattern with Scanner.",
                                null,
                                "Lesson 2 Lab Guide",
                                "VERIFIED"))));

        List<McqProposalPayload> questions = new ArrayList<>();
        String[] diffs = {"EASY", "MEDIUM", "HARD"};
        for (int q = 1; q <= mcqCount; q++) {
            String diff = diffs[(q - 1) % diffs.length];
            questions.add(AiProposalValidator.validateFourOptionSingleChoiceMcq(new McqProposalPayload(
                    "SINGLE_CHOICE",
                    "Ch " + order + " Q" + q + ": Which principle correctly applies to **" + chTitle + "** (Concept Focus #" + q + ")?",
                    List.of(
                            new McqOptionPayload("Maintain formal invariants and handle boundary input case #" + q, true),
                            new McqOptionPayload("Skip edge-case validation in production code #" + q, false),
                            new McqOptionPayload("Rely on uninitialized shared mutable state #" + q, false),
                            new McqOptionPayload("Bypass deterministic complexity guarantees #" + q, false)),
                    false,
                    "Option A preserves formal correctness and handles boundary case #" + q + " deterministically.",
                    diff,
                    truncate(chTitle, 120),
                    new BigDecimal("10.00"))));
        }

        // Real Java 21 problem: compute sum of array elements + chapter offset for verification
        String starterCode = """
                import java.util.Scanner;

                public class Main {
                  public static void main(String[] args) {
                    Scanner scanner = new Scanner(System.in);
                    if (!scanner.hasNextInt()) {
                      return;
                    }
                    int n = scanner.nextInt();
                    // TODO: read n integers and print their sum
                    System.out.println(0);
                  }
                }
                """;
        String referenceCode = """
                import java.util.Scanner;

                public class Main {
                  public static void main(String[] args) {
                    Scanner scanner = new Scanner(System.in);
                    if (!scanner.hasNextInt()) {
                      return;
                    }
                    int n = scanner.nextInt();
                    long sum = 0;
                    for (int i = 0; i < n; i++) {
                      if (scanner.hasNextLong()) {
                        sum += scanner.nextLong();
                      }
                    }
                    System.out.println(sum);
                  }
                }
                """;

        RichCodingAssessmentPayload coding = new RichCodingAssessmentPayload(
                truncate("Chapter " + order + " Lab: " + chTitle + " Accumulator", 200),
                "Implement a single-file Java 21 `Main.java` program for **" + chTitle
                        + "** that reads an integer `N` followed by `N` integers and outputs their exact 64-bit sum.",
                "First line: integer `N` (0 <= N <= 1000). Second line: `N` space-separated integers.",
                "Single line containing the 64-bit integer sum.",
                "0 <= N <= 1000; each integer fits within signed 32-bit range; single-file Main.java.",
                "MEDIUM",
                starterCode,
                referenceCode,
                70,
                2000,
                256,
                List.of(
                        new CodingTestCasePayload("3\n10 20 30\n", "60\n", 25),
                        new CodingTestCasePayload("1\n42\n", "42\n", 25)),
                List.of(
                        new CodingTestCasePayload("0\n", "0\n", 25),
                        new CodingTestCasePayload("4\n-5 5 -10 10\n", "0\n", 25)));

        return new ChapterContentSpec(lessons, questions, coding);
    }

    private static List<String> extractSyllabusUnits(String syllabusText, String courseTitle) {
        List<String> units = new ArrayList<>();
        if (syllabusText != null) {
            for (String rawLine : syllabusText.replace("\r\n", "\n").split("\n")) {
                String line = rawLine.trim();
                if (line.length() < 4) {
                    continue;
                }
                if (line.matches("^(?i)(unit|module|chapter|week|\\d+[.)])\\s+.*")) {
                    String cleaned = line.replaceFirst("^(?i)(unit|module|chapter|week)\\s*[0-9ivx]+[:.\\-\\s]*", "")
                            .replaceFirst("^\\d+[.)]\\s*", "")
                            .trim();
                    if (cleaned.length() >= 3 && !units.contains(cleaned)) {
                        units.add(cleaned);
                    }
                }
                if (units.size() >= 6) {
                    break;
                }
            }
        }
        if (units.isEmpty()) {
            String base = (courseTitle != null && !courseTitle.isBlank()) ? courseTitle.trim() : "Curriculum";
            units.add(base + " — Foundations");
            units.add(base + " — Core Techniques & Implementation");
        }
        return units;
    }

    private static String resolveTopic(AiGenerationContext context) {
        if (context != null && context.sourceTitle() != null && !context.sourceTitle().isBlank()) {
            return context.sourceTitle().trim();
        }
        return "Core Concepts";
    }

    private static String excerpt(String raw) {
        String clean = raw == null ? "" : raw.trim();
        if (clean.length() > 140) {
            return clean.substring(0, 140) + "...";
        }
        return clean.isEmpty() ? "Course syllabus topics." : clean;
    }

    private static String truncate(String s, int max) {
        return s.length() <= max ? s : s.substring(0, max);
    }
}
