package com.assessment.platform.ai;

/**
 * Normalized, secret-safe exception representing upstream AI provider failures, timeouts, quota exhaustion,
 * misconfiguration, or malformed structured output.
 */
public class AiProviderException extends RuntimeException {

    public enum ErrorCategory {
        MISCONFIGURED,
        QUOTA_EXCEEDED,
        TIMEOUT,
        PROVIDER_UNAVAILABLE,
        INVALID_RESPONSE
    }

    private final ErrorCategory category;
    private final Long retryAfterSeconds;

    public AiProviderException(ErrorCategory category, String message) {
        this(category, message, null, null);
    }

    public AiProviderException(ErrorCategory category, String message, Long retryAfterSeconds, Throwable cause) {
        super(message, cause);
        this.category = category;
        this.retryAfterSeconds = retryAfterSeconds;
    }

    public ErrorCategory getCategory() {
        return category;
    }

    public Long getRetryAfterSeconds() {
        return retryAfterSeconds;
    }
}
