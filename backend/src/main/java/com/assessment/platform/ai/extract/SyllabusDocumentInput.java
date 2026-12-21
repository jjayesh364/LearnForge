package com.assessment.platform.ai.extract;

import java.nio.file.Path;

public record SyllabusDocumentInput(
        String formatCategory,
        String originalFilename,
        String contentType,
        Path filePath,
        String plainText,
        String explicitTitle) {
}
