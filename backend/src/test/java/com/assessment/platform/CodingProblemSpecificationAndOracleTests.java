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
import com.assessment.platform.service.CodingAssessmentQualityService.TestCaseInput;
import com.assessment.platform.service.CodingProblemOracleEngine;
import com.assessment.platform.service.CodingProblemSpecification;
import com.assessment.platform.service.CodingProblemSpecification.ProblemFamily;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class CodingProblemSpecificationAndOracleTests {

    private static final String BFS_STARTER = """
            import java.util.*;

            public class Main {
                public static void main(String[] args) {
                    // TODO
                }
            }
            """;

    private static final String BFS_REF = """
            import java.util.*;

            public class Main {
                public static void main(String[] args) {
                    Scanner scanner = new Scanner(System.in);
                    if (!scanner.hasNextInt()) return;
                    int v = scanner.nextInt();
                    int e = scanner.nextInt();
                    List<List<Integer>> adj = new ArrayList<>();
                    for (int i = 0; i < v; i++) adj.add(new ArrayList<>());
                    for (int i = 0; i < e; i++) {
                        int u = scanner.nextInt();
                        int w = scanner.nextInt();
                        adj.get(u).add(w);
                        adj.get(w).add(u);
                    }
                    int start = scanner.nextInt();
                    int target = scanner.nextInt();
                    for (int i = 0; i < v; i++) {
                        System.out.println("Vertex " + i + ": " + adj.get(i).size());
                    }
                    int[] dist = new int[v];
                    Arrays.fill(dist, -1);
                    Queue<Integer> q = new ArrayDeque<>();
                    dist[start] = 0;
                    q.add(start);
                    while (!q.isEmpty()) {
                        int curr = q.poll();
                        for (int nxt : adj.get(curr)) {
                            if (dist[nxt] == -1) {
                                dist[nxt] = dist[curr] + 1;
                                q.add(nxt);
                            }
                        }
                    }
                    System.out.println("BFS Distance: " + dist[target]);
                }
            }
            """;

    private static final String TEXT_REF = """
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
    void csc2103GraphBfsHallucinatedExpectedOutputIsRejectedByIndependentOracleAndAiValidator() {
        String title = "Graph BFS Shortest Path & Degree Counter";
        String prompt = "Given an undirected unweighted graph with V vertices (0 to V-1) and E edges, print each vertex degree as 'Vertex i: d' and 'BFS Distance: dist' from start to target.";
        String inputFmt = "First line: V E (number of vertices and edges). Next E lines: edge u v. Final line: start target.";
        String outputFmt = "Vertex 0: d0 ... BFS Distance: dist";
        String constraints = "1 <= V <= 100, 0 <= E <= 500";

        var spec = CodingProblemSpecification.inferAndValidate(title, prompt, inputFmt, outputFmt, constraints);
        assertTrue(spec.valid());
        assertEquals(ProblemFamily.GRAPHS_BFS_DFS_SHORTEST_PATH, spec.family());

        // Real CSC2103 failing case: "3 1\n0 1\n0 2" -> hallucinated 2,1,1 / dist 1
        var badOracle = CodingProblemOracleEngine.verifyProblem(spec, title, prompt, outputFmt, List.of(
                new TestCaseInput(true, "4 4\n0 1\n0 2\n1 2\n2 3\n0 3", "Vertex 0: 2\nVertex 1: 2\nVertex 2: 3\nVertex 3: 1\nBFS Distance: 2", 25),
                new TestCaseInput(true, "3 1\n0 1\n0 2", "Vertex 0: 2\nVertex 1: 1\nVertex 2: 1\nBFS Distance: 1", 25),
                new TestCaseInput(false, "3 0\n0 2", "Vertex 0: 0\nVertex 1: 0\nVertex 2: 0\nBFS Distance: -1", 25),
                new TestCaseInput(false, "5 5\n0 1\n1 2\n2 3\n3 4\n0 4\n0 3", "Vertex 0: 2\nVertex 1: 2\nVertex 2: 2\nVertex 3: 2\nVertex 4: 2\nBFS Distance: 2", 25)));
        assertTrue(badOracle.oracleSupported());
        assertFalse(badOracle.passed());
        assertTrue(badOracle.caseResults().get(1).oracleExpectedOutput().contains("Vertex 0: 1\nVertex 1: 1\nVertex 2: 0\nBFS Distance: -1"));

        var badAiPayload = new AiProposalDtos.RichCodingAssessmentPayload(
                title, prompt, inputFmt, outputFmt, constraints, "MEDIUM",
                BFS_STARTER, BFS_REF, 70, 2000, 256,
                List.of(
                        new AiProposalDtos.CodingTestCasePayload("4 4\n0 1\n0 2\n1 2\n2 3\n0 3", "Vertex 0: 2\nVertex 1: 2\nVertex 2: 3\nVertex 3: 1\nBFS Distance: 2", 25),
                        new AiProposalDtos.CodingTestCasePayload("3 1\n0 1\n0 2", "Vertex 0: 2\nVertex 1: 1\nVertex 2: 1\nBFS Distance: 1", 25)),
                List.of(
                        new AiProposalDtos.CodingTestCasePayload("3 0\n0 2", "Vertex 0: 0\nVertex 1: 0\nVertex 2: 0\nBFS Distance: -1", 25),
                        new AiProposalDtos.CodingTestCasePayload("5 5\n0 1\n1 2\n2 3\n3 4\n0 4\n0 3", "Vertex 0: 2\nVertex 1: 2\nVertex 2: 2\nVertex 3: 2\nVertex 4: 2\nBFS Distance: 2", 25)));
        assertThrows(AiProviderException.class, () -> AiProposalValidator.validateRichCodingAssessment(badAiPayload));

        // Corrected CSC2103 Case #2 passes independent oracle & AiProposalValidator
        var goodAiPayload = new AiProposalDtos.RichCodingAssessmentPayload(
                title, prompt, inputFmt, outputFmt, constraints, "MEDIUM",
                BFS_STARTER, BFS_REF, 70, 2000, 256,
                List.of(
                        new AiProposalDtos.CodingTestCasePayload("4 4\n0 1\n0 2\n1 2\n2 3\n0 3", "Vertex 0: 2\nVertex 1: 2\nVertex 2: 3\nVertex 3: 1\nBFS Distance: 2", 25),
                        new AiProposalDtos.CodingTestCasePayload("3 1\n0 1\n0 2", "Vertex 0: 1\nVertex 1: 1\nVertex 2: 0\nBFS Distance: -1", 25)),
                List.of(
                        new AiProposalDtos.CodingTestCasePayload("3 0\n0 2", "Vertex 0: 0\nVertex 1: 0\nVertex 2: 0\nBFS Distance: -1", 25),
                        new AiProposalDtos.CodingTestCasePayload("5 5\n0 1\n1 2\n2 3\n3 4\n0 4\n0 3", "Vertex 0: 2\nVertex 1: 2\nVertex 2: 2\nVertex 3: 2\nVertex 4: 2\nBFS Distance: 2", 25)));
        AiProposalValidator.validateRichCodingAssessment(goodAiPayload);
    }

    @Test
    void textFileCounterOracleCatches41Vs43AndVerifiesTrailingNewline() {
        String title = "Text File Word and Character Counter";
        String prompt = "Read stdin into a file via FileWriter, read back via FileReader, and print 'Characters: <count>' and 'Words: <count>'.";
        String inputFmt = "Arbitrary UTF-8 text until EOF";
        String outputFmt = "Characters: count\nWords: count";
        String constraints = "1 <= length <= 10000";

        var spec = CodingProblemSpecification.inferAndValidate(title, prompt, inputFmt, outputFmt, constraints);
        assertTrue(spec.valid());
        assertEquals(ProblemFamily.FILE_HANDLING, spec.family());

        var badOracle = CodingProblemOracleEngine.verifyProblem(spec, title, prompt, outputFmt, List.of(
                new TestCaseInput(true, "Hello World\nJava File Handling", "Characters: 30\nWords: 5", 50),
                new TestCaseInput(false, "Object Oriented Programming\nCSC2104 Streams", "Characters: 41\nWords: 5", 50)));
        assertFalse(badOracle.passed());

        var goodOracle = CodingProblemOracleEngine.verifyProblem(spec, title, prompt, outputFmt, List.of(
                new TestCaseInput(true, "Hello World\nJava File Handling", "Characters: 30\nWords: 5", 30),
                new TestCaseInput(false, "Object Oriented Programming\nCSC2104 Streams", "Characters: 43\nWords: 5", 40),
                new TestCaseInput(false, "Hello\n", "Characters: 6\nWords: 1", 30)));
        assertTrue(goodOracle.passed());

        var badTextAi = new AiProposalDtos.RichCodingAssessmentPayload(
                title, prompt, inputFmt, outputFmt, constraints, "MEDIUM",
                BFS_STARTER, TEXT_REF, 70, 2000, 256,
                List.of(new AiProposalDtos.CodingTestCasePayload("Hello World\nJava File Handling", "Characters: 30\nWords: 5", 50)),
                List.of(new AiProposalDtos.CodingTestCasePayload("Object Oriented Programming\nCSC2104 Streams", "Characters: 41\nWords: 5", 50)));
        assertThrows(AiProviderException.class, () -> AiProposalValidator.validateRichCodingAssessment(badTextAi));
    }

    @Test
    void ambiguousSpecsMalformedInputsAndUnsupportedOraclesFailClosed() {
        var ambiguousGraph = CodingProblemSpecification.inferAndValidate(
                "Graph BFS", "Find shortest path", "Some numbers", "Some output", "n <= 100");
        assertFalse(ambiguousGraph.valid());

        var validGraphSpec = CodingProblemSpecification.inferAndValidate(
                "Graph BFS", "BFS shortest path on undirected graph with V vertices and E edges",
                "Line 1: V E (vertices and edges). Next E lines: edge u v. Final line: start target.",
                "Vertex i: d\nBFS Distance: dist", "1 <= V <= 100");
        var malformed = CodingProblemOracleEngine.verifyProblem(
                validGraphSpec, "Graph BFS", "Vertex i: d and BFS Distance:", "Vertex i: d\nBFS Distance: dist",
                List.of(new TestCaseInput(true, "3 2\n0 1\n0 2", "Vertex 0: 2\nVertex 1: 1\nVertex 2: 1\nBFS Distance: 1", 100)));
        assertFalse(malformed.passed());

        // Unsupported family honestly marks oracleSupported=false and requiresManualReview=true
        var dpSpec = CodingProblemSpecification.inferAndValidate(
                "0/1 Knapsack DP", "Solve knapsack using dynamic programming", "N W then items", "Max value", "1 <= N <= 100");
        assertEquals(ProblemFamily.DYNAMIC_PROGRAMMING, dpSpec.family());
        var dpOracle = CodingProblemOracleEngine.verifyProblem(dpSpec, "0/1 Knapsack DP", "knapsack", "Max value",
                List.of(new TestCaseInput(true, "2 5\n1 10\n2 20", "30", 100)));
        assertFalse(dpOracle.oracleSupported());
        assertTrue(dpOracle.requiresManualReview());

        // Approval gate blocks even if validationStatus == VALID when independent oracle fails
        Instant now = Instant.now();
        var quality = new CodingAssessmentQualityService();
        var validStatusButWrongOracle = new AiCourseStudioDtos.ReviewStudioCodingProblemDto(
                UUID.randomUUID(), UUID.randomUUID(), "Graph BFS Shortest Path & Degree Counter",
                "Undirected graph with V vertices and E edges. Print Vertex i: d and BFS Distance: dist.",
                "Line 1: V E. Next E lines: edge u v. Final line: start target.",
                "Vertex i: d\nBFS Distance: dist", "1 <= V <= 100", "MEDIUM",
                BFS_STARTER, BFS_REF, 70, 2000, 256, "VALID", "REFERENCE_SOLUTION", "Passed", now,
                List.of(new AiCourseStudioDtos.ReviewStudioCodingCaseDto(
                        UUID.randomUUID(), UUID.randomUUID(), 1, true, "3 1\n0 1\n0 2", "Vertex 0: 2\nVertex 1: 1\nVertex 2: 1\nBFS Distance: 1", 50, now)),
                List.of(new AiCourseStudioDtos.ReviewStudioCodingCaseDto(
                        UUID.randomUUID(), UUID.randomUUID(), 2, false, "3 0\n0 2", "Vertex 0: 0\nVertex 1: 0\nVertex 2: 0\nBFS Distance: -1", 50, now)),
                List.of(), now, now, "PASSED", "COMPLETED", false);
        assertThrows(InvalidOperationException.class, () -> quality.assertCanApproveOrPublish(validStatusButWrongOracle, false));
    }

    @Test
    void proposeOracleCorrectionFixesCsc2103DespiteAiLimitAndPreventsDuplicates() {
        var studio = org.mockito.Mockito.mock(com.assessment.platform.repository.AiCourseStudioJdbcRepository.class);
        var repairs = org.mockito.Mockito.mock(com.assessment.platform.repository.CodingAssessmentRepairJdbcRepository.class);
        var ai = org.mockito.Mockito.mock(com.assessment.platform.ai.AiProvider.class);
        var review = org.mockito.Mockito.mock(com.assessment.platform.service.AdminReviewStudioService.class);
        var audit = org.mockito.Mockito.mock(com.assessment.platform.audit.AuditService.class);

        var repairService = new com.assessment.platform.service.CodingAssessmentRepairService(studio, repairs, ai, review, audit);

        UUID problemId = UUID.randomUUID();
        UUID versionId = UUID.randomUUID();
        UUID adminId = UUID.randomUUID();
        Instant now = Instant.now();

        var bfsWithBadCase2 = new AiCourseStudioDtos.ReviewStudioCodingProblemDto(
                problemId, UUID.randomUUID(), "Graph BFS Shortest Path & Degree Counter",
                "Given an undirected unweighted graph with V vertices (0 to V-1) and E edges, print 'Vertex i: d' and 'BFS Distance: dist'.",
                "Line 1: V E (vertices and edges). Next E lines: edge u v. Final line: start target.",
                "Vertex i: d\nBFS Distance: dist", "1 <= V <= 100", "MEDIUM",
                BFS_STARTER, BFS_REF, 70, 2000, 256, "INVALID", "REFERENCE_SOLUTION", "Failed 3/4", now,
                List.of(
                        new AiCourseStudioDtos.ReviewStudioCodingCaseDto(UUID.randomUUID(), problemId, 1, true, "4 4\n0 1\n0 2\n1 2\n2 3\n0 3", "Vertex 0: 2\nVertex 1: 2\nVertex 2: 3\nVertex 3: 1\nBFS Distance: 2", 25, now),
                        new AiCourseStudioDtos.ReviewStudioCodingCaseDto(UUID.randomUUID(), problemId, 2, true, "3 1\n0 1\n0 2", "Vertex 0: 2\nVertex 1: 1\nVertex 2: 1\nBFS Distance: 1", 25, now)),
                List.of(
                        new AiCourseStudioDtos.ReviewStudioCodingCaseDto(UUID.randomUUID(), problemId, 3, false, "3 0\n0 2", "Vertex 0: 0\nVertex 1: 0\nVertex 2: 0\nBFS Distance: -1", 25, now),
                        new AiCourseStudioDtos.ReviewStudioCodingCaseDto(UUID.randomUUID(), problemId, 4, false, "5 5\n0 1\n1 2\n2 3\n3 4\n0 4\n0 3", "Vertex 0: 2\nVertex 1: 2\nVertex 2: 2\nVertex 3: 2\nVertex 4: 2\nBFS Distance: 2", 25, now)),
                List.of(), now, now, "FAILED", "COMPLETED", false);

        org.mockito.Mockito.when(studio.findValidationSnapshot(problemId)).thenReturn(java.util.Optional.of(
                new com.assessment.platform.repository.AiCourseStudioJdbcRepository.ValidationProblemSnapshot(
                        problemId, versionId, "DRAFT", BFS_STARTER, BFS_REF, "INVALID", "REFERENCE_SOLUTION", null, null, "Failed", null, 4, 4)));
        org.mockito.Mockito.when(studio.findReviewCodingProblem(problemId)).thenReturn(java.util.Optional.of(bfsWithBadCase2));
        org.mockito.Mockito.when(repairs.hasPendingProposal(problemId)).thenReturn(false);
        org.mockito.Mockito.when(repairs.hasIdenticalProposalForProblem(org.mockito.Mockito.eq(problemId), org.mockito.Mockito.any())).thenReturn(false);
        org.mockito.Mockito.when(repairs.findContentRevision(problemId)).thenReturn(4L);
        org.mockito.Mockito.doAnswer(inv -> {
            UUID pid = inv.getArgument(0);
            AiCourseStudioDtos.SaveFullCodingProblemRequest snap = inv.getArgument(7);
            List<String> ch = inv.getArgument(8);
            org.mockito.Mockito.when(repairs.findProposal(pid)).thenReturn(java.util.Optional.of(
                    new AiCourseStudioDtos.CodingRepairProposalDto(
                            pid, problemId, "PUBLIC_TEST_CASES", "MANUAL", "PENDING", now, snap, ch, adminId, now, null, null)));
            return null;
        }).when(repairs).insertProposal(org.mockito.Mockito.any(), org.mockito.Mockito.eq(problemId), org.mockito.Mockito.eq(now),
                org.mockito.Mockito.any(), org.mockito.Mockito.any(), org.mockito.Mockito.eq("PUBLIC_TEST_CASES"),
                org.mockito.Mockito.eq("MANUAL"), org.mockito.Mockito.any(), org.mockito.Mockito.eq(List.of("publicTestCases")), org.mockito.Mockito.eq(adminId));

        var created = repairService.proposeOracleCorrection(problemId, adminId, "127.0.0.1");
        assertTrue(created.isPresent());
        assertEquals("PENDING", created.get().status());
        assertEquals(List.of("publicTestCases"), created.get().changedFields());
        assertEquals("Vertex 0: 1\nVertex 1: 1\nVertex 2: 0\nBFS Distance: -1",
                created.get().proposedAssessment().publicTestCases().get(1).expectedOutput());
        // Never silently modifies active assessment
        org.mockito.Mockito.verify(review, org.mockito.Mockito.never()).saveFullCodingProblem(org.mockito.Mockito.any(), org.mockito.Mockito.any(), org.mockito.Mockito.any(), org.mockito.Mockito.any());

        // Duplicate proposal prevention
        org.mockito.Mockito.when(repairs.hasIdenticalProposalForProblem(org.mockito.Mockito.eq(problemId), org.mockito.Mockito.any())).thenReturn(true);
        assertTrue(repairService.proposeOracleCorrection(problemId, adminId, "127.0.0.1").isEmpty());
    }
}
