package com.assessment.platform.repository;

import com.assessment.platform.entity.AuthToken;
import com.assessment.platform.entity.AuthTokenType;
import jakarta.persistence.LockModeType;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface AuthTokenRepository extends JpaRepository<AuthToken, UUID> {

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @EntityGraph(attributePaths = {"user"})
    @Query("SELECT t FROM AuthToken t WHERE t.tokenHash = :tokenHash")
    Optional<AuthToken> findByTokenHashForUpdate(@Param("tokenHash") String tokenHash);

    @Modifying
    @Query("""
            UPDATE AuthToken t
            SET t.usedAt = :now
            WHERE t.user.id = :userId
              AND t.tokenType = :tokenType
              AND t.usedAt IS NULL
            """)
    int invalidateUnusedTokensForUser(
            @Param("userId") UUID userId,
            @Param("tokenType") AuthTokenType tokenType,
            @Param("now") Instant now);
}
