package com.assessment.platform.config;

import com.assessment.platform.audit.AuditAction;
import com.assessment.platform.audit.AuditService;
import com.assessment.platform.exception.ApiError;
import com.assessment.platform.security.ClientIpResolver;
import com.assessment.platform.security.LoginRateLimiter;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.time.Instant;
import java.util.Map;
import java.util.Set;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.filter.OncePerRequestFilter;

public class RateLimitFilter extends OncePerRequestFilter {

    private static final Set<String> RATE_LIMITED_PATHS = Set.of(
            "/api/v1/auth/login",
            "/api/v1/auth/activate",
            "/api/v1/auth/forgot-password",
            "/api/v1/auth/resend-activation");

    private final LoginRateLimiter rateLimiter;
    private final ClientIpResolver ipResolver;
    private final AuditService auditService;
    private final ObjectMapper objectMapper;

    public RateLimitFilter(
            LoginRateLimiter rateLimiter,
            ClientIpResolver ipResolver,
            AuditService auditService,
            ObjectMapper objectMapper) {
        this.rateLimiter = rateLimiter;
        this.ipResolver = ipResolver;
        this.auditService = auditService;
        this.objectMapper = objectMapper;
    }

    @Override
    protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain filterChain) throws ServletException, IOException {

        if (!HttpMethod.POST.matches(request.getMethod())
                || !RATE_LIMITED_PATHS.contains(request.getRequestURI())) {
            filterChain.doFilter(request, response);
            return;
        }

        String ip = ipResolver.resolve(request);
        String path = request.getRequestURI();
        String ipKey = "ip:" + ip + ":" + path;
        if (rateLimiter.isBlocked(ipKey)) {
            long retryAfter = rateLimiter.remainingBlockSeconds(ipKey);
            AuditAction rateLimitAction = "/api/v1/auth/activate".equals(path)
                    ? AuditAction.AUTH_ACTIVATION_RATE_LIMITED
                    : AuditAction.AUTH_LOGIN_RATE_LIMITED;
            auditService.recordEvent(
                    null,
                    rateLimitAction,
                    "AUTH",
                    path,
                    Map.of("retryAfterSeconds", retryAfter),
                    ip);
            response.setHeader("Retry-After", String.valueOf(retryAfter));
            response.setStatus(HttpStatus.TOO_MANY_REQUESTS.value());
            response.setContentType(MediaType.APPLICATION_JSON_VALUE);
            objectMapper.writeValue(
                    response.getWriter(),
                    new ApiError(
                            Instant.now(),
                            HttpStatus.TOO_MANY_REQUESTS.value(),
                            "RATE_LIMIT_EXCEEDED",
                            "Too many authentication attempts. Please try again later.",
                            request.getRequestURI(),
                            null));
            return;
        }

        filterChain.doFilter(request, response);
    }
}
