package com.assessment.platform.service;

import com.assessment.platform.ai.AiProposalValidator;
import com.assessment.platform.ai.Java21ProposalConsistencyValidator;
import com.assessment.platform.dto.AiCourseStudioDtos;
import com.assessment.platform.exception.InvalidOperationException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.springframework.stereotype.Service;

/**
 * Centralized coding assessment quality, output-comparison, and lifecycle governance service.
 * Enforces consistent structural, semantic, and Java 21 worker-validation policies across
 * manual creation, AI course generation, manual editing, repair proposals, and publication.
 */
@Service
public class CodingAssessmentQualityService {

    public static final int MAX_TEST_IO_BYTES = 262_144;

    public enum LifecycleState {
        DRAFT,
        GENERATING,
        VALIDATING,
        VALIDATION_FAILED,
        PENDING_FACULTY_REVIEW,
        APPROVED,
        PUBLISHED
    }

    public record TestCaseInput(
            boolean isPublic,
            String inputData,
            String expectedOutput,
            int weight) {
    }

    public record QualityCheckReport(
            boolean passed,
            List<String> errors,
            List<String> warnings) {
    }

    public QualityCheckReport validateTestCaseQuality(
            List<TestCaseInput> cases,
            String inputFormat,
            String outputFormat,
            String constraintsText) {
        List<String> errors = new ArrayList<>();
        List<String> warnings = new ArrayList<>();

        if (cases == null || cases.isEmpty()) {
            errors.add("Coding assessment must define at least one test case.");
            return new QualityCheckReport(false, errors, warnings);
        }

        long publicCount = cases.stream().filter(TestCaseInput::isPublic).count();
        long hiddenCount = cases.size() - publicCount;
        if (publicCount == 0) {
            errors.add("Coding assessment requires at least one public test case.");
        }
        if (hiddenCount == 0) {
            errors.add("Coding assessment requires at least one hidden test case.");
        }

        int totalWeight = 0;
        Map<String, String> seenInputs = new HashMap<>();
        for (int i = 0; i < cases.size(); i++) {
            TestCaseInput tc = cases.get(i);
            String label = (tc.isPublic() ? "Public" : "Hidden") + " Case #" + (i + 1);
            if (tc.inputData() == null) {
                errors.add(label + ": input_data must not be null.");
                continue;
            }
            if (tc.expectedOutput() == null) {
                errors.add(label + ": expected_output must not be null.");
                continue;
            }
            if (tc.inputData().getBytes(StandardCharsets.UTF_8).length > MAX_TEST_IO_BYTES) {
                errors.add(label + ": input_data exceeds maximum 256 KB limit.");
            }
            if (tc.expectedOutput().getBytes(StandardCharsets.UTF_8).length > MAX_TEST_IO_BYTES) {
                errors.add(label + ": expected_output exceeds maximum 256 KB limit.");
            }
            if (tc.weight() <= 0) {
                errors.add(label + ": weight must be positive.");
            } else {
                totalWeight += tc.weight();
            }

            String canonicalInput = tc.inputData().replace("\r\n", "\n");
            String normalizedExpected = normalizeOutput(tc.expectedOutput());
            if (seenInputs.containsKey(canonicalInput)) {
                String prevExpected = seenInputs.get(canonicalInput);
                if (!Objects.equals(prevExpected, normalizedExpected)) {
                    errors.add(label + ": contradicts an earlier test case with identical input and different expected output.");
                } else {
                    errors.add(label + ": duplicates an earlier test case input.");
                }
            } else {
                seenInputs.put(canonicalInput, normalizedExpected);
            }

            if (tc.inputData().isEmpty()) {
                warnings.add(label + ": uses empty input.");
            }
        }

        if (totalWeight <= 0) {
            errors.add("Total test case weight must be greater than zero.");
        }
        if (inputFormat != null && inputFormat.isBlank()) {
            warnings.add("Input format description is blank.");
        }
        if (outputFormat != null && outputFormat.isBlank()) {
            warnings.add("Output format description is blank.");
        }

        return new QualityCheckReport(errors.isEmpty(), List.copyOf(errors), List.copyOf(warnings));
    }

    public void validateCodingProblemPayload(AiCourseStudioDtos.SaveFullCodingProblemRequest request) {
        if (request == null) {
            throw new InvalidOperationException("Coding problem payload is required.");
        }
        AiProposalValidator.validateJava21SingleFileCode(request.starterCode(), "starterCode");
        AiProposalValidator.validateJava21SingleFileCode(request.referenceSolutionCode(), "referenceSolutionCode");
        Java21ProposalConsistencyValidator.validateCodingAssessmentConsistency(
                request.promptMarkdown(),
                request.starterCode(),
                request.referenceSolutionCode());

        List<TestCaseInput> all = new ArrayList<>();
        if (request.publicTestCases() != null) {
            request.publicTestCases().forEach(c -> all.add(new TestCaseInput(true, c.inputData(), c.expectedOutput(), c.weight())));
        }
        if (request.hiddenTestCases() != null) {
            request.hiddenTestCases().forEach(c -> all.add(new TestCaseInput(false, c.inputData(), c.expectedOutput(), c.weight())));
        }
        QualityCheckReport report = validateTestCaseQuality(
                all, request.inputFormat(), request.outputFormat(), request.constraintsText());
        if (!report.passed()) {
            throw new InvalidOperationException(String.join(" ", report.errors()));
        }
        var spec = CodingProblemSpecification.inferAndValidate(
                request.title(), request.promptMarkdown(), request.inputFormat(), request.outputFormat(), request.constraintsText());
        if (!spec.valid()) {
            throw new InvalidOperationException(String.join(" ", spec.ambiguityErrors()));
        }
        var oracle = CodingProblemOracleEngine.verifyProblem(
                spec, request.title(), request.promptMarkdown(), request.outputFormat(), all);
        if (!oracle.passed()) {
            throw new InvalidOperationException("Independent oracle verification failed: " + String.join(" ", oracle.errors()));
        }
    }

    public void assertCanApproveOrPublish(AiCourseStudioDtos.ReviewStudioCodingProblemDto cp, boolean validationStale) {
        if (cp == null) {
            throw new InvalidOperationException("Coding problem metadata is required.");
        }
        if (validationStale) {
            throw new InvalidOperationException(
                    "Coding assessment was edited after its last validation; Java 21 worker revalidation is required.");
        }
        String vs = cp.validationStatus();
        if ("NOT_REQUIRED".equals(vs)) {
            return;
        }
        if (!"VALID".equals(vs)) {
            throw new InvalidOperationException(
                    "Coding assessment must pass isolated Java 21 execution-worker validation before approval.");
        }
        List<TestCaseInput> all = new ArrayList<>();
        if (cp.publicTestCases() != null) {
            cp.publicTestCases().forEach(c -> all.add(new TestCaseInput(true, c.inputData(), c.expectedOutput(), c.weight())));
        }
        if (cp.hiddenTestCases() != null) {
            cp.hiddenTestCases().forEach(c -> all.add(new TestCaseInput(false, c.inputData(), c.expectedOutput(), c.weight())));
        }
        if (!all.isEmpty()) {
            QualityCheckReport report = validateTestCaseQuality(all, cp.inputFormat(), cp.outputFormat(), cp.constraintsText());
            if (!report.passed()) {
                throw new InvalidOperationException(String.join(" ", report.errors()));
            }
            var spec = CodingProblemSpecification.inferAndValidate(
                    cp.title(), cp.promptMarkdown(), cp.inputFormat(), cp.outputFormat(), cp.constraintsText());
            if (!spec.valid()) {
                throw new InvalidOperationException(String.join(" ", spec.ambiguityErrors()));
            }
            var oracle = CodingProblemOracleEngine.verifyProblem(
                    spec, cp.title(), cp.promptMarkdown(), cp.outputFormat(), all);
            if (!oracle.passed()) {
                throw new InvalidOperationException("Independent oracle verification failed: " + String.join(" ", oracle.errors()));
            }
        }
    }

    public static LifecycleState computeLifecycleState(
            String versionStatus,
            String validationStatus,
            String reviewStatus,
            boolean validationStale) {
        if ("PUBLISHED".equals(versionStatus)) {
            return LifecycleState.PUBLISHED;
        }
        if ("QUEUED".equals(validationStatus) || "RUNNING".equals(validationStatus)) {
            return LifecycleState.VALIDATING;
        }
        if ("INVALID".equals(validationStatus)) {
            return LifecycleState.VALIDATION_FAILED;
        }
        if (validationStale || "UNVALIDATED".equals(validationStatus)) {
            return LifecycleState.DRAFT;
        }
        if ("VALID".equals(validationStatus) && "APPROVED".equals(reviewStatus)) {
            return LifecycleState.APPROVED;
        }
        if ("VALID".equals(validationStatus)) {
            return LifecycleState.PENDING_FACULTY_REVIEW;
        }
        return LifecycleState.DRAFT;
    }

    /**
     * Exact parity with execution-worker's {@code StdoutNormalizer}:
     * converts CRLF to LF, trims trailing spaces/tabs per line, preserves leading/internal whitespace,
     * and ignores trailing EOF newlines.
     */
    public static String normalizeOutput(String raw) {
        if (raw == null || raw.isEmpty()) {
            return "";
        }
        StringBuilder out = new StringBuilder(raw.length());
        int len = raw.length();
        int lineStart = 0;

        for (int i = 0; i <= len; i++) {
            boolean atEnd = i == len;
            boolean isCrLf = !atEnd && raw.charAt(i) == '\r' && i + 1 < len && raw.charAt(i + 1) == '\n';
            boolean isLf = !atEnd && raw.charAt(i) == '\n';
            if (!atEnd && !isCrLf && !isLf) {
                continue;
            }

            int lineEnd = i;
            while (lineEnd > lineStart) {
                char c = raw.charAt(lineEnd - 1);
                if (c == ' ' || c == '\t') {
                    lineEnd--;
                } else {
                    break;
                }
            }
            out.append(raw, lineStart, lineEnd);
            if (!atEnd) {
                out.append('\n');
            }
            if (isCrLf) {
                i++;
            }
            lineStart = i + 1;
        }

        int trimmedLen = out.length();
        while (trimmedLen > 0 && out.charAt(trimmedLen - 1) == '\n') {
            trimmedLen--;
        }
        return out.substring(0, trimmedLen);
    }

    public static boolean outputsMatch(String actualRawStdout, String expectedRawOutput) {
        if (actualRawStdout == null || expectedRawOutput == null) {
            return false;
        }
        return normalizeOutput(actualRawStdout).equals(normalizeOutput(expectedRawOutput));
    }

    public static String describeOutputMismatch(String expectedRawOutput, String actualRawStdout) {
        String expNorm = normalizeOutput(expectedRawOutput);
        String actNorm = normalizeOutput(actualRawStdout);
        if (expNorm.equals(actNorm)) {
            return "Outputs match under platform normalization.";
        }
        String[] expLines = expNorm.split("\n", -1);
        String[] actLines = actNorm.split("\n", -1);
        int max = Math.max(expLines.length, actLines.length);
        for (int i = 0; i < max; i++) {
            String e = i < expLines.length ? expLines[i] : "<EOF>";
            String a = i < actLines.length ? actLines[i] : "<EOF>";
            if (!e.equals(a)) {
                return "Line " + (i + 1) + " mismatch: expected '" + e + "' but actual was '" + a + "'.";
            }
        }
        return "Output mismatch between expected and actual output.";
    }
}
