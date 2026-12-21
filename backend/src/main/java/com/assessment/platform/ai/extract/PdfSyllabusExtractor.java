package com.assessment.platform.ai.extract;

import com.assessment.platform.exception.InvalidOperationException;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDDocumentInformation;
import org.apache.pdfbox.pdmodel.encryption.InvalidPasswordException;
import org.apache.pdfbox.text.PDFTextStripper;
import org.springframework.stereotype.Component;

@Component
public class PdfSyllabusExtractor implements SyllabusDocumentExtractor {

    private static final Set<String> ALLOWED_MIME_TYPES = Set.of(
            "application/pdf",
            "application/x-pdf");

    private final SyllabusDocumentProperties properties;

    public PdfSyllabusExtractor(SyllabusDocumentProperties properties) {
        this.properties = properties;
    }

    @Override
    public boolean supports(SyllabusDocumentInput input) {
        return input != null && "PDF".equalsIgnoreCase(input.formatCategory());
    }

    @Override
    public ExtractedSyllabusDocument extract(SyllabusDocumentInput input) {
        String sanitizedFilename = SyllabusUploadSecuritySupport.sanitizeFilename(
                input.originalFilename(), "syllabus.pdf");
        String ext = SyllabusUploadSecuritySupport.extractLowerExtension(sanitizedFilename);
        if (!"pdf".equals(ext)) {
            throw new InvalidOperationException("Unsupported PDF file extension. Only .pdf is allowed.");
        }
        String mime = SyllabusUploadSecuritySupport.normalizeMime(input.contentType());
        if (!ALLOWED_MIME_TYPES.contains(mime)) {
            throw new InvalidOperationException("Invalid PDF MIME type. Expected application/pdf.");
        }
        Path file = input.filePath();
        if (file == null || !Files.isRegularFile(file)) {
            throw new InvalidOperationException("PDF file is missing or unreadable.");
        }
        try {
            long size = Files.size(file);
            if (size <= 0L || size > properties.getMaxPdfBytes()) {
                throw new InvalidOperationException(
                        "PDF '" + sanitizedFilename + "' exceeds maximum permitted file size of "
                                + (properties.getMaxPdfBytes() / (1024 * 1024)) + " MB.");
            }
        } catch (IOException ex) {
            throw new InvalidOperationException("Unable to inspect uploaded PDF file size.");
        }
        if (!SyllabusUploadSecuritySupport.hasPdfSignature(file)) {
            throw new InvalidOperationException("Invalid PDF signature; file is not a valid PDF document.");
        }

        String sha256 = SyllabusUploadSecuritySupport.computeSha256Hex(file);
        long deadlineNanos = System.nanoTime() + Math.max(1000L, properties.getParserTimeoutMs()) * 1_000_000L;

        try (PDDocument document = Loader.loadPDF(file.toFile())) {
            if (document.isEncrypted()) {
                throw new InvalidOperationException("Encrypted or password-protected PDF files are not supported.");
            }
            int pageCount = document.getNumberOfPages();
            if (pageCount < 1) {
                throw new InvalidOperationException("Uploaded PDF contains no pages.");
            }
            if (pageCount > properties.getMaxPdfPages()) {
                throw new InvalidOperationException(
                        "PDF '" + sanitizedFilename + "' page count (" + pageCount + ") exceeds maximum allowed "
                                + properties.getMaxPdfPages() + " pages.");
            }

            PDDocumentInformation info = document.getDocumentInformation();
            String docTitle = resolveDocumentTitle(input.explicitTitle(), info, sanitizedFilename);
            Map<String, String> metadata = new LinkedHashMap<>();
            metadata.put("format", "PDF");
            metadata.put("pageCount", String.valueOf(pageCount));
            if (info != null && info.getTitle() != null && !info.getTitle().isBlank()) {
                metadata.put("pdfTitle", truncate(SyllabusUploadSecuritySupport.normalizeText(info.getTitle()), 200));
            }
            if (info != null && info.getAuthor() != null && !info.getAuthor().isBlank()) {
                metadata.put("pdfAuthor", truncate(SyllabusUploadSecuritySupport.normalizeText(info.getAuthor()), 120));
            }
            if (info != null && info.getSubject() != null && !info.getSubject().isBlank()) {
                metadata.put("pdfSubject", truncate(SyllabusUploadSecuritySupport.normalizeText(info.getSubject()), 200));
            }

            PDFTextStripper stripper = new PDFTextStripper();
            stripper.setSortByPosition(true);
            StringBuilder combined = new StringBuilder();
            List<String> boundaries = new ArrayList<>();
            List<String> warnings = new ArrayList<>();
            int nonEmptyPages = 0;

            for (int page = 1; page <= pageCount; page++) {
                if (System.nanoTime() > deadlineNanos) {
                    throw new InvalidOperationException("PDF parsing exceeded the permitted time limit.");
                }
                stripper.setStartPage(page);
                stripper.setEndPage(page);
                String rawPageText = stripper.getText(document);
                String normalizedPage = SyllabusUploadSecuritySupport.normalizeText(rawPageText);
                if (normalizedPage.isBlank()) {
                    warnings.add("Page " + page + " has no extractable text (OCR is not implemented).");
                    continue;
                }
                nonEmptyPages++;
                String pageBlock = "Page " + page + ":\n" + normalizedPage;
                boundaries.add("Page " + page);
                if (!combined.isEmpty()) {
                    combined.append("\n\n");
                }
                combined.append(pageBlock);
                if (combined.length() > properties.getMaxExtractedChars()) {
                    throw new InvalidOperationException(
                            "Extracted PDF text for '" + sanitizedFilename
                                    + "' exceeds maximum permitted length of "
                                    + properties.getMaxExtractedChars() + " characters.");
                }
            }

            if (nonEmptyPages == 0 || combined.isEmpty()) {
                throw new InvalidOperationException(
                        "No extractable text found in PDF. Scanned or image-only PDFs require OCR, which is not supported.");
            }

            metadata.put("charCount", String.valueOf(combined.length()));
            return new ExtractedSyllabusDocument(
                    "PDF_UPLOAD",
                    sanitizedFilename,
                    docTitle,
                    combined.toString(),
                    boundaries,
                    pageCount,
                    sha256,
                    metadata,
                    warnings);
        } catch (InvalidPasswordException ex) {
            throw new InvalidOperationException("Encrypted or password-protected PDF files are not supported.");
        } catch (InvalidOperationException ex) {
            throw ex;
        } catch (IOException ex) {
            throw new InvalidOperationException("Malformed or corrupted PDF document.");
        }
    }

    private static String resolveDocumentTitle(
            String explicitTitle,
            PDDocumentInformation info,
            String sanitizedFilename) {
        if (explicitTitle != null && !explicitTitle.isBlank()) {
            return truncate(SyllabusUploadSecuritySupport.normalizeText(explicitTitle), 255);
        }
        if (info != null && info.getTitle() != null && !info.getTitle().isBlank()) {
            return truncate(SyllabusUploadSecuritySupport.normalizeText(info.getTitle()), 255);
        }
        return truncate(sanitizedFilename, 255);
    }

    private static String truncate(String s, int max) {
        return s.length() <= max ? s : s.substring(0, max);
    }
}
