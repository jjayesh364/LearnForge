package com.assessment.platform.ai.extract;

import com.assessment.platform.exception.InvalidOperationException;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

@Service
public class SyllabusDocumentExtractionService {

    private final List<SyllabusDocumentExtractor> extractors;
    private final SyllabusDocumentProperties properties;

    public SyllabusDocumentExtractionService(
            List<SyllabusDocumentExtractor> extractors,
            SyllabusDocumentProperties properties) {
        this.extractors = extractors;
        this.properties = properties;
    }

    public ExtractedSyllabusDocument extractPdfUpload(MultipartFile file, String explicitTitle) {
        Path tempFile = SyllabusUploadSecuritySupport.writeMultipartToTempFile(
                file, ".pdf", properties.getMaxPdfBytes());
        try {
            return extract(new SyllabusDocumentInput(
                    "PDF",
                    file.getOriginalFilename(),
                    file.getContentType(),
                    tempFile,
                    null,
                    explicitTitle));
        } finally {
            SyllabusUploadSecuritySupport.deleteQuietly(tempFile);
        }
    }

    public ExtractedSyllabusDocument extractPresentationUpload(MultipartFile file, String explicitTitle) {
        String sanitized = SyllabusUploadSecuritySupport.sanitizeFilename(
                file != null ? file.getOriginalFilename() : null, "syllabus.pptx");
        String ext = SyllabusUploadSecuritySupport.extractLowerExtension(sanitized);
        String suffix = "ppt".equals(ext) ? ".ppt" : ".pptx";
        Path tempFile = SyllabusUploadSecuritySupport.writeMultipartToTempFile(
                file, suffix, properties.getMaxPresentationBytes());
        try {
            return extract(new SyllabusDocumentInput(
                    "PRESENTATION",
                    file != null ? file.getOriginalFilename() : null,
                    file != null ? file.getContentType() : null,
                    tempFile,
                    null,
                    explicitTitle));
        } finally {
            SyllabusUploadSecuritySupport.deleteQuietly(tempFile);
        }
    }

    public ExtractedSyllabusDocument extractPlainText(String explicitTitle, String plainText) {
        return extract(new SyllabusDocumentInput(
                "TEXT",
                "pasted-syllabus.txt",
                "text/plain",
                null,
                plainText,
                explicitTitle));
    }

    public ExtractedSyllabusDocument extractDocxUpload(MultipartFile file, String explicitTitle) {
        Path tempFile = SyllabusUploadSecuritySupport.writeMultipartToTempFile(
                file, ".docx", properties.getMaxDocxBytes());
        try {
            return extract(new SyllabusDocumentInput(
                    "DOCX",
                    file != null ? file.getOriginalFilename() : null,
                    file != null ? file.getContentType() : null,
                    tempFile,
                    null,
                    explicitTitle));
        } finally {
            SyllabusUploadSecuritySupport.deleteQuietly(tempFile);
        }
    }

    public ExtractedSyllabusDocument extractTextFileUpload(MultipartFile file, String explicitTitle) {
        Path tempFile = SyllabusUploadSecuritySupport.writeMultipartToTempFile(
                file, ".txt", properties.getMaxTextFileBytes());
        try {
            return extract(new SyllabusDocumentInput(
                    "TXT_FILE",
                    file != null ? file.getOriginalFilename() : null,
                    file != null ? file.getContentType() : null,
                    tempFile,
                    null,
                    explicitTitle));
        } finally {
            SyllabusUploadSecuritySupport.deleteQuietly(tempFile);
        }
    }

    public ExtractedSyllabusDocument extractSyllabusUpload(MultipartFile file, String explicitTitle) {
        if (file == null || file.isEmpty()) {
            throw new InvalidOperationException("Please upload a non-empty syllabus document (.pdf, .docx, or .txt).");
        }
        String sanitized = SyllabusUploadSecuritySupport.sanitizeFilename(file.getOriginalFilename(), "");
        String ext = SyllabusUploadSecuritySupport.extractLowerExtension(sanitized).toLowerCase(Locale.ROOT);
        return switch (ext) {
            case "pdf" -> extractPdfUpload(file, explicitTitle);
            case "docx" -> extractDocxUpload(file, explicitTitle);
            case "txt" -> extractTextFileUpload(file, explicitTitle);
            default -> throw new InvalidOperationException(
                    "Unsupported syllabus file type '." + ext + "'. Supported syllabus formats: .pdf, .docx, and .txt.");
        };
    }

    public ExtractedSyllabusDocument extractStudyMaterialUpload(MultipartFile file, String explicitTitle) {
        if (file == null || file.isEmpty()) {
            throw new InvalidOperationException("Uploaded study material file must not be empty.");
        }
        String sanitized = SyllabusUploadSecuritySupport.sanitizeFilename(file.getOriginalFilename(), "");
        String ext = SyllabusUploadSecuritySupport.extractLowerExtension(sanitized).toLowerCase(Locale.ROOT);
        return switch (ext) {
            case "pdf" -> extractPdfUpload(file, explicitTitle);
            case "ppt", "pptx" -> extractPresentationUpload(file, explicitTitle);
            default -> throw new InvalidOperationException(
                    "Unsupported study material file type '." + ext + "'. Supported formats: .pdf, .ppt, and .pptx.");
        };
    }

    public ExtractedSyllabusDocument extract(SyllabusDocumentInput input) {
        for (SyllabusDocumentExtractor extractor : extractors) {
            if (extractor.supports(input)) {
                return extractor.extract(input);
            }
        }
        throw new InvalidOperationException("No syllabus document extractor available for requested format.");
    }
}
