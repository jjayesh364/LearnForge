package com.assessment.platform.mapper;

import com.assessment.platform.dto.LockDtos;
import com.assessment.platform.entity.AccountLock;
import org.springframework.stereotype.Component;

@Component
public class AccountLockMapper {

    public LockDtos.AccountLockResponse toResponse(AccountLock lock) {
        return new LockDtos.AccountLockResponse(
                lock.getId(),
                lock.getUser().getId(),
                lock.getUser().getName(),
                lock.getUser().getEmail(),
                lock.getLockSource(),
                lock.getLockReason(),
                lock.getStatus(),
                lock.getLockedByUser() != null ? lock.getLockedByUser().getId() : null,
                lock.getLockedByUser() != null ? lock.getLockedByUser().getName() : null,
                lock.getLockedAt(),
                lock.getUnlockedByUser() != null ? lock.getUnlockedByUser().getId() : null,
                lock.getUnlockedByUser() != null ? lock.getUnlockedByUser().getName() : null,
                lock.getUnlockedAt(),
                lock.getResolutionReason());
    }
}
