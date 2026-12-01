package com.assessment.platform.dto;

import java.time.Instant;

public final class HealthDtos {

    private HealthDtos() {
    }

    public record HealthResponse(
            String status,
            String database,
            Instant timestamp) {
    }

    public record RoleOverviewResponse(
            String role,
            String message,
            String phaseStatus) {
    }
}
