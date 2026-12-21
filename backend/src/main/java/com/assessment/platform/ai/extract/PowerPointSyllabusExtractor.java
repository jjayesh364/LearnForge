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
import org.apache.poi.hpsf.SummaryInformation;
import org.apache.poi.hslf.usermodel.HSLFGroupShape;
import org.apache.poi.hslf.usermodel.HSLFNotes;
import org.apache.poi.hslf.usermodel.HSLFPictureShape;
import org.apache.poi.hslf.usermodel.HSLFShape;
import org.apache.poi.hslf.usermodel.HSLFSlide;
import org.apache.poi.hslf.usermodel.HSLFSlideShow;
import org.apache.poi.hslf.usermodel.HSLFTable;
import org.apache.poi.hslf.usermodel.HSLFTableCell;
import org.apache.poi.hslf.usermodel.HSLFTextParagraph;
import org.apache.poi.hslf.usermodel.HSLFTextShape;
import org.apache.poi.openxml4j.util.ZipSecureFile;
import org.apache.poi.poifs.filesystem.POIFSFileSystem;
import org.apache.poi.xslf.usermodel.XMLSlideShow;
import org.apache.poi.xslf.usermodel.XSLFGroupShape;
import org.apache.poi.xslf.usermodel.XSLFNotes;
import org.apache.poi.xslf.usermodel.XSLFPictureShape;
import org.apache.poi.xslf.usermodel.XSLFShape;
import org.apache.poi.xslf.usermodel.XSLFSlide;
import org.apache.poi.xslf.usermodel.XSLFTable;
import org.apache.poi.xslf.usermodel.XSLFTableCell;
import org.apache.poi.xslf.usermodel.XSLFTableRow;
import org.apache.poi.xslf.usermodel.XSLFTextParagraph;
import org.apache.poi.xslf.usermodel.XSLFTextShape;
import org.springframework.stereotype.Component;

@Component
public class PowerPointSyllabusExtractor implements SyllabusDocumentExtractor {

    private static final String MIME_PPTX =
            "application/vnd.openxmlformats-officedocument.presentationml.presentation";
    private static final String MIME_PPT = "application/vnd.ms-powerpoint";
    private static final Set<String> ALLOWED_MIME_TYPES = Set.of(MIME_PPTX, MIME_PPT);

    private final SyllabusDocumentProperties properties;

    public PowerPointSyllabusExtractor(SyllabusDocumentProperties properties) {
        this.properties = properties;
        ZipSecureFile.setMinInflateRatio(properties.getPptxMinInflateRatio());
        ZipSecureFile.setMaxEntrySize(properties.getPptxMaxEntryUncompressedBytes());
        ZipSecureFile.setMaxFileCount(properties.getPptxMaxZipEntries());
    }

    @Override
    public boolean supports(SyllabusDocumentInput input) {
        return input != null && "PRESENTATION".equalsIgnoreCase(input.formatCategory());
    }

    @Override
    public ExtractedSyllabusDocument extract(SyllabusDocumentInput input) {
        String sanitizedFilename = SyllabusUploadSecuritySupport.sanitizeFilename(
                input.originalFilename(), "syllabus-presentation.pptx");
        String ext = SyllabusUploadSecuritySupport.extractLowerExtension(sanitizedFilename);
        if (!"pptx".equals(ext) && !"ppt".equals(ext)) {
            throw new InvalidOperationException(
                    "Unsupported presentation extension. Only .pptx and .ppt files are allowed.");
        }
        String mime = SyllabusUploadSecuritySupport.normalizeMime(input.contentType());
        if (!ALLOWED_MIME_TYPES.contains(mime)) {
            throw new InvalidOperationException(
                    "Invalid presentation MIME type. Expected .pptx or .ppt presentation MIME type.");
        }
        if ("pptx".equals(ext) && MIME_PPT.equals(mime)) {
            throw new InvalidOperationException("Presentation MIME type does not match .pptx extension.");
        }
        if ("ppt".equals(ext) && MIME_PPTX.equals(mime)) {
            throw new InvalidOperationException("Presentation MIME type does not match .ppt extension.");
        }

        Path file = input.filePath();
        if (file == null || !Files.isRegularFile(file)) {
            throw new InvalidOperationException("Presentation file is missing or unreadable.");
        }
        try {
            long size = Files.size(file);
            if (size <= 0L || size > properties.getMaxPresentationBytes()) {
                throw new InvalidOperationException(
                        "Presentation '" + sanitizedFilename + "' exceeds maximum permitted file size of "
                                + (properties.getMaxPresentationBytes() / (1024 * 1024)) + " MB.");
            }
        } catch (IOException ex) {
            throw new InvalidOperationException("Unable to inspect uploaded presentation file size.");
        }

        String sha256 = SyllabusUploadSecuritySupport.computeSha256Hex(file);
        long deadlineNanos = System.nanoTime() + Math.max(1000L, properties.getParserTimeoutMs()) * 1_000_000L;

        if ("pptx".equals(ext)) {
            if (!SyllabusUploadSecuritySupport.hasZipSignature(file)) {
                throw new InvalidOperationException("Invalid PPTX signature; file is not a valid OpenXML ZIP archive.");
            }
            validatePptxZipStructure(file, deadlineNanos);
            return extractPptx(file, sanitizedFilename, input.explicitTitle(), sha256, deadlineNanos);
        }

        if (!SyllabusUploadSecuritySupport.hasOle2Signature(file)) {
            throw new InvalidOperationException("Invalid legacy PPT signature; file is not a valid OLE2 container.");
        }
        return extractPpt(file, sanitizedFilename, input.explicitTitle(), sha256, deadlineNanos);
    }

    private void validatePptxZipStructure(Path file, long deadlineNanos) {
        int entries = 0;
        long totalUncompressed = 0L;
        boolean hasContentTypes = false;
        boolean hasPresentationXml = false;
        byte[] buffer = new byte[8192];

        try (ZipInputStream zis = new ZipInputStream(Files.newInputStream(file))) {
            ZipEntry entry;
            while ((entry = zis.getNextEntry()) != null) {
                if (System.nanoTime() > deadlineNanos) {
                    throw new InvalidOperationException("PPTX validation exceeded the permitted time limit.");
                }
                entries++;
                if (entries > properties.getPptxMaxZipEntries()) {
                    throw new InvalidOperationException("PPTX archive exceeds maximum permitted ZIP entry count.");
                }
                String name = entry.getName();
                if (name == null || name.contains("..") || name.startsWith("/") || name.startsWith("\\")) {
                    throw new InvalidOperationException("PPTX archive contains unsafe entry path: " + name);
                }
                if ("[Content_Types].xml".equals(name)) {
                    hasContentTypes = true;
                }
                if ("ppt/presentation.xml".equals(name)) {
                    hasPresentationXml = true;
                }

                long entryUncompressed = 0L;
                int read;
                while ((read = zis.read(buffer)) != -1) {
                    entryUncompressed += read;
                    totalUncompressed += read;
                    if (entryUncompressed > properties.getPptxMaxEntryUncompressedBytes()
                            || totalUncompressed > properties.getPptxMaxTotalUncompressedBytes()) {
                        throw new InvalidOperationException(
                                "PPTX uncompressed archive size exceeds safety limits (ZIP bomb guard).");
                    }
                    long compressedSize = entry.getCompressedSize();
                    if (compressedSize > 0 && entryUncompressed > 4096) {
                        double ratio = (double) compressedSize / (double) entryUncompressed;
                        if (ratio < properties.getPptxMinInflateRatio()) {
                            throw new InvalidOperationException(
                                    "PPTX archive compression ratio violates ZIP bomb safety policy.");
                        }
                    }
                }
                zis.closeEntry();
            }
        } catch (InvalidOperationException ex) {
            throw ex;
        } catch (ZipException ex) {
            throw new InvalidOperationException("Malformed PPTX ZIP archive structure.");
        } catch (IOException ex) {
            throw new InvalidOperationException("Corrupted PPTX presentation file.");
        }

        if (!hasContentTypes || !hasPresentationXml) {
            throw new InvalidOperationException(
                    "Invalid PPTX structure; missing required OpenXML presentation parts.");
        }
    }

    private ExtractedSyllabusDocument extractPptx(
            Path file,
            String sanitizedFilename,
            String explicitTitle,
            String sha256,
            long deadlineNanos) {
        try (InputStream in = Files.newInputStream(file); XMLSlideShow ppt = new XMLSlideShow(in)) {
            List<XSLFSlide> slides = ppt.getSlides();
            if (slides == null || slides.isEmpty()) {
                throw new InvalidOperationException("Presentation contains no slides.");
            }
            if (slides.size() > properties.getMaxPresentationSlides()) {
                throw new InvalidOperationException(
                        "Presentation '" + sanitizedFilename + "' slide count (" + slides.size() + ") exceeds maximum allowed "
                                + properties.getMaxPresentationSlides() + " slides per presentation.");
            }

            String coreTitle = null;
            if (ppt.getProperties() != null && ppt.getProperties().getCoreProperties() != null) {
                coreTitle = ppt.getProperties().getCoreProperties().getTitle();
            }
            String docTitle = resolveTitle(explicitTitle, coreTitle, sanitizedFilename);

            Map<String, String> metadata = new LinkedHashMap<>();
            metadata.put("format", "PPTX");
            metadata.put("slideCount", String.valueOf(slides.size()));
            if (coreTitle != null && !coreTitle.isBlank()) {
                metadata.put("presentationTitle", truncate(SyllabusUploadSecuritySupport.normalizeText(coreTitle), 200));
            }

            StringBuilder combined = new StringBuilder();
            List<String> boundaries = new ArrayList<>();
            List<String> warnings = new ArrayList<>();
            int slidesWithText = 0;

            for (int i = 0; i < slides.size(); i++) {
                if (System.nanoTime() > deadlineNanos) {
                    throw new InvalidOperationException("PPTX extraction exceeded the permitted time limit.");
                }
                XSLFSlide slide = slides.get(i);
                int slideNumber = i + 1;
                String rawTitle = slide.getTitle();
                String slideTitle = rawTitle == null ? "" : SyllabusUploadSecuritySupport.normalizeText(rawTitle);

                List<String> bodyLines = new ArrayList<>();
                List<String> tableBlocks = new ArrayList<>();
                boolean[] hasImages = {false};

                collectXslfShapes(slide.getShapes(), slideTitle, bodyLines, tableBlocks, hasImages);

                String notesText = extractXslfNotes(slide.getNotes());
                boolean hasText = !slideTitle.isBlank() || !bodyLines.isEmpty() || !tableBlocks.isEmpty() || !notesText.isBlank();

                if (!hasText) {
                    if (hasImages[0]) {
                        warnings.add("Slide " + slideNumber
                                + " contains image content without extractable text; image understanding/OCR is not implemented.");
                    } else {
                        warnings.add("Slide " + slideNumber + " has no extractable text content.");
                    }
                    continue;
                }

                slidesWithText++;
                if (hasImages[0]) {
                    warnings.add("Slide " + slideNumber
                            + " includes image shapes; embedded visual diagrams are not parsed without OCR.");
                }
                String block = formatSlideBlock(slideNumber, slideTitle, bodyLines, tableBlocks, notesText);
                boundaries.add(slideTitle.isBlank() ? "Slide " + slideNumber : "Slide " + slideNumber + ": " + slideTitle);
                appendBoundedSlide(combined, block, sanitizedFilename);
            }

            if (slidesWithText == 0 || combined.isEmpty()) {
                throw new InvalidOperationException(
                        "No extractable text found in presentation. Image-only slides require OCR/image understanding, which is not supported.");
            }
            metadata.put("charCount", String.valueOf(combined.length()));
            return new ExtractedSyllabusDocument(
                    "PPTX_UPLOAD",
                    sanitizedFilename,
                    docTitle,
                    combined.toString(),
                    boundaries,
                    slides.size(),
                    sha256,
                    metadata,
                    warnings);
        } catch (InvalidOperationException ex) {
            throw ex;
        } catch (Exception ex) {
            throw new InvalidOperationException("Corrupted or unsupported PPTX presentation.");
        }
    }

    private ExtractedSyllabusDocument extractPpt(
            Path file,
            String sanitizedFilename,
            String explicitTitle,
            String sha256,
            long deadlineNanos) {
        try (POIFSFileSystem fs = new POIFSFileSystem(file.toFile(), true)) {
            if (!fs.getRoot().hasEntry("PowerPoint Document")) {
                throw new InvalidOperationException(
                        "Invalid OLE2 structure; file does not contain a PowerPoint Document stream.");
            }
            try (HSLFSlideShow ppt = new HSLFSlideShow(fs)) {
                List<HSLFSlide> slides = ppt.getSlides();
                if (slides == null || slides.isEmpty()) {
                    throw new InvalidOperationException("Presentation contains no slides.");
                }
                if (slides.size() > properties.getMaxPresentationSlides()) {
                    throw new InvalidOperationException(
                            "Presentation '" + sanitizedFilename + "' slide count (" + slides.size() + ") exceeds maximum allowed "
                                    + properties.getMaxPresentationSlides() + " slides per presentation.");
                }

                SummaryInformation summary = ppt.getSummaryInformation();
                String summaryTitle = summary != null ? summary.getTitle() : null;
                String docTitle = resolveTitle(explicitTitle, summaryTitle, sanitizedFilename);

                Map<String, String> metadata = new LinkedHashMap<>();
                metadata.put("format", "PPT");
                metadata.put("slideCount", String.valueOf(slides.size()));
                if (summaryTitle != null && !summaryTitle.isBlank()) {
                    metadata.put("presentationTitle", truncate(SyllabusUploadSecuritySupport.normalizeText(summaryTitle), 200));
                }

                StringBuilder combined = new StringBuilder();
                List<String> boundaries = new ArrayList<>();
                List<String> warnings = new ArrayList<>();
                int slidesWithText = 0;

                for (int i = 0; i < slides.size(); i++) {
                    if (System.nanoTime() > deadlineNanos) {
                        throw new InvalidOperationException("PPT extraction exceeded the permitted time limit.");
                    }
                    HSLFSlide slide = slides.get(i);
                    int slideNumber = i + 1;
                    String rawTitle = slide.getTitle();
                    String slideTitle = rawTitle == null ? "" : SyllabusUploadSecuritySupport.normalizeText(rawTitle);

                    List<String> bodyLines = new ArrayList<>();
                    List<String> tableBlocks = new ArrayList<>();
                    boolean[] hasImages = {false};

                    collectHslfShapes(slide.getShapes(), slideTitle, bodyLines, tableBlocks, hasImages);

                    String notesText = extractHslfNotes(slide.getNotes());
                    boolean hasText = !slideTitle.isBlank() || !bodyLines.isEmpty() || !tableBlocks.isEmpty() || !notesText.isBlank();

                    if (!hasText) {
                        if (hasImages[0]) {
                            warnings.add("Slide " + slideNumber
                                    + " contains image content without extractable text; image understanding/OCR is not implemented.");
                        } else {
                            warnings.add("Slide " + slideNumber + " has no extractable text content.");
                        }
                        continue;
                    }

                    slidesWithText++;
                    if (hasImages[0]) {
                        warnings.add("Slide " + slideNumber
                                + " includes image shapes; embedded visual diagrams are not parsed without OCR.");
                    }
                    String block = formatSlideBlock(slideNumber, slideTitle, bodyLines, tableBlocks, notesText);
                    boundaries.add(slideTitle.isBlank() ? "Slide " + slideNumber : "Slide " + slideNumber + ": " + slideTitle);
                    appendBoundedSlide(combined, block, sanitizedFilename);
                }

                if (slidesWithText == 0 || combined.isEmpty()) {
                    throw new InvalidOperationException(
                            "No extractable text found in presentation. Image-only slides require OCR/image understanding, which is not supported.");
                }
                metadata.put("charCount", String.valueOf(combined.length()));
                return new ExtractedSyllabusDocument(
                        "PPT_UPLOAD",
                        sanitizedFilename,
                        docTitle,
                        combined.toString(),
                        boundaries,
                        slides.size(),
                        sha256,
                        metadata,
                        warnings);
            }
        } catch (InvalidOperationException ex) {
            throw ex;
        } catch (Exception ex) {
            throw new InvalidOperationException("Corrupted or invalid legacy OLE2 PPT presentation.");
        }
    }

    private void appendBoundedSlide(StringBuilder combined, String block, String sanitizedFilename) {
        if (!combined.isEmpty()) {
            combined.append("\n\n");
        }
        combined.append(block);
        int maxPresentationChars = properties.getMaxPresentationExtractedChars();
        if (combined.length() > maxPresentationChars) {
            throw new InvalidOperationException(
                    "Extracted presentation text for '" + sanitizedFilename
                            + "' exceeds maximum permitted length of "
                            + maxPresentationChars + " characters per presentation.");
        }
    }

    private static void collectXslfShapes(
            List<XSLFShape> shapes,
            String slideTitle,
            List<String> bodyLines,
            List<String> tableBlocks,
            boolean[] hasImages) {
        if (shapes == null) {
            return;
        }
        for (XSLFShape shape : shapes) {
            if (shape instanceof XSLFPictureShape) {
                hasImages[0] = true;
            } else if (shape instanceof XSLFTable table) {
                String formatted = formatXslfTable(table);
                if (!formatted.isBlank()) {
                    tableBlocks.add(formatted);
                }
            } else if (shape instanceof XSLFTextShape textShape) {
                for (XSLFTextParagraph p : textShape.getTextParagraphs()) {
                    String txt = SyllabusUploadSecuritySupport.normalizeText(p.getText());
                    if (txt.isBlank() || txt.equals(slideTitle)) {
                        continue;
                    }
                    if (p.isBullet()) {
                        int indent = Math.max(0, Math.min(4, p.getIndentLevel()));
                        bodyLines.add("  ".repeat(indent) + "* " + txt);
                    } else {
                        bodyLines.add(txt);
                    }
                }
            } else if (shape instanceof XSLFGroupShape group) {
                collectXslfShapes(group.getShapes(), slideTitle, bodyLines, tableBlocks, hasImages);
            }
        }
    }

    private static void collectHslfShapes(
            List<HSLFShape> shapes,
            String slideTitle,
            List<String> bodyLines,
            List<String> tableBlocks,
            boolean[] hasImages) {
        if (shapes == null) {
            return;
        }
        for (HSLFShape shape : shapes) {
            if (shape instanceof HSLFPictureShape) {
                hasImages[0] = true;
            } else if (shape instanceof HSLFTable table) {
                String formatted = formatHslfTable(table);
                if (!formatted.isBlank()) {
                    tableBlocks.add(formatted);
                }
            } else if (shape instanceof HSLFTextShape textShape) {
                for (HSLFTextParagraph p : textShape.getTextParagraphs()) {
                    String raw = HSLFTextParagraph.getRawText(List.of(p));
                    String txt = SyllabusUploadSecuritySupport.normalizeText(raw);
                    if (txt.isBlank() || txt.equals(slideTitle)) {
                        continue;
                    }
                    if (p.isBullet()) {
                        int indent = Math.max(0, Math.min(4, p.getIndentLevel()));
                        bodyLines.add("  ".repeat(indent) + "* " + txt);
                    } else {
                        bodyLines.add(txt);
                    }
                }
            } else if (shape instanceof HSLFGroupShape group) {
                collectHslfShapes(group.getShapes(), slideTitle, bodyLines, tableBlocks, hasImages);
            }
        }
    }

    private static String formatXslfTable(XSLFTable table) {
        List<String> rows = new ArrayList<>();
        for (XSLFTableRow row : table.getRows()) {
            List<String> cells = new ArrayList<>();
            for (XSLFTableCell cell : row.getCells()) {
                cells.add(SyllabusUploadSecuritySupport.normalizeText(cell.getText()));
            }
            String line = String.join(" | ", cells).trim();
            if (!line.replace("|", "").isBlank()) {
                rows.add(line);
            }
        }
        return String.join("\n", rows);
    }

    private static String formatHslfTable(HSLFTable table) {
        List<String> rows = new ArrayList<>();
        for (int r = 0; r < table.getNumberOfRows(); r++) {
            List<String> cells = new ArrayList<>();
            for (int c = 0; c < table.getNumberOfColumns(); c++) {
                HSLFTableCell cell = table.getCell(r, c);
                cells.add(cell == null ? "" : SyllabusUploadSecuritySupport.normalizeText(cell.getText()));
            }
            String line = String.join(" | ", cells).trim();
            if (!line.replace("|", "").isBlank()) {
                rows.add(line);
            }
        }
        return String.join("\n", rows);
    }

    private static String extractXslfNotes(XSLFNotes notes) {
        if (notes == null) {
            return "";
        }
        List<String> parts = new ArrayList<>();
        for (XSLFShape shape : notes.getShapes()) {
            if (shape instanceof XSLFTextShape textShape && !textShape.isPlaceholder()) {
                String txt = SyllabusUploadSecuritySupport.normalizeText(textShape.getText());
                if (!txt.isBlank()) {
                    parts.add(txt);
                }
            } else if (shape instanceof XSLFTextShape textShape && textShape.isPlaceholder()) {
                String txt = SyllabusUploadSecuritySupport.normalizeText(textShape.getText());
                if (!txt.isBlank() && !txt.matches("\\d+")) {
                    parts.add(txt);
                }
            }
        }
        return String.join("\n", parts);
    }

    private static String extractHslfNotes(HSLFNotes notes) {
        if (notes == null) {
            return "";
        }
        List<String> parts = new ArrayList<>();
        for (List<HSLFTextParagraph> paras : notes.getTextParagraphs()) {
            String txt = SyllabusUploadSecuritySupport.normalizeText(HSLFTextParagraph.getRawText(paras));
            if (!txt.isBlank() && !txt.matches("\\d+")) {
                parts.add(txt);
            }
        }
        return String.join("\n", parts);
    }

    private static String formatSlideBlock(
            int slideNumber,
            String slideTitle,
            List<String> bodyLines,
            List<String> tableBlocks,
            String notesText) {
        StringBuilder sb = new StringBuilder();
        sb.append("Slide ").append(slideNumber).append(":\n");
        if (!slideTitle.isBlank()) {
            sb.append("- Title: ").append(slideTitle).append('\n');
        }
        if (!bodyLines.isEmpty()) {
            sb.append("- Content:\n");
            for (String line : bodyLines) {
                sb.append("  ").append(line).append('\n');
            }
        }
        if (!tableBlocks.isEmpty()) {
            sb.append("- Table:\n");
            for (String t : tableBlocks) {
                sb.append("  ").append(t.replace("\n", "\n  ")).append('\n');
            }
        }
        if (!notesText.isBlank()) {
            sb.append("- Speaker Notes: ").append(notesText.replace("\n", " ")).append('\n');
        }
        return sb.toString().trim();
    }

    private static String resolveTitle(String explicitTitle, String docTitle, String sanitizedFilename) {
        if (explicitTitle != null && !explicitTitle.isBlank()) {
            return truncate(SyllabusUploadSecuritySupport.normalizeText(explicitTitle), 255);
        }
        if (docTitle != null && !docTitle.isBlank()) {
            return truncate(SyllabusUploadSecuritySupport.normalizeText(docTitle), 255);
        }
        return truncate(sanitizedFilename, 255);
    }

    private static String truncate(String s, int max) {
        return s.length() <= max ? s : s.substring(0, max);
    }
}
