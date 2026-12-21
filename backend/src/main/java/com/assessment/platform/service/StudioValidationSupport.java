package com.assessment.platform.service;

import com.assessment.platform.dto.CourseStudioDtos;
import com.assessment.platform.exception.InvalidOperationException;
import java.net.URI;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

public final class StudioValidationSupport {

    private static final Set<String> CREATION_SOURCES = Set.of("MANUAL", "EXCEL_IMPORT", "AI_GENERATED");
    private static final Set<String> REVIEW_STATUSES = Set.of("NOT_REQUIRED", "PENDING_REVIEW", "APPROVED", "REJECTED");
    private static final Set<String> MATERIAL_TYPES = Set.of("DOCUMENT", "REFERENCE_LINK", "CODE_SAMPLE", "VIDEO_LINK", "SLIDES");
    private static final Set<String> QUESTION_TYPES = Set.of("SINGLE_CHOICE", "MULTIPLE_CHOICE");
    private static final Set<String> AI_SOURCE_TYPES = Set.of(
            "SYLLABUS_TEXT",
            "PDF_UPLOAD",
            "PPTX_UPLOAD",
            "PPT_UPLOAD",
            "DOCX_UPLOAD",
            "TXT_UPLOAD",
            "MULTI_SOURCE_COURSE");

    private StudioValidationSupport() {
    }

    public static String normalizeCreationSource(String raw) {
        if (raw == null || raw.isBlank()) {
            return "MANUAL";
        }
        String normalized = raw.trim().toUpperCase();
        if (!CREATION_SOURCES.contains(normalized)) {
            throw new InvalidOperationException("Unsupported creation source.");
        }
        return normalized;
    }

    public static String normalizeReviewStatus(String raw, String fallback) {
        if (raw == null || raw.isBlank()) {
            return fallback;
        }
        String normalized = raw.trim().toUpperCase();
        if (!REVIEW_STATUSES.contains(normalized)) {
            throw new InvalidOperationException("Unsupported review status.");
        }
        return normalized;
    }

    public static String validateAiSourceType(String raw) {
        if (raw == null || !AI_SOURCE_TYPES.contains(raw.trim().toUpperCase())) {
            throw new InvalidOperationException(
                    "AI generation sourceType must be SYLLABUS_TEXT, PDF_UPLOAD, PPTX_UPLOAD, or PPT_UPLOAD.");
        }
        return raw.trim().toUpperCase();
    }

    public static void validateMaterial(String materialType, String contentUrl, String contentText) {
        if (materialType == null || !MATERIAL_TYPES.contains(materialType)) {
            throw new InvalidOperationException("Unsupported learning material type.");
        }
        if (contentUrl != null && !contentUrl.isBlank()) {
            validateHttpUrl(contentUrl.trim());
        }
        if (("VIDEO_LINK".equals(materialType) || "REFERENCE_LINK".equals(materialType))
                && (contentUrl == null || contentUrl.isBlank())) {
            throw new InvalidOperationException(materialType + " requires a valid HTTP/HTTPS URL.");
        }
        if ((contentUrl == null || contentUrl.isBlank()) && (contentText == null || contentText.isBlank())) {
            throw new InvalidOperationException("Learning material requires either a URL reference or text content.");
        }
    }

    public static void validateHttpUrl(String rawUrl) {
        try {
            URI uri = URI.create(rawUrl);
            String scheme = uri.getScheme();
            if (scheme == null || (!"http".equalsIgnoreCase(scheme) && !"https".equalsIgnoreCase(scheme))) {
                throw new InvalidOperationException("Material URL must use http or https.");
            }
            if (uri.getHost() == null || uri.getHost().isBlank()) {
                throw new InvalidOperationException("Material URL must include a valid host.");
            }
        } catch (IllegalArgumentException ex) {
            throw new InvalidOperationException("Material URL is malformed.");
        }
    }

    public static void validateQuestionPayload(
            String questionType,
            List<CourseStudioDtos.QuestionOptionRequest> options) {
        if (questionType == null || !QUESTION_TYPES.contains(questionType)) {
            throw new InvalidOperationException("Question type must be SINGLE_CHOICE or MULTIPLE_CHOICE.");
        }
        if (options == null || options.size() < 2) {
            throw new InvalidOperationException("Each MCQ question requires at least two options.");
        }
        long correctCount = options.stream()
                .filter(opt -> Boolean.TRUE.equals(opt.isCorrect()) && !Boolean.FALSE.equals(opt.isActive()))
                .count();
        if (correctCount == 0) {
            throw new InvalidOperationException("Each question requires at least one active correct option.");
        }
        if ("SINGLE_CHOICE".equals(questionType) && correctCount != 1) {
            throw new InvalidOperationException("SINGLE_CHOICE questions must have exactly one correct option.");
        }
    }

    public static void requireDraftVersion(CourseStudioDtos.CourseVersionResponse version) {
        if (!"DRAFT".equals(version.status())) {
            throw new InvalidOperationException("Only DRAFT course versions can be modified.");
        }
    }

    public static void validateReorderIds(List<UUID> existingIds, List<UUID> requestedIds, String label) {
        if (requestedIds == null || requestedIds.size() != existingIds.size()) {
            throw new InvalidOperationException("Reorder list must contain all existing " + label + " IDs.");
        }
        Set<UUID> uniqueRequested = new HashSet<>(requestedIds);
        if (uniqueRequested.size() != requestedIds.size() || !uniqueRequested.equals(new HashSet<>(existingIds))) {
            throw new InvalidOperationException("Reorder list contains missing or duplicate " + label + " IDs.");
        }
    }
}
