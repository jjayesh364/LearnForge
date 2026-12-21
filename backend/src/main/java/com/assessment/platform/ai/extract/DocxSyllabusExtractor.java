package com.assessment.platform.ai.extract;

import com.assessment.platform.exception.InvalidOperationException;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipException;
import java.util.zip.ZipInputStream;
import org.apache.poi.openxml4j.util.ZipSecureFile;
import org.apache.poi.xwpf.usermodel.IBodyElement;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.apache.poi.xwpf.usermodel.XWPFParagraph;
import org.apache.poi.xwpf.usermodel.XWPFTable;
import org.apache.poi.xwpf.usermodel.XWPFTableCell;
import org.apache.poi.xwpf.usermodel.XWPFTableRow;
import org.springframework.stereotype.Component;

@Component
public class DocxSyllabusExtractor implements SyllabusDocumentExtractor {

    private static final String MIME_DOCX =
            "application/vnd.openxmlformats-officedocument.wordprocessingml.document";
    private static final Set<String> ALLOWED_MIME_TYPES = Set.of(
            MIME_DOCX,
            "application/octet-stream");

    private final SyllabusDocumentProperties properties;

    public DocxSyllabusExtractor(SyllabusDocumentProperties properties) {
        this.properties = properties;
        ZipSecureFile.setMinInflateRatio(properties.getPptxMinInflateRatio());
        ZipSecureFile.setMaxEntrySize(properties.getPptxMaxEntryUncompressedBytes());
        ZipSecureFile.setMaxFileCount(properties.getPptxMaxZipEntries());
    }

    @Override
    public boolean supports(SyllabusDocumentInput input) {
        return input != null && "DOCX".equalsIgnoreCase(input.formatCategory());
    }

    @Override
    public ExtractedSyllabusDocument extract(SyllabusDocumentInput input) {
        String sanitizedFilename = SyllabusUploadSecuritySupport.sanitizeFilename(
                input.originalFilename(), "syllabus.docx");
        String ext = SyllabusUploadSecuritySupport.extractLowerExtension(sanitizedFilename);
        if (!"docx".equals(ext)) {
            throw new InvalidOperationException("Unsupported Word document extension. Only .docx is allowed.");
        }
        String mime = SyllabusUploadSecuritySupport.normalizeMime(input.contentType());
        if (!ALLOWED_MIME_TYPES.contains(mime)) {
            throw new InvalidOperationException(
                    "Invalid Word document MIME type. Expected .docx WordprocessingML document.");
        }

        Path file = input.filePath();
        if (file == null || !Files.isRegularFile(file)) {
            throw new InvalidOperationException("DOCX file is missing or unreadable.");
        }
        try {
            long size = Files.size(file);
            if (size <= 0L || size > properties.getMaxDocxBytes()) {
                throw new InvalidOperationException(
                        "DOCX '" + sanitizedFilename + "' exceeds maximum permitted file size of "
                                + (properties.getMaxDocxBytes() / (1024 * 1024)) + " MB.");
            }
        } catch (IOException ex) {
            throw new InvalidOperationException("Unable to inspect uploaded DOCX file size.");
        }

        if (!SyllabusUploadSecuritySupport.hasZipSignature(file)) {
            throw new InvalidOperationException("Invalid DOCX signature; file is not a valid OpenXML archive.");
        }

        String sha256 = SyllabusUploadSecuritySupport.computeSha256Hex(file);
        long deadlineNanos = System.nanoTime() + Math.max(1000L, properties.getParserTimeoutMs()) * 1_000_000L;
        validateDocxZipStructure(file, deadlineNanos);

        try (InputStream is = Files.newInputStream(file);
             XWPFDocument doc = new XWPFDocument(is)) {
            StringBuilder fullText = new StringBuilder();
            List<String> unitBoundaries = new ArrayList<>();
            int sectionNumber = 1;
            int paragraphCount = 0;

            for (IBodyElement element : doc.getBodyElements()) {
                if (System.nanoTime() > deadlineNanos) {
                    throw new InvalidOperationException("DOCX parsing exceeded the permitted time limit.");
                }
                if (element instanceof XWPFParagraph p) {
                    String text = SyllabusUploadSecuritySupport.normalizeText(p.getText());
                    if (!text.isBlank()) {
                        paragraphCount++;
                        String style = p.getStyle() == null ? "" : p.getStyle().toLowerCase();
                        boolean isHeading = style.contains("heading") || style.contains("title")
                                || text.matches("^(?i)(unit|module|chapter|week)\\s+[0-9ivx]+.*");
                        if (isHeading && unitBoundaries.size() < 40) {
                            String prefix = "Section " + sectionNumber++ + ": ";
                            unitBoundaries.add(truncate(text, 80));
                            fullText.append('\n').append(prefix).append(text).append('\n');
                        } else {
                            fullText.append(text).append('\n');
                        }
                    }
                } else if (element instanceof XWPFTable table) {
                    for (XWPFTableRow row : table.getRows()) {
                        List<String> cells = new ArrayList<>();
                        for (XWPFTableCell cell : row.getTableCells()) {
                            String ct = SyllabusUploadSecuritySupport.normalizeText(cell.getText());
                            if (!ct.isBlank()) {
                                cells.add(ct.replace('\n', ' '));
                            }
                        }
                        if (!cells.isEmpty()) {
                            fullText.append(String.join(" | ", cells)).append('\n');
                        }
                    }
                }
                int earlyCap = Math.max(1, properties.getMaxExtractedChars());
                if (fullText.length() > (long) earlyCap * 4L) {
                    throw new InvalidOperationException(
                            "Extracted DOCX text for '" + sanitizedFilename
                                    + "' exceeds maximum permitted length of " + earlyCap + " characters.");
                }
            }

            String normalized = SyllabusUploadSecuritySupport.normalizeText(fullText.toString());
            if (normalized.isBlank()) {
                throw new InvalidOperationException(
                        "Uploaded DOCX document '" + sanitizedFilename + "' contains no readable text content.");
            }
            List<String> warnings = new ArrayList<>();
            int maxChars = Math.max(1, properties.getMaxExtractedChars());
            if (normalized.length() > maxChars) {
                throw new InvalidOperationException(
                        "Extracted DOCX text for '" + sanitizedFilename
                                + "' exceeds maximum permitted length of " + maxChars + " characters.");
            }
            if (unitBoundaries.isEmpty()) {
                unitBoundaries.add("Document (" + paragraphCount + " paragraphs)");
            }

            String resolvedTitle = input.explicitTitle() != null && !input.explicitTitle().isBlank()
                    ? SyllabusUploadSecuritySupport.normalizeText(input.explicitTitle())
                    : sanitizedFilename;

            Map<String, String> meta = new LinkedHashMap<>();
            meta.put("format", "DOCX");
            meta.put("paragraphCount", String.valueOf(paragraphCount));
            meta.put("sectionCount", String.valueOf(unitBoundaries.size()));

            return new ExtractedSyllabusDocument(
                    "DOCX_UPLOAD",
                    sanitizedFilename,
                    truncate(resolvedTitle, 255),
                    normalized,
                    unitBoundaries,
                    unitBoundaries.size(),
                    sha256,
                    meta,
                    warnings);
        } catch (InvalidOperationException ex) {
            throw ex;
        } catch (Exception ex) {
            throw new InvalidOperationException("Corrupted or unsupported DOCX document.");
        }
    }

    private void validateDocxZipStructure(Path file, long deadlineNanos) {
        int entries = 0;
        long totalUncompressed = 0L;
        boolean hasContentTypes = false;
        boolean hasDocumentXml = false;
        byte[] buffer = new byte[8192];

        try (ZipInputStream zis = new ZipInputStream(Files.newInputStream(file))) {
            ZipEntry entry;
            while ((entry = zis.getNextEntry()) != null) {
                if (System.nanoTime() > deadlineNanos) {
                    throw new InvalidOperationException("DOCX validation exceeded the permitted time limit.");
                }
                entries++;
                if (entries > properties.getPptxMaxZipEntries()) {
                    throw new InvalidOperationException("DOCX archive exceeds maximum permitted ZIP entry count.");
                }
                String name = entry.getName();
                if (name == null || name.contains("..") || name.startsWith("/") || name.startsWith("\\")) {
                    throw new InvalidOperationException("DOCX archive contains unsafe entry path.");
                }
                if ("[Content_Types].xml".equals(name)) {
                    hasContentTypes = true;
                }
                if ("word/document.xml".equals(name)) {
                    hasDocumentXml = true;
                }
                long entryUncompressed = 0L;
                int read;
                while ((read = zis.read(buffer)) != -1) {
                    entryUncompressed += read;
                    totalUncompressed += read;
                    if (entryUncompressed > properties.getPptxMaxEntryUncompressedBytes()
                            || totalUncompressed > properties.getPptxMaxTotalUncompressedBytes()) {
                        throw new InvalidOperationException(
                                "DOCX uncompressed archive size exceeds safety limits (ZIP bomb guard).");
                    }
                    long compressedSize = entry.getCompressedSize();
                    if (compressedSize > 0 && entryUncompressed > 4096) {
                        double ratio = (double) compressedSize / (double) entryUncompressed;
                        if (ratio < properties.getPptxMinInflateRatio()) {
                            throw new InvalidOperationException(
                                    "DOCX archive compression ratio violates ZIP bomb safety policy.");
                        }
                    }
                }
                zis.closeEntry();
            }
        } catch (InvalidOperationException ex) {
            throw ex;
        } catch (ZipException ex) {
            throw new InvalidOperationException("Malformed DOCX ZIP archive structure.");
        } catch (IOException ex) {
            throw new InvalidOperationException("Corrupted DOCX document.");
        }

        if (!hasContentTypes || !hasDocumentXml) {
            throw new InvalidOperationException(
                    "Invalid DOCX archive: missing required OpenXML document entries.");
        }
    }

    private static String truncate(String s, int max) {
        if (s == null) return null;
        return s.length() <= max ? s : s.substring(0, max);
    }
}
