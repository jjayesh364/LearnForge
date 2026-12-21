package com.assessment.worker.docker;

import java.util.Objects;

/**
 * Domain exception representing Docker daemon connectivity, compatibility,
 * security-control, or bounded lifecycle failures.
 */
public class DockerLifecycleException extends RuntimeException {

    public enum Reason {
        DOCKER_UNAVAILABLE,
        ENGINE_UNSUPPORTED,
        API_INCOMPATIBLE,
        IMAGE_NOT_FOUND,
        IMAGE_DIGEST_MISMATCH,
        SECURITY_CONTROL_UNAVAILABLE,
        CREATE_FAILED,
        START_FAILED,
        INSPECT_MISMATCH,
        LIFECYCLE_TIMEOUT,
        CLEANUP_FAILED
    }

    /**
     * Explicit cleanup/recovery attribution when {@code create()} fails or times out.
     */
    public enum CreateRecoveryStatus {
        NONE_NEEDED,
        CONFIRMED_CLEANED,
        PENDING_OR_UNKNOWN,
        FAILED
    }

    private final Reason reason;
    private final CreateRecoveryStatus createRecoveryStatus;

    public DockerLifecycleException(Reason reason, String message) {
        this(reason, message, defaultRecoveryStatus(reason), null);
    }

    public DockerLifecycleException(Reason reason, String message, Throwable cause) {
        this(reason, message, defaultRecoveryStatus(reason), cause);
    }

    public DockerLifecycleException(
            Reason reason,
            String message,
            CreateRecoveryStatus createRecoveryStatus
    ) {
        this(reason, message, createRecoveryStatus, null);
    }

    public DockerLifecycleException(
            Reason reason,
            String message,
            CreateRecoveryStatus createRecoveryStatus,
            Throwable cause
    ) {
        super(message, cause);
        this.reason = Objects.requireNonNull(reason, "reason must not be null");
        this.createRecoveryStatus = Objects.requireNonNull(
                createRecoveryStatus, "createRecoveryStatus must not be null"
        );
    }

    private static CreateRecoveryStatus defaultRecoveryStatus(Reason reason) {
        return reason == Reason.LIFECYCLE_TIMEOUT
                ? CreateRecoveryStatus.PENDING_OR_UNKNOWN
                : CreateRecoveryStatus.NONE_NEEDED;
    }

    public Reason getReason() {
        return reason;
    }

    public CreateRecoveryStatus getCreateRecoveryStatus() {
        return createRecoveryStatus;
    }
}
