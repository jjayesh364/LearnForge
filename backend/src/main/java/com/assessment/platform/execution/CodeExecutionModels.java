package com.assessment.platform.execution;

import java.util.List;

/**
 * Provider-agnostic request/response models for external Java 25 code execution and test judging.
 */
public final class CodeExecutionModels {

    private CodeExecutionModels() {
    }

    public record CodeRunRequest(
            String sourceCode,
            String stdin,
            Integer timeLimitSeconds) {
    }

    public record CodeRunResult(
            String status,
            String stdout,
            String stderr,
            Integer exitCode,
            Integer signal,
            Double executionTimeSeconds,
            Double totalTimeSeconds,
            Double memoryKb,
            boolean outputTruncated,
            boolean timedOut,
            boolean memoryExceeded) {
    }

    public record TestCaseInput(
            String name,
            String input,
            String expectedOutput,
            boolean hidden) {
    }

    public record TestSuiteRunRequest(
            String sourceCode,
            List<TestCaseInput> tests,
            Integer timeLimitSeconds) {
    }

    public record TestCaseVerdict(
            int index,
            String name,
            boolean hidden,
            String verdict,
            boolean passed,
            String stdout,
            String stderr,
            Integer exitCode,
            Double executionTimeSeconds,
            Double memoryKb,
            boolean outputTruncated) {
    }

    public record TestSuiteRunResult(
            String status,
            String compilerOutput,
            List<TestCaseVerdict> verdicts,
            boolean outputTruncated) {
    }
}
