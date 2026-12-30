package com.assessment.platform.exception;

import com.assessment.platform.ai.AiProviderException;
import com.assessment.platform.ai.AiRateLimitExceededException;
import com.assessment.platform.execution.CodeExecutionException;
import jakarta.servlet.http.HttpServletRequest;
import java.sql.SQLException;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.AuthenticationException;
import org.springframework.validation.FieldError;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.multipart.MultipartException;
import org.springframework.web.servlet.resource.NoResourceFoundException;

@RestControllerAdvice
public class GlobalExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<ApiError> handleValidation(
            MethodArgumentNotValidException ex,
            HttpServletRequest request) {
        Map<String, String> fieldErrors = new LinkedHashMap<>();
        for (FieldError error : ex.getBindingResult().getFieldErrors()) {
            fieldErrors.putIfAbsent(error.getField(), error.getDefaultMessage());
        }
        return build(HttpStatus.BAD_REQUEST, "VALIDATION_ERROR", "Input validation failed.", request, fieldErrors);
    }

    @ExceptionHandler({HttpMessageNotReadableException.class, MethodArgumentTypeMismatchException.class})
    public ResponseEntity<ApiError> handleBadPayload(Exception ex, HttpServletRequest request) {
        return build(HttpStatus.BAD_REQUEST, "MALFORMED_REQUEST", "Malformed request payload or parameter.", request, null);
    }

    @ExceptionHandler(MaxUploadSizeExceededException.class)
    public ResponseEntity<ApiError> handleMaxUploadSize(MaxUploadSizeExceededException ex, HttpServletRequest request) {
        return build(HttpStatus.PAYLOAD_TOO_LARGE, "UPLOAD_TOO_LARGE",
                "Uploaded file or total request exceeds the maximum permitted upload limit.", request, null);
    }

    @ExceptionHandler(MultipartException.class)
    public ResponseEntity<ApiError> handleMultipartError(MultipartException ex, HttpServletRequest request) {
        return build(HttpStatus.BAD_REQUEST, "INVALID_MULTIPART_REQUEST",
                "Invalid or missing multipart file upload.", request, null);
    }

    @ExceptionHandler(ResourceNotFoundException.class)
    public ResponseEntity<ApiError> handleNotFound(ResourceNotFoundException ex, HttpServletRequest request) {
        return build(HttpStatus.NOT_FOUND, "RESOURCE_NOT_FOUND", ex.getMessage(), request, null);
    }

    @ExceptionHandler(DuplicateResourceException.class)
    public ResponseEntity<ApiError> handleDuplicate(DuplicateResourceException ex, HttpServletRequest request) {
        return build(HttpStatus.CONFLICT, "DUPLICATE_RESOURCE", ex.getMessage(), request, null);
    }

    @ExceptionHandler(ResourceConflictException.class)
    public ResponseEntity<ApiError> handleConflict(ResourceConflictException ex, HttpServletRequest request) {
        return build(HttpStatus.CONFLICT, "STATE_CONFLICT", ex.getMessage(), request, null);
    }

    @ExceptionHandler(InvalidOperationException.class)
    public ResponseEntity<ApiError> handleInvalidOp(InvalidOperationException ex, HttpServletRequest request) {
        return build(HttpStatus.BAD_REQUEST, "INVALID_OPERATION", ex.getMessage(), request, null);
    }

    @ExceptionHandler(TokenValidationException.class)
    public ResponseEntity<ApiError> handleTokenError(TokenValidationException ex, HttpServletRequest request) {
        return build(HttpStatus.BAD_REQUEST, "INVALID_TOKEN", ex.getMessage(), request, null);
    }

    @ExceptionHandler(CodeExecutionException.class)
    public ResponseEntity<ApiError> handleCodeExecutionError(
            CodeExecutionException ex,
            HttpServletRequest request) {
        HttpStatus status = switch (ex.getCategory()) {
            case RATE_LIMITED, CONCURRENCY_LIMIT_EXCEEDED -> HttpStatus.TOO_MANY_REQUESTS;
            case NETWORK_TIMEOUT -> HttpStatus.GATEWAY_TIMEOUT;
            case NOT_CONFIGURED, TRANSIENT_PROVIDER_ERROR, NETWORK_ERROR -> HttpStatus.SERVICE_UNAVAILABLE;
            case AUTH_FAILURE, MALFORMED_RESPONSE -> HttpStatus.BAD_GATEWAY;
            case INVALID_REQUEST -> HttpStatus.BAD_REQUEST;
        };
        String code = "CODE_EXECUTION_" + ex.getCategory().name();
        ResponseEntity.BodyBuilder builder = ResponseEntity.status(status);
        if (ex.getRetryAfterSeconds() != null) {
            builder.header("Retry-After", String.valueOf(ex.getRetryAfterSeconds()));
        }
        return builder.body(new ApiError(
                Instant.now(),
                status.value(),
                code,
                ex.getMessage(),
                request.getRequestURI(),
                null));
    }

    @ExceptionHandler(AiRateLimitExceededException.class)
    public ResponseEntity<ApiError> handleAiRateLimit(
            AiRateLimitExceededException ex,
            HttpServletRequest request) {
        return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS)
                .header("Retry-After", String.valueOf(ex.getRetryAfterSeconds()))
                .body(new ApiError(
                        Instant.now(),
                        HttpStatus.TOO_MANY_REQUESTS.value(),
                        "AI_RATE_LIMIT_EXCEEDED",
                        ex.getMessage(),
                        request.getRequestURI(),
                        null));
    }

    @ExceptionHandler(AiProviderException.class)
    public ResponseEntity<ApiError> handleAiProviderError(
            AiProviderException ex,
            HttpServletRequest request) {
        HttpStatus status = switch (ex.getCategory()) {
            case QUOTA_EXCEEDED -> HttpStatus.TOO_MANY_REQUESTS;
            case TIMEOUT -> HttpStatus.GATEWAY_TIMEOUT;
            case MISCONFIGURED -> HttpStatus.SERVICE_UNAVAILABLE;
            case PROVIDER_UNAVAILABLE, INVALID_RESPONSE -> HttpStatus.BAD_GATEWAY;
        };
        String code = switch (ex.getCategory()) {
            case QUOTA_EXCEEDED -> "AI_QUOTA_EXCEEDED";
            case TIMEOUT -> "AI_PROVIDER_TIMEOUT";
            case MISCONFIGURED -> "AI_PROVIDER_NOT_CONFIGURED";
            case PROVIDER_UNAVAILABLE -> "AI_PROVIDER_UNAVAILABLE";
            case INVALID_RESPONSE -> "AI_INVALID_RESPONSE";
        };
        ResponseEntity.BodyBuilder builder = ResponseEntity.status(status);
        if (ex.getRetryAfterSeconds() != null && ex.getCategory() == AiProviderException.ErrorCategory.QUOTA_EXCEEDED) {
            builder.header("Retry-After", String.valueOf(ex.getRetryAfterSeconds()));
        }
        return builder.body(new ApiError(
                Instant.now(),
                status.value(),
                code,
                ex.getMessage(),
                request.getRequestURI(),
                null));
    }

    @ExceptionHandler(AuthenticationException.class)
    public ResponseEntity<ApiError> handleAuthentication(AuthenticationException ex, HttpServletRequest request) {
        return build(HttpStatus.UNAUTHORIZED, "AUTHENTICATION_FAILED", "Invalid email or password.", request, null);
    }

    @ExceptionHandler(AccessDeniedException.class)
    public ResponseEntity<ApiError> handleAccessDenied(AccessDeniedException ex, HttpServletRequest request) {
        return build(HttpStatus.FORBIDDEN, "ACCESS_DENIED", "You do not have permission to perform this action.", request, null);
    }

    @ExceptionHandler(DataIntegrityViolationException.class)
    public ResponseEntity<ApiError> handleDataIntegrity(DataIntegrityViolationException ex, HttpServletRequest request) {
        return mapDataAccessException(ex, request, true);
    }

    @ExceptionHandler(DataAccessException.class)
    public ResponseEntity<ApiError> handleDataAccess(DataAccessException ex, HttpServletRequest request) {
        return mapDataAccessException(ex, request, false);
    }

    private ResponseEntity<ApiError> mapDataAccessException(
            DataAccessException ex,
            HttpServletRequest request,
            boolean integrityViolation) {
        String sqlState = extractSqlState(ex);
        if (sqlState != null) {
            switch (sqlState) {
                case "42501" -> {
                    log.warn("Database authorization denied on path={} sqlState=42501", request.getRequestURI());
                    return build(
                            HttpStatus.FORBIDDEN,
                            "DB_ACCESS_DENIED",
                            "You do not have permission to perform this action.",
                            request,
                            null);
                }
                case "P0409" -> {
                    log.warn("Database state conflict on path={} sqlState=P0409", request.getRequestURI());
                    return build(
                            HttpStatus.CONFLICT,
                            "STATE_CONFLICT",
                            "Request conflicts with current resource state.",
                            request,
                            null);
                }
                case "23505" -> {
                    log.warn("Unique constraint conflict on path={} sqlState=23505", request.getRequestURI());
                    return build(
                            HttpStatus.CONFLICT,
                            "DUPLICATE_RESOURCE",
                            "A conflicting record already exists.",
                            request,
                            null);
                }
                case "22023" -> {
                    log.warn("Invalid database parameter on path={} sqlState=22023", request.getRequestURI());
                    return build(
                            HttpStatus.BAD_REQUEST,
                            "INVALID_PARAMETER",
                            "One or more parameters are invalid.",
                            request,
                            null);
                }
                case "P0001" -> {
                    log.warn("Domain rule violation on path={} sqlState=P0001", request.getRequestURI());
                    return build(
                            HttpStatus.BAD_REQUEST,
                            "BUSINESS_RULE_VIOLATION",
                            "Operation violates domain rules.",
                            request,
                            null);
                }
                case "23503" -> {
                    log.warn("Foreign key violation on path={} sqlState=23503", request.getRequestURI());
                    return build(
                            HttpStatus.CONFLICT,
                            "REFERENCE_CONFLICT",
                            "Operation conflicts with referenced records.",
                            request,
                            null);
                }
                case "23514" -> {
                    log.warn("Check constraint violation on path={} sqlState=23514", request.getRequestURI());
                    return build(
                            HttpStatus.BAD_REQUEST,
                            "CONSTRAINT_VIOLATION",
                            "Request violates a data validation constraint.",
                            request,
                            null);
                }
                case "25006" -> {
                    log.warn("Read-only transaction violation on path={} sqlState=25006", request.getRequestURI());
                    return build(
                            HttpStatus.FORBIDDEN,
                            "READ_ONLY_TRANSACTION",
                            "Write operations are not permitted in a read-only transaction.",
                            request,
                            null);
                }
                default -> {
                    // Fall through to generic conflict or internal error below.
                }
            }
        }
        if (integrityViolation) {
            log.warn("Data integrity violation on path={} sqlState={}", request.getRequestURI(), sqlState);
            return build(HttpStatus.CONFLICT, "DATA_CONFLICT", "Request conflicts with existing data constraints.", request, null);
        }
        log.error("Database access failure on path={} sqlState={}", request.getRequestURI(), sqlState);
        return build(HttpStatus.INTERNAL_SERVER_ERROR, "DATABASE_ERROR", "A database error occurred.", request, null);
    }

    private static String extractSqlState(Throwable throwable) {
        Throwable cursor = throwable;
        int depth = 0;
        while (cursor != null && depth < 16) {
            if (cursor instanceof SQLException sqlException) {
                SQLException next = sqlException;
                int sqlDepth = 0;
                while (next != null && sqlDepth < 8) {
                    String state = next.getSQLState();
                    if (state != null && !state.isBlank()) {
                        return state.trim();
                    }
                    next = next.getNextException();
                    sqlDepth++;
                }
            }
            cursor = cursor.getCause();
            depth++;
        }
        return null;
    }

    @ExceptionHandler(NoResourceFoundException.class)
    public ResponseEntity<ApiError> handleNoResourceFound(NoResourceFoundException ex, HttpServletRequest request) {
        return build(
                HttpStatus.NOT_FOUND,
                "RESOURCE_NOT_FOUND",
                "Requested endpoint or resource was not found.",
                request,
                null);
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<ApiError> handleUnexpected(Exception ex, HttpServletRequest request) {
        log.error("Unhandled exception on path={}", request.getRequestURI(), ex);
        return build(HttpStatus.INTERNAL_SERVER_ERROR, "INTERNAL_ERROR", "An unexpected error occurred.", request, null);
    }

    private ResponseEntity<ApiError> build(
            HttpStatus status,
            String errorCode,
            String message,
            HttpServletRequest request,
            Map<String, String> fieldErrors) {
        ApiError body = new ApiError(
                Instant.now(),
                status.value(),
                errorCode,
                message,
                request.getRequestURI(),
                fieldErrors);
        return ResponseEntity.status(status).body(body);
    }
}
