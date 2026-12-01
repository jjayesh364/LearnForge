package com.assessment.platform.service;

import com.assessment.platform.audit.AuditAction;
import com.assessment.platform.audit.AuditService;
import com.assessment.platform.dto.AuditDtos;
import com.assessment.platform.dto.LockDtos;
import com.assessment.platform.entity.AccountLock;
import com.assessment.platform.entity.AccountStatus;
import com.assessment.platform.entity.LockSource;
import com.assessment.platform.entity.LockStatus;
import com.assessment.platform.entity.User;
import com.assessment.platform.exception.InvalidOperationException;
import com.assessment.platform.exception.ResourceNotFoundException;
import com.assessment.platform.mapper.AccountLockMapper;
import com.assessment.platform.repository.AccountLockRepository;
import com.assessment.platform.repository.UserRepository;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class AccountLockService {

    private final AccountLockRepository accountLockRepository;
    private final UserRepository userRepository;
    private final SessionRevocationService sessionRevocationService;
    private final AuditService auditService;
    private final AccountLockMapper lockMapper;

    public AccountLockService(
            AccountLockRepository accountLockRepository,
            UserRepository userRepository,
            SessionRevocationService sessionRevocationService,
            AuditService auditService,
            AccountLockMapper lockMapper) {
        this.accountLockRepository = accountLockRepository;
        this.userRepository = userRepository;
        this.sessionRevocationService = sessionRevocationService;
        this.auditService = auditService;
        this.lockMapper = lockMapper;
    }

    @Transactional
    public LockDtos.AccountLockResponse lockAccount(
            UUID targetUserId,
            LockDtos.LockAccountRequest request,
            UUID adminUserId,
            String ipAddress) {

        if (targetUserId.equals(adminUserId)) {
            throw new InvalidOperationException("Administrators cannot lock their own account.");
        }

        User targetUser = userRepository.findByIdForUpdate(targetUserId)
                .orElseThrow(() -> new ResourceNotFoundException("User not found."));

        if (targetUser.getStatus() == AccountStatus.LOCKED_INTEGRITY) {
            throw new InvalidOperationException("Account is already locked.");
        }

        User admin = userRepository.findById(adminUserId)
                .orElseThrow(() -> new ResourceNotFoundException("Administrator account not found."));

        AccountStatus previousStatus = targetUser.getStatus();
        targetUser.setStatus(AccountStatus.LOCKED_INTEGRITY);
        userRepository.save(targetUser);

        AccountLock lock = new AccountLock(
                UUID.randomUUID(),
                targetUser,
                LockSource.ADMIN_MANUAL,
                request.lockReason(),
                admin);
        AccountLock savedLock = accountLockRepository.save(lock);

        int revokedSessions = sessionRevocationService.revokeAllSessionsForUser(targetUser.getEmail());

        auditService.recordEvent(
                adminUserId,
                AuditAction.ACCOUNT_LOCKED,
                "ACCOUNT_LOCK",
                savedLock.getId().toString(),
                Map.of(
                        "targetUserId", targetUser.getId().toString(),
                        "previousStatus", previousStatus.name(),
                        "lockReason", savedLock.getLockReason(),
                        "revokedSessions", revokedSessions),
                ipAddress);

        AccountLock hydrated = accountLockRepository.findWithDetailsById(savedLock.getId())
                .orElse(savedLock);
        return lockMapper.toResponse(hydrated);
    }

    @Transactional
    public LockDtos.AccountLockResponse unlockAccount(
            UUID lockId,
            LockDtos.UnlockAccountRequest request,
            UUID adminUserId,
            String ipAddress) {

        AccountLock lock = accountLockRepository.findWithDetailsById(lockId)
                .orElseThrow(() -> new ResourceNotFoundException("Account lock record not found."));

        if (lock.getStatus() != LockStatus.ACTIVE_LOCK) {
            throw new InvalidOperationException("This lock record has already been unlocked.");
        }

        User targetUser = userRepository.findByIdForUpdate(lock.getUser().getId())
                .orElseThrow(() -> new ResourceNotFoundException("Target user not found."));

        User admin = userRepository.findById(adminUserId)
                .orElseThrow(() -> new ResourceNotFoundException("Administrator account not found."));

        lock.unlock(admin, request.resolutionReason());
        accountLockRepository.save(lock);

        AccountStatus restoredStatus = targetUser.getPasswordHash() != null
                ? AccountStatus.ACTIVE
                : AccountStatus.INVITED;
        targetUser.setStatus(restoredStatus);
        userRepository.save(targetUser);

        auditService.recordEvent(
                adminUserId,
                AuditAction.ACCOUNT_UNLOCKED,
                "ACCOUNT_LOCK",
                lock.getId().toString(),
                Map.of(
                        "targetUserId", targetUser.getId().toString(),
                        "restoredStatus", restoredStatus.name(),
                        "resolutionReason", lock.getResolutionReason()),
                ipAddress);

        return lockMapper.toResponse(lock);
    }

    @Transactional(readOnly = true)
    public AuditDtos.PagedResponse<LockDtos.AccountLockResponse> listLocks(
            LockStatus status,
            int page,
            int size) {
        int safePage = Math.max(0, page);
        int safeSize = Math.min(100, Math.max(1, size));
        PageRequest pageable = PageRequest.of(safePage, safeSize);

        Page<AccountLock> locks = status != null
                ? accountLockRepository.findByStatusOrderByLockedAtDesc(status, pageable)
                : accountLockRepository.findAllByOrderByLockedAtDesc(pageable);

        List<LockDtos.AccountLockResponse> items = locks.getContent().stream()
                .map(lockMapper::toResponse)
                .toList();

        return new AuditDtos.PagedResponse<>(
                items,
                locks.getNumber(),
                locks.getSize(),
                locks.getTotalElements(),
                locks.getTotalPages());
    }
}
