package com.assessment.platform.service;

import com.assessment.platform.service.CodingAssessmentQualityService.TestCaseInput;
import com.assessment.platform.service.CodingProblemSpecification.ProblemFamily;
import com.assessment.platform.service.CodingProblemSpecification.StructuredSpec;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Queue;

/**
 * Independent deterministic test-oracle and metamorphic verification engine.
 * Never executes AI-generated Java code inside Spring Boot; instead derives independent
 * expected outputs for supported problem families and validates grammar + metamorphic properties.
 */
public final class CodingProblemOracleEngine {

    private CodingProblemOracleEngine() {
    }

    public record CaseVerification(
            int caseOrder,
            boolean isPublic,
            boolean oracleChecked,
            boolean passed,
            String oracleExpectedOutput,
            String storedExpectedOutput,
            String diagnostic) {
    }

    public record OracleVerificationResult(
            ProblemFamily family,
            boolean oracleSupported,
            boolean passed,
            boolean requiresManualReview,
            List<CaseVerification> caseResults,
            List<String> metamorphicChecks,
            List<String> errors) {
    }

    public interface ProblemOracle {
        ProblemFamily family();
        boolean supports(StructuredSpec spec, String combinedLower);
        OracleVerificationResult verify(StructuredSpec spec, List<TestCaseInput> cases);
    }

    private static final List<ProblemOracle> REGISTERED_ORACLES = List.of(
            new GraphBfsDegreeOracle(),
            new TextFileCounterOracle()
    );

    public static OracleVerificationResult verifyProblem(
            StructuredSpec spec,
            String title,
            String promptMarkdown,
            String outputFormat,
            List<TestCaseInput> cases) {
        if (spec == null || !spec.valid()) {
            return new OracleVerificationResult(
                    spec != null ? spec.family() : ProblemFamily.CUSTOM,
                    false,
                    false,
                    true,
                    List.of(),
                    List.of(),
                    spec != null ? spec.ambiguityErrors() : List.of("Missing structured problem specification."));
        }
        String combined = ((title == null ? "" : title) + " " + (promptMarkdown == null ? "" : promptMarkdown) + " "
                + (outputFormat == null ? "" : outputFormat)).toLowerCase(Locale.ROOT);

        for (ProblemOracle oracle : REGISTERED_ORACLES) {
            if (oracle.supports(spec, combined)) {
                return oracle.verify(spec, cases);
            }
        }

        return new OracleVerificationResult(
                spec.family(),
                false,
                true,
                true,
                List.of(),
                List.of("No independent deterministic oracle registered for this exact prompt variant; requires Java 21 worker + faculty review."),
                List.of());
    }

    /**
     * When a deterministic oracle supports the specification and all inputs are valid,
     * returns test cases with oracle-derived expected outputs (preserving original inputs and weights).
     */
    public static List<TestCaseInput> deriveExpectedOutputsIfSupported(
            StructuredSpec spec,
            String title,
            String promptMarkdown,
            String outputFormat,
            List<TestCaseInput> cases) {
        OracleVerificationResult result = verifyProblem(spec, title, promptMarkdown, outputFormat, cases);
        if (!result.oracleSupported() || result.caseResults().size() != cases.size()) {
            return cases;
        }
        List<TestCaseInput> derived = new ArrayList<>(cases.size());
        for (int i = 0; i < cases.size(); i++) {
            TestCaseInput orig = cases.get(i);
            CaseVerification cv = result.caseResults().get(i);
            if (cv.oracleExpectedOutput() != null && !cv.oracleExpectedOutput().isBlank()) {
                derived.add(new TestCaseInput(orig.isPublic(), orig.inputData(), cv.oracleExpectedOutput(), orig.weight()));
            } else {
                return cases;
            }
        }
        return List.copyOf(derived);
    }

    private static final class GraphBfsDegreeOracle implements ProblemOracle {
        @Override
        public ProblemFamily family() {
            return ProblemFamily.GRAPHS_BFS_DFS_SHORTEST_PATH;
        }

        @Override
        public boolean supports(StructuredSpec spec, String combinedLower) {
            return spec.family() == ProblemFamily.GRAPHS_BFS_DFS_SHORTEST_PATH
                    && combinedLower.contains("vertex ") && combinedLower.contains("bfs distance");
        }

        @Override
        public OracleVerificationResult verify(StructuredSpec spec, List<TestCaseInput> cases) {
            return verifyGraphBfsDegreeCounter(spec, cases);
        }
    }

    private static final class TextFileCounterOracle implements ProblemOracle {
        @Override
        public ProblemFamily family() {
            return ProblemFamily.FILE_HANDLING;
        }

        @Override
        public boolean supports(StructuredSpec spec, String combinedLower) {
            return spec.family() == ProblemFamily.FILE_HANDLING
                    && combinedLower.contains("characters:") && combinedLower.contains("words:");
        }

        @Override
        public OracleVerificationResult verify(StructuredSpec spec, List<TestCaseInput> cases) {
            return verifyTextFileWordAndCharCounter(spec, cases);
        }
    }

    /**
     * Independent oracle for Graph BFS Shortest Path & Degree Counter:
     * Strictly parses line 1 (V E), next E lines (u v), and final query (start target).
     * Never treats the final start-target query line as an edge.
     */
    private static OracleVerificationResult verifyGraphBfsDegreeCounter(StructuredSpec spec, List<TestCaseInput> cases) {
        List<CaseVerification> results = new ArrayList<>();
        List<String> errors = new ArrayList<>();
        List<String> metamorphic = new ArrayList<>();
        boolean directed = spec.graphSpec() != null && spec.graphSpec().directed();

        for (int idx = 0; idx < cases.size(); idx++) {
            TestCaseInput tc = cases.get(idx);
            int order = idx + 1;
            String normalizedInput = tc.inputData() == null ? "" : tc.inputData().replace("\r\n", "\n").trim();
            if (normalizedInput.isEmpty()) {
                errors.add("Case #" + order + ": empty graph input.");
                results.add(new CaseVerification(order, tc.isPublic(), true, false, "", tc.expectedOutput(), "Empty graph input"));
                continue;
            }
            String[] tokens = normalizedInput.split("\\s+");
            if (tokens.length < 4) {
                errors.add("Case #" + order + ": malformed graph input (expected V, E, edges, start, target).");
                results.add(new CaseVerification(order, tc.isPublic(), true, false, "", tc.expectedOutput(), "Too few tokens"));
                continue;
            }
            try {
                int v = Integer.parseInt(tokens[0]);
                int e = Integer.parseInt(tokens[1]);
                int expectedTokens = 2 + (2 * e) + 2;
                if (v <= 0 || e < 0 || tokens.length != expectedTokens) {
                    String msg = "Case #" + order + ": expected exactly " + expectedTokens + " tokens for V=" + v + ", E=" + e + " plus start/target query, found " + tokens.length + ".";
                    errors.add(msg);
                    results.add(new CaseVerification(order, tc.isPublic(), true, false, "", tc.expectedOutput(), msg));
                    continue;
                }

                List<List<Integer>> adj = new ArrayList<>(v);
                for (int i = 0; i < v; i++) {
                    adj.add(new ArrayList<>());
                }
                int cursor = 2;
                for (int i = 0; i < e; i++) {
                    int u = Integer.parseInt(tokens[cursor++]);
                    int w = Integer.parseInt(tokens[cursor++]);
                    if (u < 0 || u >= v || w < 0 || w >= v) {
                        throw new IllegalArgumentException("Vertex index out of bounds [0, " + (v - 1) + "]: " + u + ", " + w);
                    }
                    adj.get(u).add(w);
                    if (!directed) {
                        adj.get(w).add(u);
                    }
                }
                int start = Integer.parseInt(tokens[cursor++]);
                int target = Integer.parseInt(tokens[cursor]);
                if (start < 0 || start >= v || target < 0 || target >= v) {
                    throw new IllegalArgumentException("Query vertex out of bounds [0, " + (v - 1) + "]: " + start + ", " + target);
                }

                int degreeSum = 0;
                StringBuilder expected = new StringBuilder();
                for (int i = 0; i < v; i++) {
                    int deg = adj.get(i).size();
                    degreeSum += deg;
                    expected.append("Vertex ").append(i).append(": ").append(deg).append('\n');
                }
                if (!directed && degreeSum != 2 * e) {
                    errors.add("Case #" + order + ": handshaking lemma invariant violated.");
                }

                int dist = bfsShortestDistance(v, adj, start, target);
                if (start == target && dist != 0) {
                    errors.add("Case #" + order + ": self-distance invariant BFS(u,u)==0 violated.");
                }
                expected.append("BFS Distance: ").append(dist);

                String oracleOut = expected.toString();
                boolean match = CodingAssessmentQualityService.outputsMatch(oracleOut, tc.expectedOutput());
                String diag = match
                        ? "Oracle matched stored expected output."
                        : CodingAssessmentQualityService.describeOutputMismatch(tc.expectedOutput(), oracleOut);
                if (!match) {
                    errors.add("Case #" + order + " (" + (tc.isPublic() ? "Public" : "Hidden") + "): " + diag);
                }
                results.add(new CaseVerification(order, tc.isPublic(), true, match, oracleOut, tc.expectedOutput(), diag));
            } catch (Exception ex) {
                String msg = "Case #" + order + ": invalid graph input (" + ex.getMessage() + ").";
                errors.add(msg);
                results.add(new CaseVerification(order, tc.isPublic(), true, false, "", tc.expectedOutput(), msg));
            }
        }
        metamorphic.add("Verified handshaking lemma (sum of undirected degrees == 2*E) and BFS(u,u)==0.");
        return new OracleVerificationResult(
                spec.family(),
                true,
                errors.isEmpty(),
                !errors.isEmpty(),
                List.copyOf(results),
                List.copyOf(metamorphic),
                List.copyOf(errors));
    }

    private static int bfsShortestDistance(int v, List<List<Integer>> adj, int start, int target) {
        if (start == target) {
            return 0;
        }
        int[] dist = new int[v];
        Arrays.fill(dist, -1);
        Queue<Integer> queue = new ArrayDeque<>();
        dist[start] = 0;
        queue.add(start);
        while (!queue.isEmpty()) {
            int curr = queue.poll();
            if (curr == target) {
                return dist[curr];
            }
            for (int next : adj.get(curr)) {
                if (dist[next] == -1) {
                    dist[next] = dist[curr] + 1;
                    queue.add(next);
                }
            }
        }
        return -1;
    }

    /**
     * Independent oracle for Text File Word and Character Counter:
     * Counts every LF-normalized character (including trailing newlines at EOF) and
     * whitespace-separated words, OS-independently.
     */
    private static OracleVerificationResult verifyTextFileWordAndCharCounter(StructuredSpec spec, List<TestCaseInput> cases) {
        List<CaseVerification> results = new ArrayList<>();
        List<String> errors = new ArrayList<>();

        for (int idx = 0; idx < cases.size(); idx++) {
            TestCaseInput tc = cases.get(idx);
            int order = idx + 1;
            String raw = tc.inputData() == null ? "" : tc.inputData().replace("\r\n", "\n");
            long charCount = raw.length();
            long wordCount = countWhitespaceWords(raw);
            String oracleOut = "Characters: " + charCount + "\nWords: " + wordCount;

            // Metamorphic check: appending '\n' increases charCount by 1 and preserves wordCount
            if (countWhitespaceWords(raw + "\n") != wordCount || (raw + "\n").length() != charCount + 1) {
                errors.add("Case #" + order + ": trailing-newline metamorphic property failed.");
            }

            boolean match = CodingAssessmentQualityService.outputsMatch(oracleOut, tc.expectedOutput());
            String diag = match
                    ? "Oracle matched stored expected output."
                    : CodingAssessmentQualityService.describeOutputMismatch(tc.expectedOutput(), oracleOut);
            if (!match) {
                errors.add("Case #" + order + " (" + (tc.isPublic() ? "Public" : "Hidden") + "): " + diag);
            }
            results.add(new CaseVerification(order, tc.isPublic(), true, match, oracleOut, tc.expectedOutput(), diag));
        }

        return new OracleVerificationResult(
                spec.family(),
                true,
                errors.isEmpty(),
                !errors.isEmpty(),
                List.copyOf(results),
                List.of("Verified trailing-newline preservation (appending '\\n' increments Characters by 1 without changing Words)."),
                List.copyOf(errors));
    }

    private static long countWhitespaceWords(String text) {
        long words = 0;
        boolean inWord = false;
        for (int i = 0; i < text.length(); i++) {
            if (Character.isWhitespace(text.charAt(i))) {
                inWord = false;
            } else if (!inWord) {
                words++;
                inWord = true;
            }
        }
        return words;
    }
}
