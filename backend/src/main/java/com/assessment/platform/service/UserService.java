package com.assessment.platform.service;

import com.assessment.platform.audit.AuditAction;
import com.assessment.platform.audit.AuditService;
import com.assessment.platform.dto.AuditDtos;
import com.assessment.platform.dto.AuthDtos;
import com.assessment.platform.dto.LockDtos;
import com.assessment.platform.dto.UserDtos;
import com.assessment.platform.entity.AccountStatus;
import com.assessment.platform.entity.AuthTokenType;
import com.assessment.platform.entity.LockStatus;
import com.assessment.platform.entity.User;
import com.assessment.platform.entity.UserRole;
import com.assessment.platform.exception.DuplicateResourceException;
import com.assessment.platform.exception.InvalidOperationException;
import com.assessment.platform.exception.ResourceNotFoundException;
import com.assessment.platform.mapper.AccountLockMapper;
import com.assessment.platform.mapper.AuditLogMapper;
import com.assessment.platform.mapper.UserMapper;
import com.assessment.platform.repository.AccountLockRepository;
import com.assessment.platform.repository.AuditLogRepository;
import com.assessment.platform.repository.UserRepository;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class UserService {

    private final UserRepository userRepository;
    private final AccountLockRepository accountLockRepository;
    private final AuditLogRepository auditLogRepository;
    private final TokenService tokenService;
    private final SessionRevocationService sessionRevocationService;
    private final AuditService auditService;
    private final UserMapper userMapper;
    private final AccountLockMapper lockMapper;
    private final AuditLogMapper auditLogMapper;

    public UserService(
            UserRepository userRepository,
            AccountLockRepository accountLockRepository,
            AuditLogRepository auditLogRepository,
            TokenService tokenService,
            SessionRevocationService sessionRevocationService,
            AuditService auditService,
            UserMapper userMapper,
            AccountLockMapper lockMapper,
            AuditLogMapper auditLogMapper) {
        this.userRepository = userRepository;
        this.accountLockRepository = accountLockRepository;
        this.auditLogRepository = auditLogRepository;
        this.tokenService = tokenService;
        this.sessionRevocationService = sessionRevocationService;
        this.auditService = auditService;
        this.userMapper = userMapper;
        this.lockMapper = lockMapper;
        this.auditLogMapper = auditLogMapper;
    }

    @Transactional
    public UserDtos.CreateUserResponse createUser(
            UserDtos.CreateUserRequest request,
            UUID adminUserId,
            String ipAddress) {

        String normalizedEmail = User.normalizeEmail(request.email());
        if (normalizedEmail == null || normalizedEmail.isEmpty()) {
            throw new InvalidOperationException("A valid email address is required.");
        }
        if (userRepository.existsByEmail(normalizedEmail)) {
            throw new DuplicateResourceException("An account with this email address already exists.");
        }

        User admin = userRepository.findById(adminUserId)
                .orElseThrow(() -> new ResourceNotFoundException("Administrator account not found."));

        User newUser = new User(
                UUID.randomUUID(),
                request.name(),
                normalizedEmail,
                null,
                request.role(),
                AccountStatus.INVITED,
                true);
        User saved = userRepository.save(newUser);

        UserDtos.IssuedTokenResponse token =
                tokenService.issueToken(saved, AuthTokenType.ACCOUNT_ACTIVATION, admin);

        auditService.recordEvent(
                adminUserId,
                AuditAction.USER_CREATED,
                "USER",
                saved.getId().toString(),
                Map.of(
                        "email", saved.getEmail(),
                        "role", saved.getRole().name(),
                        "status", saved.getStatus().name()),
                ipAddress);

        return new UserDtos.CreateUserResponse(userMapper.toResponse(saved), token);
    }

    @Transactional(readOnly = true)
    public AuditDtos.PagedResponse<AuthDtos.UserResponse> listUsers(
            UserRole role,
            AccountStatus status,
            String search,
            int page,
            int size) {
        int safePage = Math.max(0, page);
        int safeSize = Math.min(100, Math.max(1, size));
        String normalizedSearch = (search != null && !search.isBlank()) ? search.trim() : null;

        Page<User> result = userRepository.searchUsers(
                role,
                status,
                normalizedSearch,
                PageRequest.of(safePage, safeSize, Sort.by(Sort.Direction.DESC, "createdAt")));

        List<AuthDtos.UserResponse> items = result.getContent().stream()
                .map(userMapper::toResponse)
                .toList();

        return new AuditDtos.PagedResponse<>(
                items,
                result.getNumber(),
                result.getSize(),
                result.getTotalElements(),
                result.getTotalPages());
    }

    @Transactional(readOnly = true)
    public UserDtos.UserDetailResponse getUserDetail(UUID userId) {
        User user = userRepository.findById(userId)
                .orElseThrow(() -> new ResourceNotFoundException("User not found."));

        List<LockDtos.AccountLockResponse> locks = accountLockRepository.findByUserIdOrderByLockedAtDesc(userId)
                .stream()
                .map(lockMapper::toResponse)
                .toList();

        return new UserDtos.UserDetailResponse(userMapper.toResponse(user), locks);
    }

    @Transactional
    public AuthDtos.UserResponse updateUserStatus(
            UUID targetUserId,
            AccountStatus newStatus,
            UUID adminUserId,
            String ipAddress) {

        if (newStatus != AccountStatus.ACTIVE && newStatus != AccountStatus.INACTIVE) {
            throw new InvalidOperationException("Status updates are limited to ACTIVE or INACTIVE. Use lock/unlock endpoints for account locks.");
        }

        User user = userRepository.findByIdForUpdate(targetUserId)
                .orElseThrow(() -> new ResourceNotFoundException("User not found."));

        if (user.getId().equals(adminUserId) && newStatus == AccountStatus.INACTIVE) {
            throw new InvalidOperationException("Administrators cannot deactivate their own account.");
        }

        if (user.getStatus() == AccountStatus.LOCKED_INTEGRITY) {
            throw new InvalidOperationException("Locked accounts must be unlocked via the account lock review endpoint.");
        }

        if (newStatus == AccountStatus.ACTIVE && user.getPasswordHash() == null) {
            throw new InvalidOperationException("Invited users must complete account activation before becoming ACTIVE.");
        }

        AccountStatus previous = user.getStatus();
        user.setStatus(newStatus);
        User saved = userRepository.save(user);

        if (newStatus == AccountStatus.INACTIVE) {
            sessionRevocationService.revokeAllSessionsForUser(saved.getEmail());
        }

        AuditAction action = newStatus == AccountStatus.ACTIVE
                ? AuditAction.USER_ACTIVATED
                : AuditAction.USER_DEACTIVATED;

        auditService.recordEvent(
                adminUserId,
                action,
                "USER",
                saved.getId().toString(),
                Map.of("previousStatus", previous.name(), "newStatus", newStatus.name()),
                ipAddress);

        return userMapper.toResponse(saved);
    }

    @Transactional
    public UserDtos.IssuedTokenResponse reissueProvisioningToken(
            UUID targetUserId,
            UUID adminUserId,
            String ipAddress) {

        User user = userRepository.findByIdForUpdate(targetUserId)
                .orElseThrow(() -> new ResourceNotFoundException("User not found."));

        if (user.getStatus() == AccountStatus.INACTIVE || user.getStatus() == AccountStatus.LOCKED_INTEGRITY) {
            throw new InvalidOperationException("Cannot issue provisioning or reset tokens for inactive or locked accounts.");
        }

        User admin = userRepository.findById(adminUserId)
                .orElseThrow(() -> new ResourceNotFoundException("Administrator account not found."));

        AuthTokenType tokenType;
        AuditAction auditAction;
        if (user.getStatus() == AccountStatus.INVITED) {
            tokenType = AuthTokenType.ACCOUNT_ACTIVATION;
            auditAction = AuditAction.USER_ACTIVATION_TOKEN_REISSUED;
        } else {
            tokenType = AuthTokenType.PASSWORD_RESET;
            auditAction = AuditAction.USER_PASSWORD_RESET_ISSUED;
            user.setMustChangePassword(true);
            userRepository.save(user);
        }

        UserDtos.IssuedTokenResponse token = tokenService.issueToken(user, tokenType, admin);

        auditService.recordEvent(
                adminUserId,
                auditAction,
                "USER",
                user.getId().toString(),
                Map.of("tokenType", tokenType.name()),
                ipAddress);

        return token;
    }

    @Transactional(readOnly = true)
    public UserDtos.AdminDashboardResponse getAdminDashboardStats() {
        long totalUsers = userRepository.count();
        long activeUsers = userRepository.countByStatus(AccountStatus.ACTIVE);
        long invitedUsers = userRepository.countByStatus(AccountStatus.INVITED);
        long inactiveUsers = userRepository.countByStatus(AccountStatus.INACTIVE);
        long lockedUsers = userRepository.countByStatus(AccountStatus.LOCKED_INTEGRITY);
        long totalAdmins = userRepository.countByRole(UserRole.ADMIN);
        long totalFaculty = userRepository.countByRole(UserRole.FACULTY);
        long totalStudents = userRepository.countByRole(UserRole.STUDENT);
        long activeLockCount = accountLockRepository.countByStatus(LockStatus.ACTIVE_LOCK);

        List<AuditDtos.AuditLogResponse> recentLogs = auditLogRepository
                .searchLogs(null, null, null, PageRequest.of(0, 10))
                .getContent()
                .stream()
                .map(auditLogMapper::toResponse)
                .toList();

        return new UserDtos.AdminDashboardResponse(
                totalUsers,
                activeUsers,
                invitedUsers,
                inactiveUsers,
                lockedUsers,
                totalAdmins,
                totalFaculty,
                totalStudents,
                activeLockCount,
                recentLogs);
    }
}
