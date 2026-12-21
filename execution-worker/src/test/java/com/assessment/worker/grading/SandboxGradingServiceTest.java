package com.assessment.worker.grading;

import com.assessment.worker.execution.CleanupStatus;
import com.assessment.worker.execution.CompilationOutcome;
import com.assessment.worker.execution.CompilationResult;
import com.assessment.worker.execution.ExecutionOutcome;
import com.assessment.worker.execution.ExecutionResult;
import com.assessment.worker.execution.JobOutcome;
import com.assessment.worker.execution.MemoryClassificationReason;
import com.assessment.worker.execution.OutputDiagnosticsStatus;
import com.assessment.worker.execution.SandboxExecutionService.OutputMatchEvaluator;
import com.assessment.worker.execution.SandboxJobOrchestrator;
import com.assessment.worker.execution.SandboxJobRequest;
import com.assessment.worker.execution.SandboxJobResult;
import com.assessment.worker.execution.TestCaseResult;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.Function;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class SandboxGradingServiceTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    @Mock
    private SandboxJobOrchestrator orchestrator;

    @Test
    void enforces25CaseLimit25000TotalWeightAndValidWeightBoundsBeforeContainerAllocation() {
        SandboxGradingService service = new SandboxGradingService(orchestrator);
        UUID jobId = UUID.randomUUID();

        // 26 cases rejected
        List<GradedTestCaseSpec> twentySix = new ArrayList<>();
        for (int i = 0; i < 26; i++) {
            twentySix.add(GradedTestCaseSpec.hiddenCase("tc-" + i, i + 1, 1, "1", "1"));
        }
        assertThrows(IllegalArgumentException.class, () -> service.grade(
                new GradedJobRequest(jobId, 1L, "public class Main {}", 60, twentySix)));

        // Weight 0 or 1001 rejected
        assertThrows(IllegalArgumentException.class, () -> service.grade(
                new GradedJobRequest(jobId, 1L, "public class Main {}", 60, List.of(
                        GradedTestCaseSpec.publicCase("w0", 1, 0, "1", "1")))));
        assertThrows(IllegalArgumentException.class, () -> service.grade(
                new GradedJobRequest(jobId, 1L, "public class Main {}", 60, List.of(
                        GradedTestCaseSpec.publicCase("w1001", 1, 1001, "1", "1")))));

        verifyNoInteractions(orchestrator);
    }

    @Test
    void grades25MaxWeightCasesAndKeepsPublicAndHiddenDtosStrictlySeparatedInJson() throws Exception {
        UUID jobId = UUID.randomUUID();
        List<GradedTestCaseSpec> twentyFive = new ArrayList<>();
        for (int i = 0; i < 25; i++) {
            if (i < 2) {
                twentyFive.add(GradedTestCaseSpec.publicCase(
                        "pub-" + i, i + 1, 1_000, "public-in-" + i, "out-" + i));
            } else {
                twentyFive.add(GradedTestCaseSpec.hiddenCase(
                        "hid-" + i, i + 1, 1_000, "SECRET_HIDDEN_STDIN_" + i, "SECRET_EXPECTED_" + i));
            }
        }

        when(orchestrator.executeJob(any(), any())).thenAnswer(inv -> {
            SandboxJobRequest req = inv.getArgument(0);
            @SuppressWarnings("unchecked")
            Function<com.assessment.worker.execution.JobTestCase, OutputMatchEvaluator> evalProvider =
                    inv.getArgument(1);

            List<TestCaseResult> results = new ArrayList<>();
            for (int i = 0; i < req.testCases().size(); i++) {
                var tc = req.testCases().get(i);
                OutputMatchEvaluator eval = evalProvider.apply(tc);
                String simulatedStdout = i < 2 ? "out-" + i + "\r\n" : "SECRET_HIDDEN_STDIN_" + i;
                boolean matched = eval.matches(simulatedStdout, OutputDiagnosticsStatus.clean(false));
                results.add(new TestCaseResult(
                        tc.testCaseId(),
                        new ExecutionResult(
                                ExecutionOutcome.EXECUTION_SUCCESS, 0,
                                simulatedStdout, "err-detail-" + i, "Execution succeeded.",
                                simulatedStdout.length(), 10, false,
                                MemoryClassificationReason.NONE, OutputDiagnosticsStatus.clean(false), 12L, matched
                        )
                ));
            }
            return new SandboxJobResult(
                    req.jobId(),
                    JobOutcome.COMPLETED,
                    "Job execution completed.",
                    new CompilationResult(CompilationOutcome.COMPILE_SUCCESS, 0, "", 0, 0, false, List.of("Main.class")),
                    results,
                    CleanupStatus.CLEANUP_SUCCEEDED,
                    ""
            );
        });

        SandboxGradingService service = new SandboxGradingService(orchestrator);
        GradedSubmissionResult result = service.grade(
                new GradedJobRequest(jobId, 5L, "public class Main {}", 8, twentyFive));

        assertEquals(SubmissionGradingOutcome.PASSED, result.outcome());
        assertEquals(25_000L, result.totalWeight());
        assertEquals(2_000L, result.earnedWeight());
        assertEquals(8, result.scorePercent());
        assertTrue(result.passed());
        assertEquals(25, result.totalCount());
        assertEquals(2, result.passedCount());

        StudentSubmissionView studentView = result.toStudentView();
        String json = JSON.writeValueAsString(studentView);
        assertFalse(json.contains("SECRET_HIDDEN_STDIN"));
        assertFalse(json.contains("SECRET_EXPECTED"));
        assertFalse(json.contains("err-detail-2"));

        JsonNode root = JSON.readTree(json);
        JsonNode cases = root.get("testCases");
        assertEquals(25, cases.size());

        JsonNode publicNode = cases.get(0);
        assertEquals(1, publicNode.get("caseOrder").asInt());
        assertEquals(1000, publicNode.get("weight").asInt());
        assertTrue(publicNode.get("passed").asBoolean());
        assertEquals("PASSED", publicNode.get("outcome").asText());
        assertEquals(12L, publicNode.get("executionTimeMs").asLong());
        assertEquals("public-in-0", publicNode.get("input").asText());
        assertEquals("out-0", publicNode.get("expectedOutput").asText());
        assertTrue(publicNode.has("actualOutputExcerpt"));
        assertTrue(publicNode.has("errorExcerpt"));

        JsonNode hiddenNode = cases.get(2);
        assertEquals(3, hiddenNode.get("caseOrder").asInt());
        assertEquals(1000, hiddenNode.get("weight").asInt());
        assertFalse(hiddenNode.get("passed").asBoolean());
        assertEquals("WRONG_ANSWER", hiddenNode.get("outcome").asText());
        assertEquals(12L, hiddenNode.get("executionTimeMs").asLong());
        assertFalse(hiddenNode.has("input"));
        assertFalse(hiddenNode.has("stdin"));
        assertFalse(hiddenNode.has("expectedOutput"));
        assertFalse(hiddenNode.has("actualOutputExcerpt"));
        assertFalse(hiddenNode.has("errorExcerpt"));
    }

    @Test
    void decidesPassedExclusivelyByThresholdMarksSkippedCasesAndSeparatesInfrastructureErrors() {
        UUID jobId = UUID.randomUUID();
        List<GradedTestCaseSpec> specs = List.of(
                GradedTestCaseSpec.publicCase("tc-1", 1, 70, "a", "A"),
                GradedTestCaseSpec.hiddenCase("tc-2", 2, 20, "b", "B"),
                GradedTestCaseSpec.hiddenCase("tc-3", 3, 10, "c", "C")
        );

        // Case 1 passed (70%), Case 2 timed out, Case 3 unexecuted (SKIPPED); threshold=70 -> overall PASSED!
        when(orchestrator.executeJob(any(), any())).thenReturn(new SandboxJobResult(
                jobId,
                JobOutcome.TERMINATED_ON_TEST_TIMEOUT,
                "Execution stopped on per-test timeout.",
                new CompilationResult(CompilationOutcome.COMPILE_SUCCESS, 0, "", 0, 0, false, List.of("Main.class")),
                List.of(
                        new TestCaseResult("tc-1", new ExecutionResult(
                                ExecutionOutcome.EXECUTION_SUCCESS, 0, "A", "", "ok", 1, 0, false,
                                MemoryClassificationReason.NONE, OutputDiagnosticsStatus.clean(false), 15L, true)),
                        new TestCaseResult("tc-2", new ExecutionResult(
                                ExecutionOutcome.TIME_LIMIT_EXCEEDED, -1, "", "", "timeout", 0, 0, false,
                                MemoryClassificationReason.NONE, OutputDiagnosticsStatus.clean(true), 2002L, false))
                ),
                CleanupStatus.CLEANUP_SUCCEEDED,
                ""
        ));

        SandboxGradingService service = new SandboxGradingService(orchestrator);
        GradedSubmissionResult partialPass = service.grade(
                new GradedJobRequest(jobId, 1L, "public class Main {}", 70, specs));

        assertEquals(SubmissionGradingOutcome.PASSED, partialPass.outcome());
        assertEquals(70, partialPass.scorePercent());
        assertTrue(partialPass.passed());
        assertEquals(GradedTestCaseOutcome.PASSED, partialPass.testCaseResults().get(0).outcome());
        assertEquals(GradedTestCaseOutcome.TIME_LIMIT_EXCEEDED, partialPass.testCaseResults().get(1).outcome());
        assertEquals(GradedTestCaseOutcome.SKIPPED, partialPass.testCaseResults().get(2).outcome());
        assertNull(partialPass.testCaseResults().get(2).executionTimeMs());

        // Infrastructure failure must produce SYSTEM_ERROR (never FAILED)
        when(orchestrator.executeJob(any(), any())).thenReturn(new SandboxJobResult(
                jobId,
                JobOutcome.INFRASTRUCTURE_FAILURE,
                "Docker down",
                null,
                List.of(),
                CleanupStatus.CLEANUP_SUCCEEDED,
                ""
        ));
        GradedSubmissionResult infraFail = service.grade(
                new GradedJobRequest(jobId, 2L, "public class Main {}", 70, specs));
        assertEquals(SubmissionGradingOutcome.SYSTEM_ERROR, infraFail.outcome());
        assertEquals(0, infraFail.scorePercent());
        assertFalse(infraFail.passed());
    }
}
