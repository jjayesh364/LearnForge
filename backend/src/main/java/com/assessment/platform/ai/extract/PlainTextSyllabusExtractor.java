package com.assessment.platform.ai.extract;

import com.assessment.platform.exception.InvalidOperationException;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;

@Component
public class PlainTextSyllabusExtractor implements SyllabusDocumentExtractor {

    private final SyllabusDocumentProperties properties;

    public PlainTextSyllabusExtractor(SyllabusDocumentProperties properties) {
        this.properties = properties;
    }

    @Override
    public boolean supports(SyllabusDocumentInput input) {
        return input != null && "TEXT".equalsIgnoreCase(input.formatCategory());
    }

    @Override
    public ExtractedSyllabusDocument extract(SyllabusDocumentInput input) {
        String normalized = SyllabusUploadSecuritySupport.normalizeText(input.plainText());
        if (normalized.isBlank()) {
            throw new InvalidOperationException("Syllabus sourceText must not be blank.");
        }
        if (normalized.length() > properties.getMaxExtractedChars()) {
            throw new InvalidOperationException(
                    "Syllabus text exceeds maximum length of " + properties.getMaxExtractedChars() + " characters.");
        }
        String title = input.explicitTitle() != null && !input.explicitTitle().isBlank()
                ? SyllabusUploadSecuritySupport.normalizeText(input.explicitTitle())
                : null;
        return new ExtractedSyllabusDocument(
                "SYLLABUS_TEXT",
                "pasted-syllabus.txt",
                title,
                normalized,
                List.of("Text Input"),
                1,
                SyllabusUploadSecuritySupport.sha256Hex(normalized),
                Map.of("format", "TEXT", "charCount", String.valueOf(normalized.length())),
                List.of());
    }
}
