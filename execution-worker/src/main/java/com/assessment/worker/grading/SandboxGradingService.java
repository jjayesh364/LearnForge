package com.assessment.worker.grading;

import com.assessment.worker.execution.CleanupStatus;
import com.assessment.worker.execution.CompilationOutcome;
import com.assessment.worker.execution.CompilationResult;
import com.assessment.worker.execution.ExecutionOutcome;
import com.assessment.worker.execution.ExecutionResult;
import com.assessment.worker.execution.JobCancellationSignal;
import com.assessment.worker.execution.JobDeadline;
import com.assessment.worker.execution.JobOutcome;
import com.assessment.worker.execution.JobTestCase;
import com.assessment.worker.execution.MemoryClassificationReason;
import com.assessment.worker.execution.OutputDiagnosticsStatus;
import com.assessment.worker.execution.SandboxJobOrchestrator;
import com.assessment.worker.execution.SandboxJobRequest;
import com.assessment.worker.execution.SandboxJobResult;
import com.assessment.worker.execution.SandboxWorkspaceService;
import com.assessment.worker.execution.TestCaseResult;
import com.assessment.worker.grading.WeightedScoreCalculator.WeightedScoreSummary;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Coordinates Stage 5.4 worker-memory grading over {@link SandboxJobOrchestrator}:
 * enforces exact 25-case and 25,000-weight M2 bounds, keeps {@code expectedOutput} strictly in worker
 * memory, evaluates normalized full-stdout matches transiently per test case, applies
 * {@link WeightedScoreCalculator} {@code HALF_UP} scoring, and separates infrastructure failures
 * from student outcomes.
 */
public class SandboxGradingService {

    private final SandboxJobOrchestrator orchestrator;

    public SandboxGradingService(SandboxJobOrchestrator orchestrator) {
        this.orchestrator = Objects.requireNonNull(orchestrator, "orchestrator must not be null");
    }

    public GradedSubmissionResult grade(GradedJobRequest request) {
        return grade(request, null);
    }

    public GradedSubmissionResult grade(GradedJobRequest request, JobCancellationSignal cancellationSignal) {
        validateRequest(request);

        Map<String, GradedTestCaseSpec> specById = new HashMap<>(request.testCases().size() * 2);
        List<JobTestCase> executionCases = new ArrayList<>(request.testCases().size());
        long configuredTotalWeight = 0L;
        for (GradedTestCaseSpec spec : request.testCases()) {
            specById.put(spec.testCaseId(), spec);
            configuredTotalWeight += spec.weight();
            Duration timeout = spec.timeout() != null ? spec.timeout() : JobDeadline.DEFAULT_TEST_TIMEOUT;
            executionCases.add(new JobTestCase(spec.testCaseId(), spec.stdinBytes(), timeout));
        }

        SandboxJobRequest sandboxRequest = new SandboxJobRequest(
                request.jobId(),
                request.fencingToken(),
                request.mainJavaSource(),
                executionCases
        );

        java.util.function.Function<JobTestCase, com.assessment.worker.execution.SandboxExecutionService.OutputMatchEvaluator> evaluatorProvider = tc -> {
            GradedTestCaseSpec spec = specById.get(tc.testCaseId());
            return (actualStdout, diagStatus) ->
                    StdoutNormalizer.outputsMatch(actualStdout, spec.expectedOutput(), diagStatus);
        };
        SandboxJobResult jobResult = cancellationSignal == null
                ? orchestrator.executeJob(sandboxRequest, evaluatorProvider)
                : orchestrator.executeJob(sandboxRequest, evaluatorProvider, cancellationSignal);

        String compilerOutput = sanitizeCompilerOutput(jobResult.compilationResult());

        if (isInfrastructureFailure(jobResult)) {
            return infrastructureFailureResult(request, jobResult, compilerOutput, configuredTotalWeight);
        }

        if (jobResult.outcome() == JobOutcome.COMPILATION_FAILED) {
            CompilationResult comp = jobResult.compilationResult();
            SubmissionGradingOutcome compOutcome = (comp != null && comp.outcome() == CompilationOutcome.COMPILE_TIMEOUT)
                    ? SubmissionGradingOutcome.TIME_LIMIT_EXCEEDED
                    : SubmissionGradingOutcome.COMPILATION_ERROR;
            return new GradedSubmissionResult(
                    request.jobId(),
                    request.fencingToken(),
                    compOutcome,
                    jobResult.statusMessage(),
                    0,
                    false,
                    0,
                    request.testCases().size(),
                    0L,
                    configuredTotalWeight,
                    compilerOutput,
                    List.of(),
                    jobResult.cleanupStatus(),
                    jobResult.cleanupFailureMessage()
            );
        }

        Map<String, ExecutionResult> executedById = new HashMap<>(jobResult.testResults().size() * 2);
        boolean anySystemError = false;
        for (TestCaseResult tr : jobResult.testResults()) {
            executedById.put(tr.testCaseId(), tr.executionResult());
            if (tr.outcome() == ExecutionOutcome.SYSTEM_ERROR) {
                anySystemError = true;
            }
        }
        if (anySystemError) {
            return infrastructureFailureResult(request, jobResult, compilerOutput, configuredTotalWeight);
        }

        List<GradedTestCaseResult> gradedCases = new ArrayList<>(request.testCases().size());
        for (GradedTestCaseSpec spec : request.testCases()) {
            ExecutionResult exec = executedById.get(spec.testCaseId());
            if (exec == null) {
                gradedCases.add(skippedResult(spec));
            } else {
                gradedCases.add(gradeExecutedCase(spec, exec));
            }
        }

        WeightedScoreSummary score = WeightedScoreCalculator.calculate(request.passingScorePercent(), gradedCases);
        SubmissionGradingOutcome finalOutcome = score.passed()
                ? SubmissionGradingOutcome.PASSED
                : SubmissionGradingOutcome.FAILED;

        return new GradedSubmissionResult(
                request.jobId(),
                request.fencingToken(),
                finalOutcome,
                jobResult.statusMessage(),
                score.scorePercent(),
                score.passed(),
                score.passedCount(),
                score.totalCount(),
                score.earnedWeight(),
                score.totalWeight(),
                compilerOutput,
                gradedCases,
                jobResult.cleanupStatus(),
                jobResult.cleanupFailureMessage()
        );
    }

    private static GradedTestCaseResult gradeExecutedCase(GradedTestCaseSpec spec, ExecutionResult exec) {
        GradedTestCaseOutcome outcome = switch (exec.outcome()) {
            case EXECUTION_SUCCESS -> Boolean.TRUE.equals(exec.stdoutMatchedNormalized())
                    ? GradedTestCaseOutcome.PASSED
                    : GradedTestCaseOutcome.WRONG_ANSWER;
            case TIME_LIMIT_EXCEEDED -> GradedTestCaseOutcome.TIME_LIMIT_EXCEEDED;
            case MEMORY_LIMIT_EXCEEDED -> GradedTestCaseOutcome.MEMORY_LIMIT_EXCEEDED;
            case RUNTIME_ERROR, OUTPUT_LIMIT_EXCEEDED -> GradedTestCaseOutcome.RUNTIME_ERROR;
            case SYSTEM_ERROR -> throw new IllegalStateException("SYSTEM_ERROR must be handled at submission level");
        };
        boolean passed = outcome == GradedTestCaseOutcome.PASSED;
        return new GradedTestCaseResult(
                spec.testCaseId(),
                spec.caseOrder(),
                spec.isPublic(),
                spec.weight(),
                outcome,
                passed,
                exec.executionTimeMs(),
                exec.exitCode(),
                exec.memoryClassificationReason(),
                exec.outputDiagnosticsStatus(),
                spec.inputAsUtf8(),
                spec.expectedOutput(),
                exec.stdoutExcerpt(),
                exec.stderrExcerpt()
        );
    }

    private static GradedTestCaseResult skippedResult(GradedTestCaseSpec spec) {
        return new GradedTestCaseResult(
                spec.testCaseId(),
                spec.caseOrder(),
                spec.isPublic(),
                spec.weight(),
                GradedTestCaseOutcome.SKIPPED,
                false,
                null,
                null,
                MemoryClassificationReason.NONE,
                OutputDiagnosticsStatus.clean(true),
                spec.inputAsUtf8(),
                spec.expectedOutput(),
                "",
                ""
        );
    }

    private static boolean isInfrastructureFailure(SandboxJobResult jobResult) {
        return switch (jobResult.outcome()) {
            case CONTAINER_INIT_FAILED, WORKSPACE_FAILED, INFRASTRUCTURE_FAILURE, CLEANUP_FAILED, INVALID_INPUT -> true;
            default -> jobResult.cleanupStatus() == CleanupStatus.CLEANUP_FAILED;
        };
    }

    private static GradedSubmissionResult infrastructureFailureResult(
            GradedJobRequest request,
            SandboxJobResult jobResult,
            String compilerOutput,
            long totalWeight
    ) {
        return new GradedSubmissionResult(
                request.jobId(),
                request.fencingToken(),
                SubmissionGradingOutcome.SYSTEM_ERROR,
                "Execution failed due to an internal execution environment error.",
                0,
                false,
                0,
                request.testCases().size(),
                0L,
                totalWeight,
                compilerOutput,
                List.of(),
                jobResult.cleanupStatus(),
                jobResult.cleanupFailureMessage()
        );
    }

    private static String sanitizeCompilerOutput(CompilationResult comp) {
        if (comp == null || comp.diagnostics() == null) {
            return "";
        }
        return comp.diagnostics();
    }

    static void validateRequest(GradedJobRequest request) {
        if (request == null) {
            throw new IllegalArgumentException("GradedJobRequest must not be null");
        }
        if (request.jobId() == null) {
            throw new IllegalArgumentException("jobId must not be null");
        }
        if (request.fencingToken() == null || request.fencingToken() < 1L) {
            throw new IllegalArgumentException("fencingToken must be positive");
        }
        if (request.passingScorePercent() < WeightedScoreCalculator.MIN_PASSING_SCORE_PERCENT
                || request.passingScorePercent() > WeightedScoreCalculator.MAX_PASSING_SCORE_PERCENT) {
            throw new IllegalArgumentException("passingScorePercent must be between 1 and 100");
        }
        SandboxWorkspaceService.validateSource(request.mainJavaSource());

        List<GradedTestCaseSpec> cases = request.testCases();
        if (cases == null || cases.isEmpty()) {
            throw new IllegalArgumentException("At least one test case is required");
        }
        if (cases.size() > SandboxJobOrchestrator.MAX_TEST_CASES) {
            throw new IllegalArgumentException(
                    "Too many test cases: " + cases.size() + " (max " + SandboxJobOrchestrator.MAX_TEST_CASES + ")");
        }

        Set<String> seenIds = new HashSet<>();
        long totalStdinBytes = 0L;
        long totalWeight = 0L;

        for (GradedTestCaseSpec spec : cases) {
            if (spec == null) {
                throw new IllegalArgumentException("Test case specification must not be null");
            }
            if (spec.testCaseId() == null || spec.testCaseId().isBlank()) {
                throw new IllegalArgumentException("testCaseId must not be blank");
            }
            if (spec.testCaseId().length() > JobTestCase.MAX_TEST_CASE_ID_LENGTH) {
                throw new IllegalArgumentException("testCaseId exceeds " + JobTestCase.MAX_TEST_CASE_ID_LENGTH + " chars");
            }
            if (!seenIds.add(spec.testCaseId())) {
                throw new IllegalArgumentException("Duplicate testCaseId: " + spec.testCaseId());
            }
            if (spec.weight() < WeightedScoreCalculator.MIN_WEIGHT
                    || spec.weight() > WeightedScoreCalculator.MAX_WEIGHT) {
                throw new IllegalArgumentException("Test case weight must be between 1 and 1000");
            }
            totalWeight = Math.addExact(totalWeight, spec.weight());
            if (totalWeight > WeightedScoreCalculator.MAX_TOTAL_WEIGHT) {
                throw new IllegalArgumentException(
                        "Total weight exceeds " + WeightedScoreCalculator.MAX_TOTAL_WEIGHT);
            }
            if (spec.expectedOutput() == null) {
                throw new IllegalArgumentException("expectedOutput must not be null");
            }
            int expectedBytes = spec.expectedOutput().getBytes(StandardCharsets.UTF_8).length;
            if (expectedBytes > GradedTestCaseSpec.MAX_EXPECTED_OUTPUT_BYTES) {
                throw new IllegalArgumentException(
                        "expectedOutput exceeds " + GradedTestCaseSpec.MAX_EXPECTED_OUTPUT_BYTES + " UTF-8 bytes");
            }
            byte[] stdin = spec.stdinBytes();
            int stdinLen = stdin == null ? 0 : stdin.length;
            if (stdinLen > JobTestCase.MAX_STDIN_BYTES_PER_TEST) {
                throw new IllegalArgumentException(
                        "Test case stdin exceeds " + JobTestCase.MAX_STDIN_BYTES_PER_TEST + " bytes");
            }
            totalStdinBytes += stdinLen;
            if (totalStdinBytes > JobTestCase.MAX_TOTAL_STDIN_BYTES_PER_JOB) {
                throw new IllegalArgumentException(
                        "Total job stdin exceeds " + JobTestCase.MAX_TOTAL_STDIN_BYTES_PER_JOB + " bytes");
            }
            Duration timeout = spec.timeout();
            if (timeout != null
                    && (timeout.isZero() || timeout.isNegative()
                            || timeout.compareTo(JobDeadline.DEFAULT_TEST_TIMEOUT) > 0)) {
                throw new IllegalArgumentException("Test case timeout must be > 0 and <= 2 seconds");
            }
        }
    }
}
