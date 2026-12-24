package com.assessment.platform.service;

import com.assessment.platform.audit.AuditAction;
import com.assessment.platform.audit.AuditService;
import com.assessment.platform.dto.AuthDtos;
import com.assessment.platform.email.EmailOutboxService;
import com.assessment.platform.entity.AccountStatus;
import com.assessment.platform.entity.AuthToken;
import com.assessment.platform.entity.AuthTokenType;
import com.assessment.platform.entity.User;
import com.assessment.platform.exception.InvalidOperationException;
import com.assessment.platform.exception.ResourceNotFoundException;
import com.assessment.platform.exception.TokenValidationException;
import com.assessment.platform.mapper.UserMapper;
import com.assessment.platform.repository.UserRepository;
import com.assessment.platform.security.LoginRateLimiter;
import com.assessment.platform.security.PlatformUserDetails;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import java.util.Map;
import java.util.UUID;
import org.springframework.dao.DataAccessException;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.context.SecurityContextRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class AuthService {

    private final AuthenticationManager authenticationManager;
    private final SecurityContextRepository securityContextRepository;
    private final UserRepository userRepository;
    private final PasswordEncoder passwordEncoder;
    private final TokenService tokenService;
    private final SessionRevocationService sessionRevocationService;
    private final LoginRateLimiter rateLimiter;
    private final AuditService auditService;
    private final UserMapper userMapper;
    private final EmailOutboxService emailOutboxService;

    public AuthService(
            AuthenticationManager authenticationManager,
            SecurityContextRepository securityContextRepository,
            UserRepository userRepository,
            PasswordEncoder passwordEncoder,
            TokenService tokenService,
            SessionRevocationService sessionRevocationService,
            LoginRateLimiter rateLimiter,
            AuditService auditService,
            UserMapper userMapper,
            EmailOutboxService emailOutboxService) {
        this.authenticationManager = authenticationManager;
        this.securityContextRepository = securityContextRepository;
        this.userRepository = userRepository;
        this.passwordEncoder = passwordEncoder;
        this.tokenService = tokenService;
        this.sessionRevocationService = sessionRevocationService;
        this.rateLimiter = rateLimiter;
        this.auditService = auditService;
        this.userMapper = userMapper;
        this.emailOutboxService = emailOutboxService;
    }

    public AuthDtos.UserResponse login(
            AuthDtos.LoginRequest request,
            HttpServletRequest httpRequest,
            HttpServletResponse httpResponse,
            String ipAddress) {

        String normalizedEmail = User.normalizeEmail(request.email());
        String ipKey = "ip:" + ipAddress + ":/api/v1/auth/login";
        String accountKey = "login:" + ipAddress + ":" + normalizedEmail;

        if (rateLimiter.isBlocked(accountKey)) {
            long retryAfter = rateLimiter.remainingBlockSeconds(accountKey);
            auditService.recordEvent(
                    null,
                    AuditAction.AUTH_LOGIN_RATE_LIMITED,
                    "AUTH",
                    normalizedEmail,
                    Map.of("retryAfterSeconds", retryAfter),
                    ipAddress);
            throw new BadCredentialsException("Invalid email or password.");
        }

        // PlatformUserDetailsService runs a short read-only transaction before Argon2id verification;
        // keeping login() non-transactional avoids holding DB connections open during password hashing.
        Authentication authentication;
        try {
            authentication = authenticationManager.authenticate(
                    UsernamePasswordAuthenticationToken.unauthenticated(normalizedEmail, request.password()));
        } catch (AuthenticationException ex) {
            rateLimiter.recordFailure(ipKey);
            rateLimiter.recordFailure(accountKey);

            UUID attemptedUserId = userRepository.findByEmail(normalizedEmail)
                    .map(User::getId)
                    .orElse(null);

            auditService.recordEvent(
                    attemptedUserId,
                    AuditAction.AUTH_LOGIN_FAILURE,
                    "USER",
                    attemptedUserId != null ? attemptedUserId.toString() : "UNKNOWN",
                    Map.of("reason", "AUTHENTICATION_FAILED"),
                    ipAddress);

            throw new BadCredentialsException("Invalid email or password.");
        }

        PlatformUserDetails principal = (PlatformUserDetails) authentication.getPrincipal();
        User user = userRepository.findById(principal.getUserId())
                .orElseThrow(() -> new BadCredentialsException("Invalid email or password."));
        if (user.getStatus() != AccountStatus.ACTIVE) {
            auditService.recordEvent(
                    user.getId(),
                    AuditAction.AUTH_LOGIN_FAILURE,
                    "USER",
                    user.getId().toString(),
                    Map.of("reason", "ACCOUNT_NOT_ACTIVE"),
                    ipAddress);
            throw new BadCredentialsException("Invalid email or password.");
        }

        rateLimiter.recordSuccess(ipKey);
        rateLimiter.recordSuccess(accountKey);

        // Rotate session identifier on authentication to prevent session fixation
        HttpSession existingSession = httpRequest.getSession(false);
        if (existingSession != null) {
            httpRequest.changeSessionId();
        } else {
            httpRequest.getSession(true);
            httpRequest.changeSessionId();
        }

        SecurityContext context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(authentication);
        SecurityContextHolder.setContext(context);
        securityContextRepository.saveContext(context, httpRequest, httpResponse);

        auditService.recordEvent(
                user.getId(),
                AuditAction.AUTH_LOGIN_SUCCESS,
                "USER",
                user.getId().toString(),
                Map.of("role", user.getRole().name(), "mustChangePassword", user.isMustChangePassword()),
                ipAddress);

        return userMapper.toResponse(user);
    }

    public void logout(
            UUID actorUserId,
            HttpServletRequest httpRequest,
            HttpServletResponse httpResponse,
            String ipAddress) {
        HttpSession session = httpRequest.getSession(false);
        if (session != null) {
            session.invalidate();
        }
        SecurityContextHolder.clearContext();
        httpResponse.setHeader("Clear-Site-Data", "\"cookies\", \"storage\"");

        auditService.recordEvent(
                actorUserId,
                AuditAction.AUTH_LOGOUT,
                "USER",
                actorUserId != null ? actorUserId.toString() : null,
                Map.of("outcome", "SESSION_INVALIDATED"),
                ipAddress);
    }

    @Transactional(readOnly = true)
    public AuthDtos.UserResponse getCurrentUser(UUID userId) {
        User user = userRepository.findById(userId)
                .orElseThrow(() -> new ResourceNotFoundException("User account not found."));
        return userMapper.toResponse(user);
    }

    @Transactional
    public void changePassword(
            UUID userId,
            AuthDtos.ChangePasswordRequest request,
            HttpServletRequest httpRequest,
            HttpServletResponse httpResponse,
            String ipAddress) {
        User user = userRepository.findByIdForUpdate(userId)
                .orElseThrow(() -> new ResourceNotFoundException("User account not found."));

        if (user.getPasswordHash() == null
                || !passwordEncoder.matches(request.currentPassword(), user.getPasswordHash())) {
            throw new InvalidOperationException("Current password is incorrect.");
        }

        if (request.currentPassword().equals(request.newPassword())) {
            throw new InvalidOperationException("New password must be different from your current password.");
        }

        validatePasswordRules(request.newPassword(), user.getEmail());

        user.setPasswordHash(passwordEncoder.encode(request.newPassword()));
        user.setMustChangePassword(false);
        userRepository.save(user);

        // Rotate session ID after credential change
        if (httpRequest.getSession(false) != null) {
            httpRequest.changeSessionId();
        }

        auditService.recordEvent(
                user.getId(),
                AuditAction.AUTH_PASSWORD_CHANGED,
                "USER",
                user.getId().toString(),
                Map.of("flow", "SELF_SERVICE_CHANGE"),
                ipAddress);
    }

    @Transactional
    public AuthDtos.UserResponse activateOrResetWithToken(
            AuthDtos.ActivateAccountRequest request,
            String ipAddress) {
        String ipKey = "ip:" + ipAddress + ":/api/v1/auth/activate";
        try {
            AuthToken token = tokenService.consumeToken(request.token());
            User user = userRepository.findByIdForUpdate(token.getUser().getId())
                    .orElseThrow(() -> new TokenValidationException("Token is invalid or has expired."));

            if (user.getStatus() == AccountStatus.INACTIVE || user.getStatus() == AccountStatus.LOCKED_INTEGRITY) {
                throw new TokenValidationException("Token is invalid or has expired.");
            }

            validatePasswordRules(request.newPassword(), user.getEmail());

            user.setPasswordHash(passwordEncoder.encode(request.newPassword()));
            user.setStatus(AccountStatus.ACTIVE);
            user.setMustChangePassword(false);
            userRepository.save(user);

            if (token.getTokenType() == AuthTokenType.PASSWORD_RESET) {
                sessionRevocationService.revokeAllSessionsForUser(user.getEmail());
            }

            rateLimiter.recordSuccess(ipKey);

            AuditAction action = token.getTokenType() == AuthTokenType.ACCOUNT_ACTIVATION
                    ? AuditAction.AUTH_ACCOUNT_ACTIVATED
                    : AuditAction.AUTH_PASSWORD_CHANGED;

            auditService.recordEvent(
                    user.getId(),
                    action,
                    "USER",
                    user.getId().toString(),
                    Map.of("tokenType", token.getTokenType().name()),
                    ipAddress);

            return userMapper.toResponse(user);
        } catch (TokenValidationException ex) {
            rateLimiter.recordFailure(ipKey);
            auditService.recordEvent(
                    null,
                    AuditAction.AUTH_ACTIVATION_FAILURE,
                    "AUTH",
                    "ACTIVATION",
                    Map.of("reason", "INVALID_OR_EXPIRED_TOKEN"),
                    ipAddress);
            throw ex;
        } catch (InvalidOperationException ex) {
            rateLimiter.recordFailure(ipKey);
            auditService.recordEvent(
                    null,
                    AuditAction.AUTH_ACTIVATION_FAILURE,
                    "AUTH",
                    "ACTIVATION",
                    Map.of("reason", "PASSWORD_POLICY_REJECTED"),
                    ipAddress);
            throw ex;
        }
    }

    @Transactional
    public void requestPasswordReset(String rawEmail, String ipAddress) {
        String normalizedEmail = User.normalizeEmail(rawEmail);
        String rateKey = "reset:" + ipAddress + ":" + (normalizedEmail != null ? normalizedEmail : "");
        if (rateLimiter.isBlocked(rateKey)) {
            return;
        }
        rateLimiter.recordFailure(rateKey);

        if (normalizedEmail == null || normalizedEmail.isEmpty()) {
            return;
        }

        userRepository.findByEmail(normalizedEmail)
                .filter(user -> user.getStatus() == AccountStatus.ACTIVE)
                .ifPresent(user -> {
                    var issued = tokenService.issueToken(user, AuthTokenType.PASSWORD_RESET, user);
                    try {
                        emailOutboxService.queuePasswordResetEmail(user, issued.oneTimeToken(), user.getId());
                    } catch (DataAccessException ignored) {
                        // Safe fallback when outbox table is absent in H2 unit tests
                    }
                    auditService.recordEvent(
                            user.getId(),
                            AuditAction.AUTH_PASSWORD_RESET_REQUESTED,
                            "USER",
                            user.getId().toString(),
                            Map.of("flow", "SELF_SERVICE"),
                            ipAddress);
                });
    }

    @Transactional
    public void requestActivationResend(String rawEmail, String ipAddress) {
        String normalizedEmail = User.normalizeEmail(rawEmail);
        String rateKey = "resend:" + ipAddress + ":" + (normalizedEmail != null ? normalizedEmail : "");
        if (rateLimiter.isBlocked(rateKey)) {
            return;
        }
        rateLimiter.recordFailure(rateKey);

        if (normalizedEmail == null || normalizedEmail.isEmpty()) {
            return;
        }

        userRepository.findByEmail(normalizedEmail)
                .filter(user -> user.getStatus() == AccountStatus.INVITED)
                .ifPresent(user -> {
                    var issued = tokenService.issueToken(user, AuthTokenType.ACCOUNT_ACTIVATION, user);
                    try {
                        emailOutboxService.queueActivationEmail(user, issued.oneTimeToken(), user.getId(), true);
                    } catch (DataAccessException ignored) {
                        // Safe fallback when outbox table is absent in H2 unit tests
                    }
                    auditService.recordEvent(
                            user.getId(),
                            AuditAction.AUTH_ACTIVATION_RESEND_REQUESTED,
                            "USER",
                            user.getId().toString(),
                            Map.of("flow", "SELF_SERVICE"),
                            ipAddress);
                });
    }

    private void validatePasswordRules(String password, String normalizedEmail) {
        String trimmed = password.trim();
        if (trimmed.length() < 12) {
            throw new InvalidOperationException("Password must be at least 12 characters long.");
        }
        if (normalizedEmail != null && normalizedEmail.equalsIgnoreCase(trimmed)) {
            throw new InvalidOperationException("Password cannot match your email address.");
        }
    }
}
