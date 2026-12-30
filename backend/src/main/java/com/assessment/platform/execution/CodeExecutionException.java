package com.assessment.platform.execution;

/**
 * Structured exception for external code-execution provider failures.
 * Never embeds provider credentials or raw secret headers in messages.
 */
public class CodeExecutionException extends RuntimeException {

    public enum ErrorCategory {
        NOT_CONFIGURED,
        AUTH_FAILURE,
        RATE_LIMITED,
        INVALID_REQUEST,
        TRANSIENT_PROVIDER_ERROR,
        NETWORK_TIMEOUT,
        NETWORK_ERROR,
        MALFORMED_RESPONSE,
        CONCURRENCY_LIMIT_EXCEEDED
    }

    private final ErrorCategory category;
    private final Integer httpStatus;
    private final Long retryAfterSeconds;

    public CodeExecutionException(ErrorCategory category, String message) {
        this(category, message, null, null, null);
    }

    public CodeExecutionException(
            ErrorCategory category,
            String message,
            Integer httpStatus,
            Long retryAfterSeconds,
            Throwable cause) {
        super(message, cause);
        this.category = category;
        this.httpStatus = httpStatus;
        this.retryAfterSeconds = retryAfterSeconds;
    }

    public ErrorCategory getCategory() {
        return category;
    }

    public Integer getHttpStatus() {
        return httpStatus;
    }

    public Long getRetryAfterSeconds() {
        return retryAfterSeconds;
    }
}
