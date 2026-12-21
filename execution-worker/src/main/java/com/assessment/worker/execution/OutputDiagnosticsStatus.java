package com.assessment.worker.execution;

/**
 * Separates diagnostic excerpt truncation, raw combined stream overflow, and
 * grading comparison data completeness so a truncated diagnostic excerpt never
 * disqualifies a valid full stdout comparison within the 256 KB raw cap.
 */
public record OutputDiagnosticsStatus(
        boolean diagnosticExcerptTruncated,
        boolean rawOutputLimitExceeded,
        boolean comparisonDataIncomplete
) {
    public static OutputDiagnosticsStatus clean(boolean comparisonDataIncomplete) {
        return new OutputDiagnosticsStatus(false, false, comparisonDataIncomplete);
    }

    public boolean anyExcerptOrRawTruncation() {
        return diagnosticExcerptTruncated || rawOutputLimitExceeded;
    }
}
