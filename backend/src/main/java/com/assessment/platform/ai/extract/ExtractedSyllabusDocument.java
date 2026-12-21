package com.assessment.platform.ai.extract;

import java.util.List;
import java.util.Map;

/**
 * Common normalized output produced by any {@link SyllabusDocumentExtractor}.
 */
public record ExtractedSyllabusDocument(
        String sourceType,
        String sanitizedFilename,
        String documentTitle,
        String extractedText,
        List<String> unitBoundaries,
        int unitCount,
        String sha256Hex,
        Map<String, String> extractionMetadata,
        List<String> warnings) {
}
