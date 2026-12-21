package com.assessment.worker.config;

import java.util.Locale;
import java.util.Map;
import java.util.Objects;

/**
 * Controls AppArmor enforcement for sandbox containers.
 * Defaults strictly to {@link #ENFORCED}; local Windows Docker Desktop WSL2 dev requires
 * an explicit {@code WORKER_APPARMOR_MODE=WSL2_DEV_DISABLED} setting.
 */
public enum AppArmorMode {
    ENFORCED,
    WSL2_DEV_DISABLED;

    public static final String ENV_VAR = "WORKER_APPARMOR_MODE";
    public static final String DOCKER_DEFAULT_PROFILE = "apparmor=docker-default";

    public static AppArmorMode fromEnvironment() {
        return fromEnvironment(System.getenv());
    }

    public static AppArmorMode fromEnvironment(Map<String, String> env) {
        Objects.requireNonNull(env, "env must not be null");
        String raw = env.get(ENV_VAR);
        if (raw == null || raw.isBlank()) {
            return ENFORCED;
        }
        return switch (raw.trim().toUpperCase(Locale.ROOT)) {
            case "ENFORCED" -> ENFORCED;
            case "WSL2_DEV_DISABLED" -> WSL2_DEV_DISABLED;
            default -> throw new IllegalArgumentException(
                    "Invalid " + ENV_VAR + " value '" + raw + "'; expected ENFORCED or WSL2_DEV_DISABLED"
            );
        };
    }
}
