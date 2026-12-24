package com.assessment.platform;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.assessment.platform.ai.AiProposalDtos;
import com.assessment.platform.ai.AiProposalValidator;
import com.assessment.platform.ai.AiProviderException;
import com.assessment.platform.dto.AiCourseStudioDtos;
import com.assessment.platform.exception.InvalidOperationException;
import com.assessment.platform.service.CodingAssessmentQualityService;
import com.assessment.platform.service.CodingAssessmentQualityService.LifecycleState;
import com.assessment.platform.service.CodingAssessmentQualityService.TestCaseInput;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class CodingAssessmentQualityServiceTests {

    private final CodingAssessmentQualityService quality = new CodingAssessmentQualityService();

    private static final String VALID_STARTER = """
            public class Main {
                public static void main(String[] args) {
                }
            }
            """;

    private static final String VALID_REF = """
            import java.io.FileReader;
            import java.io.FileWriter;
            import java.io.IOException;
            import java.io.InputStreamReader;
            import java.nio.charset.StandardCharsets;

            public class Main {
                public static void main(String[] args) {
                    String filename = "temp_lab_file.txt";
                    try (InputStreamReader r = new InputStreamReader(System.in, StandardCharsets.UTF_8);
                         FileWriter w = new FileWriter(filename, StandardCharsets.UTF_8)) {
                        int ch;
                        while ((ch = r.read()) != -1) w.write(ch);
                    } catch (IOException e) { return; }
                    long chars = 0, words = 0;
                    boolean inWord = false;
                    try (FileReader fr = new FileReader(filename, StandardCharsets.UTF_8)) {
                        int ch;
                        while ((ch = fr.read()) != -1) {
                            chars++;
                            if (Character.isWhitespace(ch)) inWord = false;
                            else if (!inWord) { words++; inWord = true; }
                        }
                    } catch (IOException e) { return; }
                    System.out.println("Characters: " + chars);
                    System.out.println("Words: " + words);
                }
            }
            """;

    @Test
    void outputComparisonHandlesCrLfLfTrailingNewlinesUnicodeAndPreservesMeaningfulWhitespace() {
        assertTrue(CodingAssessmentQualityService.outputsMatch("Characters: 43\r\nWords: 5\r\n", "Characters: 43\nWords: 5"));
        assertTrue(CodingAssessmentQualityService.outputsMatch("Characters: 6\nWords: 1\n", "Characters: 6\nWords: 1"));
        assertTrue(CodingAssessmentQualityService.outputsMatch("Café 🚀  \n", "Café 🚀"));
        assertTrue(CodingAssessmentQualityService.outputsMatch("", ""));
        assertTrue(CodingAssessmentQualityService.outputsMatch("a\n\nb\n", "a\n\nb"));

        // Meaningful leading/internal whitespace must NOT be collapsed
        assertFalse(CodingAssessmentQualityService.outputsMatch("  a  b", "a b"));
        assertFalse(CodingAssessmentQualityService.outputsMatch("Characters: 43\nWords: 5", "Characters: 41\nWords: 5"));

        String diff = CodingAssessmentQualityService.describeOutputMismatch(
                "Characters: 41\nWords: 5", "Characters: 43\nWords: 5");
        assertTrue(diff.contains("Line 1 mismatch"));
        assertTrue(diff.contains("41"));
        assertTrue(diff.contains("43"));
    }

    @Test
    void testCaseQualityRejectsDuplicatesContradictionsZeroWeightsAndMissingVisibility() {
        var dupReport = quality.validateTestCaseQuality(List.of(
                new TestCaseInput(true, "Hello\nWorld", "Characters: 11\nWords: 2", 50),
                new TestCaseInput(false, "Hello\r\nWorld", "Characters: 11\nWords: 2", 50)),
                "stdin", "stdout", "constraints");
        assertFalse(dupReport.passed());
        assertTrue(dupReport.errors().stream().anyMatch(e -> e.contains("duplicates")));

        var contraReport = quality.validateTestCaseQuality(List.of(
                new TestCaseInput(true, "Hello", "Characters: 5\nWords: 1", 50),
                new TestCaseInput(false, "Hello", "Characters: 6\nWords: 1", 50)),
                "stdin", "stdout", "constraints");
        assertFalse(contraReport.passed());
        assertTrue(contraReport.errors().stream().anyMatch(e -> e.contains("contradicts")));

        var missingHidden = quality.validateTestCaseQuality(List.of(
                new TestCaseInput(true, "Hello", "Characters: 5\nWords: 1", 100)),
                "stdin", "stdout", "constraints");
        assertFalse(missingHidden.passed());
        assertTrue(missingHidden.errors().stream().anyMatch(e -> e.contains("hidden test case")));

        var emptyInputAndWhitespace = quality.validateTestCaseQuality(List.of(
                new TestCaseInput(true, "", "Characters: 0\nWords: 0", 50),
                new TestCaseInput(false, "   \n\t", "Characters: 5\nWords: 0", 50)),
                "stdin", "stdout", "constraints");
        assertTrue(emptyInputAndWhitespace.passed());
    }

    @Test
    void aiProposalValidatorRejectsDuplicateTestCasesAndCompilationErrors() {
        var duplicateAiCoding = new AiProposalDtos.RichCodingAssessmentPayload(
                "Lab", "Prompt", "In", "Out", "Cons", "MEDIUM",
                VALID_STARTER, VALID_REF, 70, 2000, 256,
                List.of(new AiProposalDtos.CodingTestCasePayload("abc", "3", 50)),
                List.of(new AiProposalDtos.CodingTestCasePayload("abc", "3", 50)));
        assertThrows(AiProviderException.class, () -> AiProposalValidator.validateRichCodingAssessment(duplicateAiCoding));

        var badCompile = new AiProposalDtos.RichCodingAssessmentPayload(
                "Lab", "Prompt", "In", "Out", "Cons", "MEDIUM",
                VALID_STARTER, "public class Main { broken }", 70, 2000, 256,
                List.of(new AiProposalDtos.CodingTestCasePayload("abc", "3", 50)),
                List.of(new AiProposalDtos.CodingTestCasePayload("def", "3", 50)));
        assertThrows(AiProviderException.class, () -> AiProposalValidator.validateRichCodingAssessment(badCompile));
    }

    @Test
    void lifecycleAndApprovalGateBlockUnvalidatedFailedAndStaleAssessments() {
        assertEquals(LifecycleState.DRAFT, CodingAssessmentQualityService.computeLifecycleState("DRAFT", "UNVALIDATED", "PENDING_REVIEW", false));
        assertEquals(LifecycleState.VALIDATING, CodingAssessmentQualityService.computeLifecycleState("DRAFT", "QUEUED", "PENDING_REVIEW", false));
        assertEquals(LifecycleState.VALIDATION_FAILED, CodingAssessmentQualityService.computeLifecycleState("DRAFT", "INVALID", "PENDING_REVIEW", false));
        assertEquals(LifecycleState.DRAFT, CodingAssessmentQualityService.computeLifecycleState("DRAFT", "VALID", "PENDING_REVIEW", true));
        assertEquals(LifecycleState.PENDING_FACULTY_REVIEW, CodingAssessmentQualityService.computeLifecycleState("DRAFT", "VALID", "PENDING_REVIEW", false));
        assertEquals(LifecycleState.APPROVED, CodingAssessmentQualityService.computeLifecycleState("DRAFT", "VALID", "APPROVED", false));
        assertEquals(LifecycleState.PUBLISHED, CodingAssessmentQualityService.computeLifecycleState("PUBLISHED", "VALID", "APPROVED", false));

        Instant now = Instant.now();
        var invalidCp = new AiCourseStudioDtos.ReviewStudioCodingProblemDto(
                UUID.randomUUID(), UUID.randomUUID(), "Text File Word and Character Counter",
                "Prompt", "In", "Out", "Cons", "MEDIUM", VALID_STARTER, VALID_REF,
                70, 2000, 256, "INVALID", "REFERENCE_SOLUTION", "Wrong answer", now,
                List.of(new AiCourseStudioDtos.ReviewStudioCodingCaseDto(UUID.randomUUID(), UUID.randomUUID(), 1, true, "Hello World\nJava File Handling", "Characters: 30\nWords: 5", 50, now)),
                List.of(new AiCourseStudioDtos.ReviewStudioCodingCaseDto(UUID.randomUUID(), UUID.randomUUID(), 2, false, "Object Oriented Programming\nCSC2104 Streams", "Characters: 43\nWords: 5", 50, now)),
                List.of(), now, now, "FAILED", "COMPLETED", false);

        assertThrows(InvalidOperationException.class, () -> quality.assertCanApproveOrPublish(invalidCp, false));

        var validButStaleCp = new AiCourseStudioDtos.ReviewStudioCodingProblemDto(
                invalidCp.id(), invalidCp.chapterId(), invalidCp.title(),
                invalidCp.promptMarkdown(), invalidCp.inputFormat(), invalidCp.outputFormat(),
                invalidCp.constraintsText(), invalidCp.difficulty(), invalidCp.starterCode(),
                invalidCp.referenceSolutionCode(), 70, 2000, 256, "VALID", "REFERENCE_SOLUTION", "Passed", now,
                invalidCp.publicTestCases(), invalidCp.hiddenTestCases(),
                List.of(), now, now, "PASSED", "COMPLETED", false);

        assertThrows(InvalidOperationException.class, () -> quality.assertCanApproveOrPublish(validButStaleCp, true));
        quality.assertCanApproveOrPublish(validButStaleCp, false);
    }

    @Test
    void csc2103GraphBfsMismatchAndBoundedAutoRepairRegression() {
        // Exact CSC2103 Graph BFS Shortest Path & Degree Counter Case #2 regression:
        // Input: "3 1\n0 1\n0 2" (3 vertices, 1 edge 0-1, query start=0 target=2)
        String workerActual = "Vertex 0: 1\nVertex 1: 1\nVertex 2: 0\nBFS Distance: -1\n";
        String hallucinatedExpected = "Vertex 0: 2\nVertex 1: 1\nVertex 2: 1\nBFS Distance: 1";
        assertFalse(CodingAssessmentQualityService.outputsMatch(workerActual, hallucinatedExpected));
        assertTrue(CodingAssessmentQualityService.outputsMatch(workerActual, "Vertex 0: 1\nVertex 1: 1\nVertex 2: 0\nBFS Distance: -1"));
        String mismatch = CodingAssessmentQualityService.describeOutputMismatch(hallucinatedExpected, workerActual);
        assertTrue(mismatch.contains("Line 1 mismatch"));

        // Verify bounded auto-repair in AdminCodingValidationService (<= 2 AI repair attempts, never silent accept)
        var studioRepo = org.mockito.Mockito.mock(com.assessment.platform.repository.AiCourseStudioJdbcRepository.class);
        var audit = org.mockito.Mockito.mock(com.assessment.platform.audit.AuditService.class);
        var repairRepo = org.mockito.Mockito.mock(com.assessment.platform.repository.CodingAssessmentRepairJdbcRepository.class);
        var repairService = org.mockito.Mockito.mock(com.assessment.platform.service.CodingAssessmentRepairService.class);

        UUID problemId = UUID.randomUUID();
        UUID versionId = UUID.randomUUID();
        UUID adminId = UUID.randomUUID();
        UUID starterSubId = UUID.randomUUID();
        UUID refSubId = UUID.randomUUID();
        var snap = new com.assessment.platform.repository.AiCourseStudioJdbcRepository.ValidationProblemSnapshot(
                problemId, versionId, "DRAFT", VALID_STARTER, VALID_REF,
                "QUEUED", "REFERENCE_SOLUTION", starterSubId, refSubId,
                "Running", null, 2, 2);
        org.mockito.Mockito.when(studioRepo.findValidationSnapshot(problemId)).thenReturn(java.util.Optional.of(snap));
        org.mockito.Mockito.when(repairRepo.isSubmissionCurrentForProblem(problemId, refSubId)).thenReturn(true);
        org.mockito.Mockito.when(studioRepo.findValidationSubmissionStatus(refSubId)).thenReturn(java.util.Optional.of(
                new com.assessment.platform.repository.AiCourseStudioJdbcRepository.SubmissionStatusSnapshot(
                        refSubId, "FAILED", null, 3, 4)));

        var validationService = new com.assessment.platform.service.AdminCodingValidationService(
                studioRepo, audit, 45, 15, repairRepo);
        validationService.setRepairService(repairService);

        // Attempt 1 (< 2): triggers bounded proposal-first AI repair
        org.mockito.Mockito.when(repairRepo.hasPendingProposal(problemId)).thenReturn(false);
        org.mockito.Mockito.when(repairRepo.countAiRepairProposals(problemId)).thenReturn(0);
        validationService.syncAndGetValidationStatus(problemId, adminId);
        org.mockito.Mockito.verify(repairService, org.mockito.Mockito.times(1)).generate(
                org.mockito.Mockito.eq(problemId), org.mockito.Mockito.any(), org.mockito.Mockito.eq(adminId), org.mockito.Mockito.isNull());

        // Attempt >= 2: stops AI calls and marks manual review required
        org.mockito.Mockito.when(repairRepo.countAiRepairProposals(problemId)).thenReturn(2);
        validationService.syncAndGetValidationStatus(problemId, adminId);
        org.mockito.Mockito.verify(repairService, org.mockito.Mockito.times(1)).generate(
                org.mockito.Mockito.any(), org.mockito.Mockito.any(), org.mockito.Mockito.any(), org.mockito.Mockito.any());
        org.mockito.Mockito.verify(studioRepo).updateCodingProblemValidationOutcome(
                org.mockito.Mockito.eq(problemId),
                org.mockito.Mockito.eq("INVALID"),
                org.mockito.Mockito.contains("manual review required"));
    }
}
