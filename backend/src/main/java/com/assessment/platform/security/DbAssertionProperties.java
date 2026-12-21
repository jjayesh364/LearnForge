package com.assessment.platform.security;

import jakarta.annotation.PostConstruct;
import java.util.Base64;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.core.env.Environment;

@ConfigurationProperties(prefix = "app.db-assertion")
public class DbAssertionProperties {

    public static final long MIN_TTL_MS = 1_000L;
    public static final long MAX_TTL_MS = 15_000L;
    public static final int MIN_KEY_BYTES = 32;

    private boolean enabled = true;
    private int activeKeyVersion = 1;
    private long ttlMs = 10_000L;
    private String databaseName = "assessment_platform";
    private Map<String, String> hmacKeys = new LinkedHashMap<>();

    @Autowired(required = false)
    private Environment environment;

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public int getActiveKeyVersion() {
        return activeKeyVersion;
    }

    public void setActiveKeyVersion(int activeKeyVersion) {
        this.activeKeyVersion = activeKeyVersion;
    }

    public long getTtlMs() {
        return ttlMs;
    }

    public void setTtlMs(long ttlMs) {
        this.ttlMs = ttlMs;
    }

    public String getDatabaseName() {
        return databaseName;
    }

    public void setDatabaseName(String databaseName) {
        this.databaseName = databaseName;
    }

    public Map<String, String> getHmacKeys() {
        return hmacKeys;
    }

    public void setHmacKeys(Map<String, String> hmacKeys) {
        this.hmacKeys = hmacKeys == null ? new LinkedHashMap<>() : new LinkedHashMap<>(hmacKeys);
    }

    @PostConstruct
    public void validate() {
        if (ttlMs < MIN_TTL_MS || ttlMs > MAX_TTL_MS) {
            throw new IllegalStateException(
                    "app.db-assertion.ttl-ms must be between " + MIN_TTL_MS + " and " + MAX_TTL_MS);
        }
        if (!enabled) {
            return;
        }
        if (activeKeyVersion < 1) {
            throw new IllegalStateException("app.db-assertion.active-key-version must be >= 1");
        }
        if (databaseName == null || databaseName.isBlank()) {
            throw new IllegalStateException("app.db-assertion.database-name must not be blank");
        }
        for (Map.Entry<String, String> entry : hmacKeys.entrySet()) {
            if (entry.getValue() == null || entry.getValue().isBlank()) {
                continue;
            }
            int version;
            try {
                version = Integer.parseInt(entry.getKey().trim());
            } catch (NumberFormatException ex) {
                throw new IllegalStateException(
                        "Invalid app.db-assertion.hmac-keys key version: " + entry.getKey());
            }
            decodeAndValidateKey(version, entry.getValue());
        }
        byte[] activeKey = resolveKeyBytes(activeKeyVersion);
        if (activeKey == null) {
            throw new IllegalStateException(
                    "Missing HMAC signing key for activeKeyVersion=" + activeKeyVersion);
        }
    }

    public byte[] resolveKeyBytes(int keyVersion) {
        if (keyVersion < 1) {
            return null;
        }
        String raw = hmacKeys.get(String.valueOf(keyVersion));
        if ((raw == null || raw.isBlank()) && environment != null) {
            raw = environment.getProperty("DB_ASSERTION_HMAC_KEY_" + keyVersion);
        }
        if (raw == null || raw.isBlank()) {
            return null;
        }
        return decodeAndValidateKey(keyVersion, raw);
    }

    public Set<Integer> configuredKeyVersions() {
        Set<Integer> versions = new TreeSet<>();
        for (Map.Entry<String, String> entry : hmacKeys.entrySet()) {
            if (entry.getValue() != null && !entry.getValue().isBlank()) {
                try {
                    versions.add(Integer.parseInt(entry.getKey().trim()));
                } catch (NumberFormatException ignored) {
                    // Validated separately during startup validation
                }
            }
        }
        return Collections.unmodifiableSet(versions);
    }

    private static byte[] decodeAndValidateKey(int version, String encodedKey) {
        final byte[] decoded;
        try {
            decoded = Base64.getDecoder().decode(encodedKey.trim());
        } catch (IllegalArgumentException ex) {
            throw new IllegalStateException(
                    "HMAC signing key for version " + version + " is not valid Base64");
        }
        if (decoded.length < MIN_KEY_BYTES) {
            throw new IllegalStateException(
                    "HMAC signing key for version " + version + " must decode to at least "
                            + MIN_KEY_BYTES + " bytes");
        }
        return decoded;
    }

    @Override
    public String toString() {
        return "DbAssertionProperties{"
                + "enabled=" + enabled
                + ", activeKeyVersion=" + activeKeyVersion
                + ", ttlMs=" + ttlMs
                + ", databaseName='" + databaseName + '\''
                + ", configuredKeyVersions=" + configuredKeyVersions()
                + '}';
    }
}
