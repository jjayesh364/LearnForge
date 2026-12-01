package com.assessment.platform.repository;

import com.assessment.platform.entity.AccountLock;
import com.assessment.platform.entity.LockStatus;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;

public interface AccountLockRepository extends JpaRepository<AccountLock, UUID> {

    @EntityGraph(attributePaths = {"user", "lockedByUser", "unlockedByUser"})
    Optional<AccountLock> findWithDetailsById(UUID id);

    @EntityGraph(attributePaths = {"user", "lockedByUser", "unlockedByUser"})
    Optional<AccountLock> findFirstByUserIdAndStatusOrderByLockedAtDesc(UUID userId, LockStatus status);

    @EntityGraph(attributePaths = {"user", "lockedByUser", "unlockedByUser"})
    List<AccountLock> findByUserIdOrderByLockedAtDesc(UUID userId);

    @EntityGraph(attributePaths = {"user", "lockedByUser", "unlockedByUser"})
    Page<AccountLock> findAllByOrderByLockedAtDesc(Pageable pageable);

    @EntityGraph(attributePaths = {"user", "lockedByUser", "unlockedByUser"})
    Page<AccountLock> findByStatusOrderByLockedAtDesc(LockStatus status, Pageable pageable);

    long countByStatus(LockStatus status);
}
