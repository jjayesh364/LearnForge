package com.assessment.platform.dto;

import com.assessment.platform.entity.LockSource;
import com.assessment.platform.entity.LockStatus;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.UUID;

public final class LockDtos {

    private LockDtos() {
    }

    public record LockAccountRequest(
            @NotBlank(message = "A lock reason is required.")
            @Size(min = 5, max = 500, message = "Lock reason must be between 5 and 500 characters.")
            String lockReason) {
    }

    public record UnlockAccountRequest(
            @NotBlank(message = "A resolution reason is required.")
            @Size(min = 5, max = 500, message = "Resolution reason must be between 5 and 500 characters.")
            String resolutionReason) {
    }

    public record AccountLockResponse(
            UUID id,
            UUID userId,
            String userName,
            String userEmail,
            LockSource lockSource,
            String lockReason,
            LockStatus status,
            UUID lockedByUserId,
            String lockedByName,
            Instant lockedAt,
            UUID unlockedByUserId,
            String unlockedByName,
            Instant unlockedAt,
            String resolutionReason) {
    }
}
