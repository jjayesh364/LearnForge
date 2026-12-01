package com.assessment.platform;

import com.assessment.platform.entity.AccountStatus;
import com.assessment.platform.entity.User;
import com.assessment.platform.entity.UserRole;
import com.assessment.platform.repository.AccountLockRepository;
import com.assessment.platform.repository.AuditLogRepository;
import com.assessment.platform.repository.AuthTokenRepository;
import com.assessment.platform.repository.UserRepository;
import com.assessment.platform.security.LoginRateLimiter;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;

@Component
public class TestSupport {

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private AuthTokenRepository authTokenRepository;

    @Autowired
    private AccountLockRepository accountLockRepository;

    @Autowired
    private AuditLogRepository auditLogRepository;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @Autowired
    private LoginRateLimiter loginRateLimiter;

    public void resetDatabase() {
        loginRateLimiter.clearAll();
        auditLogRepository.deleteAll();
        accountLockRepository.deleteAll();
        authTokenRepository.deleteAll();
        userRepository.deleteAll();
    }

    public User createActiveUser(String name, String email, String rawPassword, UserRole role, boolean mustChangePassword) {
        User user = new User(
                UUID.randomUUID(),
                name,
                email,
                passwordEncoder.encode(rawPassword),
                role,
                AccountStatus.ACTIVE,
                mustChangePassword);
        return userRepository.save(user);
    }
}
