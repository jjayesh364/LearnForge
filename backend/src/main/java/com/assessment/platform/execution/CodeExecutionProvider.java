package com.assessment.platform.execution;

/**
 * Abstraction for sandboxed student code execution and automated test-suite judging.
 */
public interface CodeExecutionProvider {

    boolean isEnabled();

    CodeExecutionModels.CodeRunResult runSync(CodeExecutionModels.CodeRunRequest request);

    CodeExecutionModels.TestSuiteRunResult runTests(CodeExecutionModels.TestSuiteRunRequest request);
}
