package com.assessment.platform.service;

import com.assessment.platform.dto.UserDtos;
import com.assessment.platform.entity.AuthToken;
import com.assessment.platform.entity.AuthTokenType;
import com.assessment.platform.entity.User;
import com.assessment.platform.exception.TokenValidationException;
import com.assessment.platform.repository.AuthTokenRepository;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Base64;
import java.util.HexFormat;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class TokenService {

    private static final SecureRandom SECURE_RANDOM = new SecureRandom();
    private static final Base64.Encoder URL_ENCODER = Base64.getUrlEncoder().withoutPadding();

    private final AuthTokenRepository authTokenRepository;
    private final long activationTtlHours;
    private final long resetTtlHours;

    public TokenService(
            AuthTokenRepository authTokenRepository,
            @Value("${app.security.activation-token-ttl-hours:24}") long activationTtlHours,
            @Value("${app.security.reset-token-ttl-hours:2}") long resetTtlHours) {
        this.authTokenRepository = authTokenRepository;
        this.activationTtlHours = activationTtlHours;
        this.resetTtlHours = resetTtlHours;
    }

    @Transactional
    public UserDtos.IssuedTokenResponse issueToken(User targetUser, AuthTokenType tokenType, User actorUser) {
        Instant now = Instant.now();
        authTokenRepository.invalidateUnusedTokensForUser(targetUser.getId(), tokenType, now);

        byte[] rawBytes = new byte[32];
        SECURE_RANDOM.nextBytes(rawBytes);
        String rawToken = URL_ENCODER.encodeToString(rawBytes);
        String tokenHash = sha256Hex(rawToken);

        long ttlHours = tokenType == AuthTokenType.ACCOUNT_ACTIVATION ? activationTtlHours : resetTtlHours;
        Instant expiresAt = now.plus(ttlHours, ChronoUnit.HOURS);

        AuthToken token = new AuthToken(
                UUID.randomUUID(),
                targetUser,
                tokenHash,
                tokenType,
                expiresAt,
                actorUser);
        authTokenRepository.save(token);

        return new UserDtos.IssuedTokenResponse(rawToken, tokenType, expiresAt);
    }

    @Transactional
    public AuthToken consumeToken(String rawToken) {
        if (rawToken == null || rawToken.isBlank()) {
            throw new TokenValidationException("Token is invalid or has expired.");
        }
        String tokenHash = sha256Hex(rawToken.trim());
        AuthToken token = authTokenRepository.findByTokenHashForUpdate(tokenHash)
                .orElseThrow(() -> new TokenValidationException("Token is invalid or has expired."));

        Instant now = Instant.now();
        if (token.getUsedAt() != null || !token.getExpiresAt().isAfter(now)) {
            throw new TokenValidationException("Token is invalid or has expired.");
        }

        token.markUsed(now);
        authTokenRepository.save(token);
        return token;
    }

    public static String sha256Hex(String rawToken) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hashed = digest.digest(rawToken.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hashed);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 algorithm unavailable.", e);
        }
    }
}
