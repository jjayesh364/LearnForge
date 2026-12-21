package com.assessment.worker.execution;

/**
 * Evidence-based resource and failure reason categories defined by the approved Phase 2 M2 plan.
 */
public enum MemoryClassificationReason {
    NONE,
    CGROUP_OOM,
    JVM_OOM,
    PID_LIMIT_EXHAUSTION,
    UNKNOWN_RESOURCE_FAILURE
}
