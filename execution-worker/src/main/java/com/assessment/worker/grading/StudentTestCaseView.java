package com.assessment.worker.grading;

/**
 * Restricted student-facing per-test DTO contract separating public and hidden test visibility.
 */
public sealed interface StudentTestCaseView
        permits PublicStudentTestCaseView, HiddenStudentTestCaseView {

    int caseOrder();

    int weight();

    boolean passed();

    GradedTestCaseOutcome outcome();

    Long executionTimeMs();
}
