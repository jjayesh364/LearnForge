package com.assessment.platform.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "account_locks")
public class AccountLock {

    @Id
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "user_id", nullable = false, updatable = false)
    private User user;

    @Enumerated(EnumType.STRING)
    @Column(name = "lock_source", nullable = false, length = 30)
    private LockSource lockSource;

    @Column(name = "lock_reason", nullable = false, length = 500)
    private String lockReason;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 20)
    private LockStatus status;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "locked_by_user_id", updatable = false)
    private User lockedByUser;

    @Column(name = "locked_at", nullable = false, updatable = false)
    private Instant lockedAt;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "unlocked_by_user_id")
    private User unlockedByUser;

    @Column(name = "unlocked_at")
    private Instant unlockedAt;

    @Column(name = "resolution_reason", length = 500)
    private String resolutionReason;

    protected AccountLock() {
    }

    public AccountLock(
            UUID id,
            User user,
            LockSource lockSource,
            String lockReason,
            User lockedByUser) {
        this.id = id != null ? id : UUID.randomUUID();
        this.user = user;
        this.lockSource = lockSource != null ? lockSource : LockSource.ADMIN_MANUAL;
        this.lockReason = lockReason != null ? lockReason.trim() : null;
        this.status = LockStatus.ACTIVE_LOCK;
        this.lockedByUser = lockedByUser;
        this.lockedAt = Instant.now();
    }

    @PrePersist
    void onCreate() {
        if (this.id == null) {
            this.id = UUID.randomUUID();
        }
        if (this.lockedAt == null) {
            this.lockedAt = Instant.now();
        }
    }

    public void unlock(User unlockedBy, String resolutionReason) {
        this.status = LockStatus.UNLOCKED;
        this.unlockedByUser = unlockedBy;
        this.unlockedAt = Instant.now();
        this.resolutionReason = resolutionReason != null ? resolutionReason.trim() : null;
    }

    public UUID getId() {
        return id;
    }

    public User getUser() {
        return user;
    }

    public LockSource getLockSource() {
        return lockSource;
    }

    public String getLockReason() {
        return lockReason;
    }

    public LockStatus getStatus() {
        return status;
    }

    public User getLockedByUser() {
        return lockedByUser;
    }

    public Instant getLockedAt() {
        return lockedAt;
    }

    public User getUnlockedByUser() {
        return unlockedByUser;
    }

    public Instant getUnlockedAt() {
        return unlockedAt;
    }

    public String getResolutionReason() {
        return resolutionReason;
    }
}
