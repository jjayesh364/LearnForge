package com.assessment.platform.security;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Clock;
import java.util.HexFormat;
import java.util.Locale;
import java.util.UUID;
import java.util.regex.Pattern;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

@Component
public class DbAssertionSigner {

    public static final String ASSERTION_VERSION = "v1";
    public static final String ROLE_STUDENT = "assessment_student";
    public static final String ROLE_FACULTY = "assessment_faculty";

    private static final String HMAC_ALGORITHM = "HmacSHA256";
    private static final String SHA256_ALGORITHM = "SHA-256";
    private static final long MAX_VALIDITY_WINDOW_MS = 15_000L;
    private static final long CLOCK_SKEW_TOLERANCE_MS = 5_000L;
    private static final int MIN_ASSERTION_LEN = 40;
    private static final int MAX_ASSERTION_LEN = 1024;
    private static final HexFormat LOWER_HEX = HexFormat.of();
    private static final Pattern HEX_64 = Pattern.compile("^[0-9a-f]{64}$");
    private static final Pattern UUID_LOWER = Pattern.compile(
            "^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$");

    private final DbAssertionProperties properties;
    private final Clock clock;
    private final SecureRandom secureRandom = new SecureRandom();

    @Autowired
    public DbAssertionSigner(DbAssertionProperties properties) {
        this(properties, Clock.systemUTC());
    }

    DbAssertionSigner(DbAssertionProperties properties, Clock clock) {
        this.properties = properties;
        this.clock = clock;
    }

    public static DbAssertionSigner withClock(DbAssertionProperties properties, Clock clock) {
        return new DbAssertionSigner(properties, clock);
    }

    public String signForStudent(UUID userId, String databaseName, String sessionId) {
        return sign(userId, ROLE_STUDENT, databaseName, sessionId);
    }

    public String signForFaculty(UUID userId, String databaseName, String sessionId) {
        return sign(userId, ROLE_FACULTY, databaseName, sessionId);
    }

    public String sign(UUID userId, String dbRole, String databaseName, String sessionId) {
        if (!properties.isEnabled()) {
            throw new IllegalStateException("DB identity assertion signing is disabled");
        }
        if (userId == null) {
            throw new IllegalArgumentException("userId must not be null");
        }
        if (!ROLE_STUDENT.equals(dbRole) && !ROLE_FACULTY.equals(dbRole)) {
            throw new IllegalArgumentException("Unsupported DB role for assertion signing: " + dbRole);
        }
        if (databaseName == null || databaseName.isBlank() || databaseName.contains("|")) {
            throw new IllegalArgumentException("Invalid databaseName for DB assertion");
        }
        if (sessionId == null || sessionId.isBlank()) {
            throw new IllegalArgumentException("sessionId must not be blank");
        }

        int keyVersion = properties.getActiveKeyVersion();
        byte[] keyBytes = properties.resolveKeyBytes(keyVersion);
        if (keyBytes == null) {
            throw new IllegalStateException("Missing HMAC signing key for activeKeyVersion=" + keyVersion);
        }

        long iatMs = clock.millis();
        long expMs = iatMs + properties.getTtlMs();
        String nonce = randomUuidV4().toString().toLowerCase(Locale.ROOT);
        String sidHash = hashSessionId(sessionId);

        String payload = ASSERTION_VERSION
                + "|kid=" + keyVersion
                + "|sub=" + userId.toString().toLowerCase(Locale.ROOT)
                + "|role=" + dbRole
                + "|db=" + databaseName
                + "|sid=" + sidHash
                + "|iat=" + iatMs
                + "|exp=" + expMs
                + "|nonce=" + nonce;

        byte[] mac = computeHmacSha256(payload.getBytes(StandardCharsets.UTF_8), keyBytes);
        return payload + "." + LOWER_HEX.formatHex(mac);
    }

    public boolean verify(String assertion, String expectedRole, String expectedDatabaseName) {
        if (assertion == null
                || assertion.length() < MIN_ASSERTION_LEN
                || assertion.length() > MAX_ASSERTION_LEN) {
            return false;
        }
        if (!ROLE_STUDENT.equals(expectedRole) && !ROLE_FACULTY.equals(expectedRole)) {
            return false;
        }
        if (expectedDatabaseName == null || expectedDatabaseName.isBlank()) {
            return false;
        }

        int dotIndex = assertion.indexOf('.');
        if (dotIndex <= 0 || assertion.indexOf('.', dotIndex + 1) != -1) {
            return false;
        }

        String payload = assertion.substring(0, dotIndex);
        String sigHex = assertion.substring(dotIndex + 1);
        if (!HEX_64.matcher(sigHex).matches()) {
            return false;
        }

        String[] parts = payload.split("\\|", -1);
        if (parts.length != 9 || !ASSERTION_VERSION.equals(parts[0])) {
            return false;
        }
        if (!parts[1].startsWith("kid=")
                || !parts[2].startsWith("sub=")
                || !parts[3].startsWith("role=")
                || !parts[4].startsWith("db=")
                || !parts[5].startsWith("sid=")
                || !parts[6].startsWith("iat=")
                || !parts[7].startsWith("exp=")
                || !parts[8].startsWith("nonce=")) {
            return false;
        }

        int kid;
        long iatMs;
        long expMs;
        try {
            kid = Integer.parseInt(parts[1].substring(4));
            iatMs = Long.parseLong(parts[6].substring(4));
            expMs = Long.parseLong(parts[7].substring(4));
        } catch (NumberFormatException ex) {
            return false;
        }

        String sub = parts[2].substring(4);
        String role = parts[3].substring(5);
        String db = parts[4].substring(3);
        String sid = parts[5].substring(4);
        String nonce = parts[8].substring(6);

        if (!UUID_LOWER.matcher(sub).matches()
                || !UUID_LOWER.matcher(nonce).matches()
                || !HEX_64.matcher(sid).matches()) {
            return false;
        }
        if (!expectedRole.equals(role) || !expectedDatabaseName.equals(db)) {
            return false;
        }

        long validityWindowMs = expMs - iatMs;
        if (validityWindowMs <= 0 || validityWindowMs > MAX_VALIDITY_WINDOW_MS) {
            return false;
        }

        long nowMs = clock.millis();
        if (nowMs < (iatMs - CLOCK_SKEW_TOLERANCE_MS) || nowMs > (expMs + CLOCK_SKEW_TOLERANCE_MS)) {
            return false;
        }

        byte[] keyBytes = properties.resolveKeyBytes(kid);
        if (keyBytes == null) {
            return false;
        }

        byte[] expectedMac = computeHmacSha256(payload.getBytes(StandardCharsets.UTF_8), keyBytes);
        byte[] providedMac = LOWER_HEX.parseHex(sigHex);
        return MessageDigest.isEqual(expectedMac, providedMac);
    }

    public String hashSessionId(String sessionId) {
        if (sessionId == null || sessionId.isBlank()) {
            throw new IllegalArgumentException("sessionId must not be blank");
        }
        try {
            MessageDigest digest = MessageDigest.getInstance(SHA256_ALGORITHM);
            byte[] hash = digest.digest(sessionId.getBytes(StandardCharsets.UTF_8));
            return LOWER_HEX.formatHex(hash);
        } catch (GeneralSecurityException ex) {
            throw new IllegalStateException("Failed to hash session ID with SHA-256", ex);
        }
    }

    private UUID randomUuidV4() {
        byte[] randomBytes = new byte[16];
        secureRandom.nextBytes(randomBytes);
        randomBytes[6] = (byte) ((randomBytes[6] & 0x0f) | 0x40);
        randomBytes[8] = (byte) ((randomBytes[8] & 0x3f) | 0x80);
        ByteBuffer buffer = ByteBuffer.wrap(randomBytes);
        return new UUID(buffer.getLong(), buffer.getLong());
    }

    private static byte[] computeHmacSha256(byte[] payloadBytes, byte[] keyBytes) {
        try {
            Mac mac = Mac.getInstance(HMAC_ALGORITHM);
            mac.init(new SecretKeySpec(keyBytes, HMAC_ALGORITHM));
            return mac.doFinal(payloadBytes);
        } catch (GeneralSecurityException ex) {
            throw new IllegalStateException("Failed to compute HMAC-SHA256 assertion signature", ex);
        }
    }
}
