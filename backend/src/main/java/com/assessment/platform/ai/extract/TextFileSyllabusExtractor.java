package com.assessment.platform.ai.extract;

import com.assessment.platform.exception.InvalidOperationException;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.stereotype.Component;

@Component
public class TextFileSyllabusExtractor implements SyllabusDocumentExtractor {

    private static final Set<String> ALLOWED_MIME_TYPES = Set.of(
            "text/plain",
            "text/markdown",
            "application/octet-stream");

    private final SyllabusDocumentProperties properties;

    public TextFileSyllabusExtractor(SyllabusDocumentProperties properties) {
        this.properties = properties;
    }

    @Override
    public boolean supports(SyllabusDocumentInput input) {
        return input != null && "TXT_FILE".equalsIgnoreCase(input.formatCategory());
    }

    @Override
    public ExtractedSyllabusDocument extract(SyllabusDocumentInput input) {
        String sanitizedFilename = SyllabusUploadSecuritySupport.sanitizeFilename(
                input.originalFilename(), "syllabus.txt");
        String ext = SyllabusUploadSecuritySupport.extractLowerExtension(sanitizedFilename);
        if (!"txt".equals(ext)) {
            throw new InvalidOperationException("Unsupported text file extension. Only .txt files are allowed.");
        }
        String mime = SyllabusUploadSecuritySupport.normalizeMime(input.contentType());
        if (!ALLOWED_MIME_TYPES.contains(mime)) {
            throw new InvalidOperationException("Invalid text file MIME type. Expected text/plain.");
        }
        Path file = input.filePath();
        if (file == null || !Files.isRegularFile(file)) {
            throw new InvalidOperationException("Text syllabus file is missing or unreadable.");
        }
        byte[] rawBytes;
        try {
            long size = Files.size(file);
            if (size <= 0L || size > properties.getMaxTextFileBytes()) {
                throw new InvalidOperationException(
                        "Text syllabus '" + sanitizedFilename + "' exceeds maximum permitted file size of "
                                + (properties.getMaxTextFileBytes() / (1024 * 1024)) + " MB.");
            }
            rawBytes = Files.readAllBytes(file);
        } catch (IOException ex) {
            throw new InvalidOperationException("Unable to read uploaded text syllabus file.");
        }

        for (byte b : rawBytes) {
            if (b == 0) {
                throw new InvalidOperationException("Uploaded .txt file appears to contain binary content.");
            }
        }

        String decoded;
        try {
            decoded = StandardCharsets.UTF_8.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(rawBytes))
                    .toString();
        } catch (CharacterCodingException ex) {
            throw new InvalidOperationException("Uploaded .txt syllabus must be valid UTF-8 plain text.");
        }

        String normalized = SyllabusUploadSecuritySupport.normalizeText(decoded);
        if (normalized.isBlank()) {
            throw new InvalidOperationException("Uploaded .txt syllabus file is empty.");
        }

        List<String> warnings = new ArrayList<>();
        int maxChars = Math.max(1, properties.getMaxExtractedChars());
        if (normalized.length() > maxChars) {
            throw new InvalidOperationException(
                    "Extracted text syllabus '" + sanitizedFilename
                            + "' exceeds maximum permitted length of " + maxChars + " characters.");
        }

        String sha256 = SyllabusUploadSecuritySupport.sha256Hex(normalized);
        String resolvedTitle = input.explicitTitle() != null && !input.explicitTitle().isBlank()
                ? SyllabusUploadSecuritySupport.normalizeText(input.explicitTitle())
                : sanitizedFilename;

        Map<String, String> meta = new LinkedHashMap<>();
        meta.put("format", "TXT");
        meta.put("charCount", String.valueOf(normalized.length()));

        return new ExtractedSyllabusDocument(
                "TXT_UPLOAD",
                sanitizedFilename,
                resolvedTitle.length() <= 255 ? resolvedTitle : resolvedTitle.substring(0, 255),
                normalized,
                List.of("Text Syllabus"),
                1,
                sha256,
                meta,
                warnings);
    }
}
