package com.assessment.platform.security;

import com.assessment.platform.entity.AccountStatus;
import com.assessment.platform.entity.User;
import com.assessment.platform.exception.ApiError;
import com.assessment.platform.repository.UserRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import java.io.IOException;
import java.time.Instant;
import java.util.Optional;
import java.util.Set;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Re-validates live database status on every authenticated request so locked or deactivated
 * users cannot continue using an existing session cookie, and enforces first-login password change.
 */
public class ActiveUserValidationFilter extends OncePerRequestFilter {

    private static final Set<String> PASSWORD_CHANGE_ALLOWED_PATHS = Set.of(
            "/api/v1/auth/me",
            "/api/v1/auth/change-password",
            "/api/v1/auth/logout",
            "/api/v1/auth/csrf",
            "/api/v1/health",
            "/actuator/health");

    private final UserRepository userRepository;
    private final ObjectMapper objectMapper;

    public ActiveUserValidationFilter(UserRepository userRepository, ObjectMapper objectMapper) {
        this.userRepository = userRepository;
        this.objectMapper = objectMapper;
    }

    @Override
    protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain filterChain) throws ServletException, IOException {

        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null
                || !authentication.isAuthenticated()
                || authentication instanceof AnonymousAuthenticationToken
                || !(authentication.getPrincipal() instanceof PlatformUserDetails principal)) {
            filterChain.doFilter(request, response);
            return;
        }

        Optional<User> liveUserOpt = userRepository.findById(principal.getUserId());
        if (liveUserOpt.isEmpty() || liveUserOpt.get().getStatus() != AccountStatus.ACTIVE) {
            SecurityContextHolder.clearContext();
            HttpSession session = request.getSession(false);
            if (session != null) {
                session.invalidate();
            }
            writeError(response, request, HttpStatus.UNAUTHORIZED, "SESSION_REVOKED",
                    "Your session is no longer active. Please sign in again.");
            return;
        }

        User liveUser = liveUserOpt.get();
        String path = request.getRequestURI();
        if (liveUser.isMustChangePassword() && !PASSWORD_CHANGE_ALLOWED_PATHS.contains(path)) {
            writeError(response, request, HttpStatus.FORBIDDEN, "PASSWORD_CHANGE_REQUIRED",
                    "You must change your password before accessing platform resources.");
            return;
        }

        filterChain.doFilter(request, response);
    }

    private void writeError(
            HttpServletResponse response,
            HttpServletRequest request,
            HttpStatus status,
            String errorCode,
            String message) throws IOException {
        response.setStatus(status.value());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        ApiError error = new ApiError(
                Instant.now(),
                status.value(),
                errorCode,
                message,
                request.getRequestURI(),
                null);
        objectMapper.writeValue(response.getWriter(), error);
    }
}
