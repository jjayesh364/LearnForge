package com.assessment.platform.config;

import com.assessment.platform.audit.AuditAction;
import com.assessment.platform.audit.AuditService;
import com.assessment.platform.entity.AccountStatus;
import com.assessment.platform.entity.User;
import com.assessment.platform.entity.UserRole;
import com.assessment.platform.repository.UserRepository;
import java.util.Map;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

/**
 * Bootstraps an initial ADMIN account ONLY when 0 ADMIN accounts exist and
 * BOOTSTRAP_ADMIN_EMAIL / BOOTSTRAP_ADMIN_PASSWORD environment variables are explicitly supplied.
 * Forces password rotation on first login.
 */
@Component
public class AuthBootstrapRunner implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(AuthBootstrapRunner.class);

    private final UserRepository userRepository;
    private final PasswordEncoder passwordEncoder;
    private final AuditService auditService;
    private final String adminName;
    private final String adminEmail;
    private final String adminPassword;

    public AuthBootstrapRunner(
            UserRepository userRepository,
            PasswordEncoder passwordEncoder,
            AuditService auditService,
            @Value("${app.bootstrap.admin-name:Platform Administrator}") String adminName,
            @Value("${app.bootstrap.admin-email:}") String adminEmail,
            @Value("${app.bootstrap.admin-password:}") String adminPassword) {
        this.userRepository = userRepository;
        this.passwordEncoder = passwordEncoder;
        this.auditService = auditService;
        this.adminName = adminName;
        this.adminEmail = adminEmail;
        this.adminPassword = adminPassword;
    }

    @Override
    @Transactional
    public void run(ApplicationArguments args) {
        if (userRepository.countByRole(UserRole.ADMIN) > 0) {
            return;
        }
        if (!StringUtils.hasText(adminEmail) || !StringUtils.hasText(adminPassword)) {
            log.info("No ADMIN accounts found and bootstrap credentials not configured; skipping bootstrap.");
            return;
        }
        if (adminPassword.trim().length() < 12) {
            throw new IllegalStateException("BOOTSTRAP_ADMIN_PASSWORD must be at least 12 characters long.");
        }

        String normalizedEmail = User.normalizeEmail(adminEmail);
        if (userRepository.existsByEmail(normalizedEmail)) {
            log.warn("Bootstrap admin email already exists with a different role; skipping bootstrap.");
            return;
        }

        String resolvedName = StringUtils.hasText(adminName) ? adminName.trim() : "Platform Administrator";
        User admin = new User(
                UUID.randomUUID(),
                resolvedName,
                normalizedEmail,
                passwordEncoder.encode(adminPassword),
                UserRole.ADMIN,
                AccountStatus.ACTIVE,
                true);
        User saved = userRepository.save(admin);

        auditService.recordEvent(
                null,
                AuditAction.ADMIN_BOOTSTRAP_CREATED,
                "USER",
                saved.getId().toString(),
                Map.of("email", saved.getEmail(), "mustChangePassword", true),
                "SYSTEM_BOOTSTRAP");

        log.info("Bootstrapped initial ADMIN account id={} (password rotation required on first login).", saved.getId());
    }
}
