package com.assessment.platform.dto;

import com.assessment.platform.entity.UserRole;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

public final class BulkImportDtos {

    private BulkImportDtos() {
    }

    public record ParsedUserRow(
            int rowNumber,
            String fullName,
            String email,
            String identifier,
            String department,
            String programme,
            String semester,
            String sectionGroup,
            String academicYear,
            String designation,
            boolean valid,
            List<String> errors
    ) {
    }

    public record BulkImportPreviewResponse(
            UserRole targetRole,
            String filename,
            int totalRows,
            int validCount,
            int invalidCount,
            List<ParsedUserRow> rows
    ) {
    }

    public record ImportRowInput(
            int rowNumber,
            String fullName,
            String email,
            String identifier,
            String department,
            String programme,
            String semester,
            String sectionGroup,
            String academicYear,
            String designation
    ) {
    }

    public record BulkImportExecuteRequest(
            @NotNull(message = "Target role is required.")
            UserRole targetRole,
            String filename,
            @NotEmpty(message = "At least one row is required.")
            @Valid
            List<ImportRowInput> rows
    ) {
    }

    public record BulkImportRowResultResponse(
            UUID id,
            int rowNumber,
            String fullName,
            String email,
            String identifier,
            String department,
            String programme,
            String semester,
            String sectionGroup,
            String academicYear,
            String designation,
            String rowStatus,
            String errorMessage,
            UUID createdUserId
    ) {
    }

    public record BulkImportJobResponse(
            UUID id,
            String targetRole,
            String originalFilename,
            UUID uploadedByUserId,
            String status,
            int totalRows,
            int createdCount,
            int failedCount,
            int skippedCount,
            Instant createdAt
    ) {
    }

    public record BulkImportDetailResponse(
            BulkImportJobResponse job,
            List<BulkImportRowResultResponse> rows
    ) {
    }
}
