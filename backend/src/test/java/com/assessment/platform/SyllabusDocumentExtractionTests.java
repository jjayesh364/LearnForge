package com.assessment.platform;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.assessment.platform.ai.extract.ExtractedSyllabusDocument;
import com.assessment.platform.ai.extract.PdfSyllabusExtractor;
import com.assessment.platform.ai.extract.PlainTextSyllabusExtractor;
import com.assessment.platform.ai.extract.PowerPointSyllabusExtractor;
import com.assessment.platform.ai.extract.SyllabusDocumentExtractionService;
import com.assessment.platform.ai.extract.SyllabusDocumentInput;
import com.assessment.platform.ai.extract.SyllabusDocumentProperties;
import com.assessment.platform.ai.extract.SyllabusUploadSecuritySupport;
import com.assessment.platform.ai.extract.TextFileSyllabusExtractor;
import com.assessment.platform.exception.InvalidOperationException;
import com.assessment.platform.service.StudioValidationSupport;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import javax.imageio.ImageIO;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDDocumentInformation;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.encryption.AccessPermission;
import org.apache.pdfbox.pdmodel.encryption.StandardProtectionPolicy;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.apache.poi.hslf.usermodel.HSLFSlide;
import org.apache.poi.hslf.usermodel.HSLFSlideShow;
import org.apache.poi.hslf.usermodel.HSLFTable;
import org.apache.poi.hslf.usermodel.HSLFTextBox;
import org.apache.poi.hslf.usermodel.HSLFTextParagraph;
import org.apache.poi.poifs.filesystem.POIFSFileSystem;
import org.apache.poi.sl.usermodel.PictureData;
import org.apache.poi.xslf.usermodel.SlideLayout;
import org.apache.poi.xslf.usermodel.XMLSlideShow;
import org.apache.poi.xslf.usermodel.XSLFNotes;
import org.apache.poi.xslf.usermodel.XSLFPictureData;
import org.apache.poi.xslf.usermodel.XSLFSlide;
import org.apache.poi.xslf.usermodel.XSLFSlideLayout;
import org.apache.poi.xslf.usermodel.XSLFTable;
import org.apache.poi.xslf.usermodel.XSLFTableCell;
import org.apache.poi.xslf.usermodel.XSLFTableRow;
import org.apache.poi.xslf.usermodel.XSLFTextBox;
import org.apache.poi.xslf.usermodel.XSLFTextParagraph;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.mock.web.MockMultipartFile;

class SyllabusDocumentExtractionTests {

    private static final String MIME_PDF = "application/pdf";
    private static final String MIME_PPTX =
            "application/vnd.openxmlformats-officedocument.presentationml.presentation";
    private static final String MIME_PPT = "application/vnd.ms-powerpoint";

    @TempDir
    Path tempDir;

    // -------------------------------------------------------------------------
    // PDF Tests (9 required scenarios)
    // -------------------------------------------------------------------------

    @Test
    void extractsValidMultiPagePdfWithBoundariesAndMetadata() throws Exception {
        byte[] pdfBytes = buildTextPdf(
                "Algorithms Syllabus",
                "Prof. Ada",
                List.of("Week 1 Sorting and Asymptotics", "Week 2 Dynamic Programming"));
        Path pdf = writeTemp("algorithms.pdf", pdfBytes);

        PdfSyllabusExtractor extractor = new PdfSyllabusExtractor(new SyllabusDocumentProperties());
        ExtractedSyllabusDocument doc = extractor.extract(new SyllabusDocumentInput(
                "PDF", "algorithms.pdf", MIME_PDF, pdf, null, null));

        assertThat(doc.sourceType()).isEqualTo("PDF_UPLOAD");
        assertThat(doc.documentTitle()).isEqualTo("Algorithms Syllabus");
        assertThat(doc.unitCount()).isEqualTo(2);
        assertThat(doc.unitBoundaries()).containsExactly("Page 1", "Page 2");
        assertThat(doc.extractedText()).contains("Page 1:").contains("Week 1 Sorting and Asymptotics");
        assertThat(doc.extractedText()).contains("Page 2:").contains("Week 2 Dynamic Programming");
        assertThat(doc.extractionMetadata()).containsEntry("pdfAuthor", "Prof. Ada");
        assertThat(doc.sha256Hex()).hasSize(64);
    }

    @Test
    void rejectsMalformedPdfDocument() throws Exception {
        Path badPdf = writeTemp("broken.pdf", "%PDF-1.4\nnot-a-real-xref-or-trailer".getBytes(StandardCharsets.US_ASCII));
        PdfSyllabusExtractor extractor = new PdfSyllabusExtractor(new SyllabusDocumentProperties());

        assertThatThrownBy(() -> extractor.extract(new SyllabusDocumentInput(
                "PDF", "broken.pdf", MIME_PDF, badPdf, null, null)))
                .isInstanceOf(InvalidOperationException.class)
                .hasMessageContaining("Malformed or corrupted PDF");
    }

    @Test
    void rejectsEncryptedPdfDocument() throws Exception {
        byte[] encryptedBytes;
        try (PDDocument doc = new PDDocument(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            PDPage page = new PDPage();
            doc.addPage(page);
            try (PDPageContentStream cs = new PDPageContentStream(doc, page)) {
                cs.beginText();
                cs.setFont(new PDType1Font(Standard14Fonts.FontName.HELVETICA), 12);
                cs.newLineAtOffset(50, 700);
                cs.showText("Protected Syllabus");
                cs.endText();
            }
            AccessPermission ap = new AccessPermission();
            StandardProtectionPolicy policy = new StandardProtectionPolicy("owner123", "user123", ap);
            doc.protect(policy);
            doc.save(out);
            encryptedBytes = out.toByteArray();
        }
        Path pdf = writeTemp("encrypted.pdf", encryptedBytes);
        PdfSyllabusExtractor extractor = new PdfSyllabusExtractor(new SyllabusDocumentProperties());

        assertThatThrownBy(() -> extractor.extract(new SyllabusDocumentInput(
                "PDF", "encrypted.pdf", MIME_PDF, pdf, null, null)))
                .isInstanceOf(InvalidOperationException.class)
                .hasMessageContaining("Encrypted or password-protected");
    }

    @Test
    void rejectsBlankOrScannedImageOnlyPdfWithClearOcrMessage() throws Exception {
        byte[] blankPdfBytes;
        try (PDDocument doc = new PDDocument(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            doc.addPage(new PDPage());
            doc.save(out);
            blankPdfBytes = out.toByteArray();
        }
        Path pdf = writeTemp("scanned.pdf", blankPdfBytes);
        PdfSyllabusExtractor extractor = new PdfSyllabusExtractor(new SyllabusDocumentProperties());

        assertThatThrownBy(() -> extractor.extract(new SyllabusDocumentInput(
                "PDF", "scanned.pdf", MIME_PDF, pdf, null, null)))
                .isInstanceOf(InvalidOperationException.class)
                .hasMessageContaining("OCR");
    }

    @Test
    void rejectsInvalidPdfMimeType() throws Exception {
        Path pdf = writeTemp("valid.pdf", buildTextPdf("Title", null, List.of("Hello")));
        PdfSyllabusExtractor extractor = new PdfSyllabusExtractor(new SyllabusDocumentProperties());

        assertThatThrownBy(() -> extractor.extract(new SyllabusDocumentInput(
                "PDF", "valid.pdf", "text/plain", pdf, null, null)))
                .isInstanceOf(InvalidOperationException.class)
                .hasMessageContaining("Invalid PDF MIME type");
    }

    @Test
    void rejectsPdfWithIncorrectMagicSignature() throws Exception {
        Path fakePdf = writeTemp("fake.pdf", "<html>not pdf</html>".getBytes(StandardCharsets.UTF_8));
        PdfSyllabusExtractor extractor = new PdfSyllabusExtractor(new SyllabusDocumentProperties());

        assertThatThrownBy(() -> extractor.extract(new SyllabusDocumentInput(
                "PDF", "fake.pdf", MIME_PDF, fakePdf, null, null)))
                .isInstanceOf(InvalidOperationException.class)
                .hasMessageContaining("Invalid PDF signature");
    }

    @Test
    void rejectsOversizedPdfFile() throws Exception {
        SyllabusDocumentProperties props = new SyllabusDocumentProperties();
        props.setMaxPdfBytes(64L);
        Path pdf = writeTemp("big.pdf", buildTextPdf("Big", null, List.of("Page content here")));
        PdfSyllabusExtractor extractor = new PdfSyllabusExtractor(props);

        assertThatThrownBy(() -> extractor.extract(new SyllabusDocumentInput(
                "PDF", "big.pdf", MIME_PDF, pdf, null, null)))
                .isInstanceOf(InvalidOperationException.class)
                .hasMessageContaining("maximum permitted file size");
    }

    @Test
    void rejectsPdfExceedingMaxPageLimit() throws Exception {
        SyllabusDocumentProperties props = new SyllabusDocumentProperties();
        props.setMaxPdfPages(2);
        Path pdf = writeTemp("many-pages.pdf", buildTextPdf("P", null, List.of("P1", "P2", "P3")));
        PdfSyllabusExtractor extractor = new PdfSyllabusExtractor(props);

        assertThatThrownBy(() -> extractor.extract(new SyllabusDocumentInput(
                "PDF", "many-pages.pdf", MIME_PDF, pdf, null, null)))
                .isInstanceOf(InvalidOperationException.class)
                .hasMessageContaining("exceeds maximum allowed 2 pages");
    }

    @Test
    void rejectsPdfExceedingMaxExtractedCharacters() throws Exception {
        SyllabusDocumentProperties props = new SyllabusDocumentProperties();
        props.setMaxExtractedChars(40);
        Path pdf = writeTemp("dense.pdf", buildTextPdf("Dense", null, List.of(
                "This syllabus page contains significantly more than forty normalized characters of text.")));
        PdfSyllabusExtractor extractor = new PdfSyllabusExtractor(props);

        assertThatThrownBy(() -> extractor.extract(new SyllabusDocumentInput(
                "PDF", "dense.pdf", MIME_PDF, pdf, null, null)))
                .isInstanceOf(InvalidOperationException.class)
                .hasMessageContaining("exceeds maximum permitted length");
    }

    // -------------------------------------------------------------------------
    // PowerPoint Tests (.pptx & .ppt — 14 required scenarios)
    // -------------------------------------------------------------------------

    @Test
    void extractsValidPptxWithDeterministicSlidesBulletsTablesNotesAndImageWarnings() throws Exception {
        byte[] pptxBytes = buildRichPptx();
        Path pptx = writeTemp("course-deck.pptx", pptxBytes);
        PowerPointSyllabusExtractor extractor = new PowerPointSyllabusExtractor(new SyllabusDocumentProperties());

        ExtractedSyllabusDocument doc = extractor.extract(new SyllabusDocumentInput(
                "PRESENTATION", "course-deck.pptx", MIME_PPTX, pptx, null, null));

        assertThat(doc.sourceType()).isEqualTo("PPTX_UPLOAD");
        assertThat(doc.unitCount()).isEqualTo(3);
        assertThat(doc.unitBoundaries()).hasSize(3);
        assertThat(doc.unitBoundaries().get(0)).startsWith("Slide 1:");
        assertThat(doc.unitBoundaries().get(1)).startsWith("Slide 2:");
        assertThat(doc.unitBoundaries().get(2)).startsWith("Slide 3:");
        // Deterministic ordering: Slide 1 before Slide 2 before Slide 3
        int idx1 = doc.extractedText().indexOf("Slide 1:");
        int idx2 = doc.extractedText().indexOf("Slide 2:");
        int idx3 = doc.extractedText().indexOf("Slide 3:");
        assertThat(idx1).isGreaterThanOrEqualTo(0);
        assertThat(idx2).isGreaterThan(idx1);
        assertThat(idx3).isGreaterThan(idx2);
        // Bullets / indented hierarchy
        assertThat(doc.extractedText()).contains("  * Nested O(n log n) bound");
        // Table content
        assertThat(doc.extractedText()).contains("- Table:").contains("Algorithm | Time").contains("MergeSort | O(n log n)");
        // Speaker notes
        assertThat(doc.extractedText()).contains("- Speaker Notes:").contains("Emphasize recursion tree height.");
        // Mixed text + image slide emits warning
        assertThat(doc.warnings()).anyMatch(w -> w.contains("Slide 3 includes image shapes"));
    }

    @Test
    void extractsValidLegacyPptWithTextBulletsAndTables() throws Exception {
        byte[] pptBytes = buildRichLegacyPpt();
        Path ppt = writeTemp("legacy-deck.ppt", pptBytes);
        PowerPointSyllabusExtractor extractor = new PowerPointSyllabusExtractor(new SyllabusDocumentProperties());

        ExtractedSyllabusDocument doc = extractor.extract(new SyllabusDocumentInput(
                "PRESENTATION", "legacy-deck.ppt", MIME_PPT, ppt, null, null));

        assertThat(doc.sourceType()).isEqualTo("PPT_UPLOAD");
        assertThat(doc.unitCount()).isEqualTo(2);
        assertThat(doc.unitBoundaries()).hasSize(2);
        assertThat(doc.extractedText()).contains("Slide 1:").contains("Legacy Graph Theory");
        assertThat(doc.extractedText()).contains("  * Shortest Paths");
        assertThat(doc.extractedText()).contains("- Table:").contains("BFS | Queue");
        assertThat(doc.extractedText()).contains("Slide 2:").contains("Topological Sort");
    }

    @Test
    void rejectsCorruptedPptxArchive() throws Exception {
        byte[] bytes;
        try (ByteArrayOutputStream out = new ByteArrayOutputStream(); ZipOutputStream zos = new ZipOutputStream(out)) {
            zos.putNextEntry(new ZipEntry("[Content_Types].xml"));
            zos.write("<Types/>".getBytes(StandardCharsets.UTF_8));
            zos.closeEntry();
            zos.putNextEntry(new ZipEntry("ppt/presentation.xml"));
            zos.write("<<<not-valid-xml".getBytes(StandardCharsets.UTF_8));
            zos.closeEntry();
            bytes = out.toByteArray();
        }
        Path corrupted = writeTemp("corrupted.pptx", bytes);
        PowerPointSyllabusExtractor extractor = new PowerPointSyllabusExtractor(new SyllabusDocumentProperties());

        assertThatThrownBy(() -> extractor.extract(new SyllabusDocumentInput(
                "PRESENTATION", "corrupted.pptx", MIME_PPTX, corrupted, null, null)))
                .isInstanceOf(InvalidOperationException.class);
    }

    @Test
    void rejectsInvalidZipStructureDisguisedAsPptx() throws Exception {
        byte[] bytes;
        try (ByteArrayOutputStream out = new ByteArrayOutputStream(); ZipOutputStream zos = new ZipOutputStream(out)) {
            zos.putNextEntry(new ZipEntry("random.txt"));
            zos.write("not a pptx".getBytes(StandardCharsets.UTF_8));
            zos.closeEntry();
            bytes = out.toByteArray();
        }
        Path zip = writeTemp("not-pptx.pptx", bytes);
        PowerPointSyllabusExtractor extractor = new PowerPointSyllabusExtractor(new SyllabusDocumentProperties());

        assertThatThrownBy(() -> extractor.extract(new SyllabusDocumentInput(
                "PRESENTATION", "not-pptx.pptx", MIME_PPTX, zip, null, null)))
                .isInstanceOf(InvalidOperationException.class)
                .hasMessageContaining("missing required OpenXML presentation parts");
    }

    @Test
    void rejectsPptxZipBombByCompressionRatioAndUncompressedLimit() throws Exception {
        SyllabusDocumentProperties props = new SyllabusDocumentProperties();
        props.setPptxMaxEntryUncompressedBytes(16_384L);
        byte[] bytes;
        try (ByteArrayOutputStream out = new ByteArrayOutputStream(); ZipOutputStream zos = new ZipOutputStream(out)) {
            zos.putNextEntry(new ZipEntry("[Content_Types].xml"));
            zos.write("<Types/>".getBytes(StandardCharsets.UTF_8));
            zos.closeEntry();
            zos.putNextEntry(new ZipEntry("ppt/presentation.xml"));
            zos.write("<p:presentation/>".getBytes(StandardCharsets.UTF_8));
            zos.closeEntry();
            zos.putNextEntry(new ZipEntry("ppt/slides/bomb.xml"));
            zos.write(new byte[32_768]); // Zeroes exceed 16 KB uncompressed entry cap & compress tightly
            zos.closeEntry();
            bytes = out.toByteArray();
        }
        Path bomb = writeTemp("bomb.pptx", bytes);
        PowerPointSyllabusExtractor extractor = new PowerPointSyllabusExtractor(props);

        assertThatThrownBy(() -> extractor.extract(new SyllabusDocumentInput(
                "PRESENTATION", "bomb.pptx", MIME_PPTX, bomb, null, null)))
                .isInstanceOf(InvalidOperationException.class)
                .hasMessageContaining("ZIP bomb");
    }

    @Test
    void rejectsInvalidOle2StructureForLegacyPpt() throws Exception {
        // Valid OLE2 container missing "PowerPoint Document" stream
        byte[] badOle2;
        try (POIFSFileSystem fs = new POIFSFileSystem(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            fs.createDocument(new java.io.ByteArrayInputStream("word".getBytes(StandardCharsets.UTF_8)), "WordDocument");
            fs.writeFilesystem(out);
            badOle2 = out.toByteArray();
        }
        Path fakePpt = writeTemp("word-as-ppt.ppt", badOle2);
        PowerPointSyllabusExtractor extractor = new PowerPointSyllabusExtractor(new SyllabusDocumentProperties());

        assertThatThrownBy(() -> extractor.extract(new SyllabusDocumentInput(
                "PRESENTATION", "word-as-ppt.ppt", MIME_PPT, fakePpt, null, null)))
                .isInstanceOf(InvalidOperationException.class)
                .hasMessageContaining("PowerPoint Document stream");
    }

    @Test
    void rejectsEmptyPresentationWithZeroSlides() throws Exception {
        byte[] emptyPptx;
        try (XMLSlideShow ppt = new XMLSlideShow(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            ppt.write(out);
            emptyPptx = out.toByteArray();
        }
        Path pptx = writeTemp("empty.pptx", emptyPptx);
        PowerPointSyllabusExtractor extractor = new PowerPointSyllabusExtractor(new SyllabusDocumentProperties());

        assertThatThrownBy(() -> extractor.extract(new SyllabusDocumentInput(
                "PRESENTATION", "empty.pptx", MIME_PPTX, pptx, null, null)))
                .isInstanceOf(InvalidOperationException.class)
                .hasMessageContaining("no slides");
    }

    @Test
    void rejectsImageOnlySlidesWithClearLimitationMessage() throws Exception {
        byte[] imageOnlyPptx;
        try (XMLSlideShow ppt = new XMLSlideShow(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            XSLFSlide slide = ppt.createSlide();
            XSLFPictureData pd = ppt.addPicture(buildSamplePng(), PictureData.PictureType.PNG);
            slide.createPicture(pd).setAnchor(new Rectangle(20, 20, 200, 120));
            ppt.write(out);
            imageOnlyPptx = out.toByteArray();
        }
        Path pptx = writeTemp("diagrams-only.pptx", imageOnlyPptx);
        PowerPointSyllabusExtractor extractor = new PowerPointSyllabusExtractor(new SyllabusDocumentProperties());

        assertThatThrownBy(() -> extractor.extract(new SyllabusDocumentInput(
                "PRESENTATION", "diagrams-only.pptx", MIME_PPTX, pptx, null, null)))
                .isInstanceOf(InvalidOperationException.class)
                .hasMessageContaining("Image-only slides require OCR/image understanding");
    }

    @Test
    void rejectsPresentationExceedingMaxSlideLimit() throws Exception {
        SyllabusDocumentProperties props = new SyllabusDocumentProperties();
        props.setMaxPresentationSlides(2);
        byte[] pptxBytes;
        try (XMLSlideShow ppt = new XMLSlideShow(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            for (int i = 1; i <= 3; i++) {
                XSLFSlide s = ppt.createSlide();
                XSLFTextBox box = s.createTextBox();
                box.setText("Slide " + i + " Topic");
            }
            ppt.write(out);
            pptxBytes = out.toByteArray();
        }
        Path pptx = writeTemp("too-many.pptx", pptxBytes);
        PowerPointSyllabusExtractor extractor = new PowerPointSyllabusExtractor(props);

        assertThatThrownBy(() -> extractor.extract(new SyllabusDocumentInput(
                "PRESENTATION", "too-many.pptx", MIME_PPTX, pptx, null, null)))
                .isInstanceOf(InvalidOperationException.class)
                .hasMessageContaining("exceeds maximum allowed 2 slides");
    }

    @Test
    void rejectsPresentationExceedingMaxExtractedCharacters() throws Exception {
        SyllabusDocumentProperties props = new SyllabusDocumentProperties();
        props.setMaxPresentationExtractedChars(35);
        Path pptx = writeTemp("dense.pptx", buildRichPptx());
        PowerPointSyllabusExtractor extractor = new PowerPointSyllabusExtractor(props);

        assertThatThrownBy(() -> extractor.extract(new SyllabusDocumentInput(
                "PRESENTATION", "dense.pptx", MIME_PPTX, pptx, null, null)))
                .isInstanceOf(InvalidOperationException.class)
                .hasMessageContaining("dense.pptx")
                .hasMessageContaining("exceeds maximum permitted length of 35 characters per presentation");
    }

    @Test
    void presentationExtractionAllows30kAnd100kCharsAndRejects100001WhilePreservingSeparateDocLimit() throws Exception {
        SyllabusDocumentProperties props = new SyllabusDocumentProperties();
        assertThat(props.getMaxExtractedChars()).isEqualTo(30_000);
        assertThat(props.getMaxPresentationExtractedChars()).isEqualTo(100_000);

        PowerPointSyllabusExtractor pptxExtractor = new PowerPointSyllabusExtractor(props);
        TextFileSyllabusExtractor txtExtractor = new TextFileSyllabusExtractor(props);
        SyllabusDocumentExtractionService service = new SyllabusDocumentExtractionService(
                List.of(pptxExtractor, txtExtractor), props);

        Path sysTmp = Path.of(System.getProperty("java.io.tmpdir"));
        long tmpBefore = countLearnForgeTempFiles(sysTmp);

        // 30,000+ chars in one presentation succeeds cleanly (old 30k limit no longer rejects presentations)
        byte[] pptx35k = buildExactExtractedCharPptx(40, 35_000);
        ExtractedSyllabusDocument doc35k = service.extractPresentationUpload(
                new MockMultipartFile("file", "deck-35k.pptx", MIME_PPTX, pptx35k), null);
        assertThat(doc35k.extractedText().length()).isEqualTo(35_000);

        // Exact 100,000 chars per presentation is ACCEPTED
        byte[] pptx100k = buildExactExtractedCharPptx(100, 100_000);
        ExtractedSyllabusDocument doc100k = service.extractPresentationUpload(
                new MockMultipartFile("file", "deck-100k.pptx", MIME_PPTX, pptx100k), null);
        assertThat(doc100k.extractedText().length()).isEqualTo(100_000);

        // 100,001 chars per presentation is REJECTED clearly identifying filename and 100000 limit
        byte[] pptx100001 = buildExactExtractedCharPptx(100, 100_001);
        assertThatThrownBy(() -> service.extractPresentationUpload(
                new MockMultipartFile("file", "deck-100001.pptx", MIME_PPTX, pptx100001), null))
                .isInstanceOf(InvalidOperationException.class)
                .hasMessageContaining("deck-100001.pptx")
                .hasMessageContaining("100000 characters");

        // Non-presentation documents keep their separate 30,000 limit without silent truncation
        String longSyllabusTxt = "A".repeat(30_001);
        assertThatThrownBy(() -> service.extractTextFileUpload(
                new MockMultipartFile("file", "big-syllabus.txt", "text/plain", longSyllabusTxt.getBytes(StandardCharsets.UTF_8)), null))
                .isInstanceOf(InvalidOperationException.class)
                .hasMessageContaining("big-syllabus.txt")
                .hasMessageContaining("30000 characters");

        assertThat(countLearnForgeTempFiles(sysTmp)).isEqualTo(tmpBefore);
    }

    private static byte[] buildExactExtractedCharPptx(int slideCount, int targetChars) throws IOException {
        PowerPointSyllabusExtractor measurer = new PowerPointSyllabusExtractor(new SyllabusDocumentProperties() {{
            setMaxPresentationExtractedChars(Math.max(200_000, targetChars + 10_000));
        }});
        int basePerSlide = Math.max(50, (targetChars / slideCount) - 40);
        byte[] draft = buildPaddedPptx(slideCount, basePerSlide, basePerSlide);
        Path tmp = Files.createTempFile("measure-", ".pptx");
        try {
            Files.write(tmp, draft);
            int actual = measurer.extract(new SyllabusDocumentInput("PRESENTATION", "m.pptx", MIME_PPTX, tmp, null, null))
                    .extractedText().length();
            int adjustedLast = Math.max(10, basePerSlide + (targetChars - actual));
            return buildPaddedPptx(slideCount, basePerSlide, adjustedLast);
        } finally {
            Files.deleteIfExists(tmp);
        }
    }

    private static byte[] buildPaddedPptx(int slideCount, int perSlideBodyLen, int lastSlideBodyLen) throws IOException {
        try (XMLSlideShow ppt = new XMLSlideShow(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            for (int i = 1; i <= slideCount; i++) {
                XSLFSlide s = ppt.createSlide();
                int len = (i == slideCount) ? lastSlideBodyLen : perSlideBodyLen;
                s.createTextBox().setText("S" + i + " " + "x".repeat(Math.max(1, len)));
            }
            ppt.write(out);
            return out.toByteArray();
        }
    }

    // -------------------------------------------------------------------------
    // Security & Service Temp-File Lifecycle Tests
    // -------------------------------------------------------------------------

    @Test
    void sanitizesFilenamesAndCleansUpTempFilesOnBothSuccessAndFailure() throws Exception {
        assertThat(SyllabusUploadSecuritySupport.sanitizeFilename("../../evil/../my syllabus?.pdf", "fallback.pdf"))
                .isEqualTo("my_syllabus.pdf");

        SyllabusDocumentProperties props = new SyllabusDocumentProperties();
        SyllabusDocumentExtractionService service = new SyllabusDocumentExtractionService(
                List.of(
                        new PlainTextSyllabusExtractor(props),
                        new PdfSyllabusExtractor(props),
                        new PowerPointSyllabusExtractor(props)),
                props);

        Path sysTmp = Path.of(System.getProperty("java.io.tmpdir"));
        long before = countLearnForgeTempFiles(sysTmp);

        MockMultipartFile validPdf = new MockMultipartFile(
                "file", "../cs301.pdf", MIME_PDF, buildTextPdf("CS301", null, List.of("Trees & Graphs")));
        ExtractedSyllabusDocument extracted = service.extractPdfUpload(validPdf, null);
        assertThat(extracted.sanitizedFilename()).isEqualTo("cs301.pdf");
        assertThat(countLearnForgeTempFiles(sysTmp)).isEqualTo(before);

        MockMultipartFile badPptx = new MockMultipartFile(
                "file", "bad.pptx", MIME_PPTX, "not-a-zip".getBytes(StandardCharsets.UTF_8));
        assertThatThrownBy(() -> service.extractPresentationUpload(badPptx, null))
                .isInstanceOf(InvalidOperationException.class);
        assertThat(countLearnForgeTempFiles(sysTmp)).isEqualTo(before);
    }

    @Test
    void validatesAllFourCanonicalAiSourceTypesAndRejectsUnsupportedTypes() {
        assertThat(StudioValidationSupport.validateAiSourceType("SYLLABUS_TEXT")).isEqualTo("SYLLABUS_TEXT");
        assertThat(StudioValidationSupport.validateAiSourceType("pdf_upload")).isEqualTo("PDF_UPLOAD");
        assertThat(StudioValidationSupport.validateAiSourceType(" pptx_upload ")).isEqualTo("PPTX_UPLOAD");
        assertThat(StudioValidationSupport.validateAiSourceType("PPT_UPLOAD")).isEqualTo("PPT_UPLOAD");
        assertThat(StudioValidationSupport.validateAiSourceType("DOCX_UPLOAD")).isEqualTo("DOCX_UPLOAD");
        assertThat(StudioValidationSupport.validateAiSourceType("TXT_UPLOAD")).isEqualTo("TXT_UPLOAD");
        assertThat(StudioValidationSupport.validateAiSourceType("MULTI_SOURCE_COURSE")).isEqualTo("MULTI_SOURCE_COURSE");

        assertThatThrownBy(() -> StudioValidationSupport.validateAiSourceType("HTML_SCRAPE"))
                .isInstanceOf(InvalidOperationException.class)
                .hasMessageContaining("PPTX_UPLOAD");
        assertThatThrownBy(() -> StudioValidationSupport.validateAiSourceType(null))
                .isInstanceOf(InvalidOperationException.class);
    }

    private static long countLearnForgeTempFiles(Path dir) throws IOException {
        try (var stream = Files.list(dir)) {
            return stream.filter(p -> p.getFileName().toString().startsWith("learnforge-syllabus-")).count();
        }
    }

    private Path writeTemp(String name, byte[] bytes) throws IOException {
        Path p = tempDir.resolve(name);
        Files.write(p, bytes);
        return p;
    }

    private static byte[] buildTextPdf(String title, String author, List<String> pageLines) throws IOException {
        try (PDDocument doc = new PDDocument(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            PDDocumentInformation info = doc.getDocumentInformation();
            if (title != null) info.setTitle(title);
            if (author != null) info.setAuthor(author);
            for (String line : pageLines) {
                PDPage page = new PDPage();
                doc.addPage(page);
                try (PDPageContentStream cs = new PDPageContentStream(doc, page)) {
                    cs.beginText();
                    cs.setFont(new PDType1Font(Standard14Fonts.FontName.HELVETICA), 12);
                    cs.newLineAtOffset(50, 700);
                    cs.showText(line);
                    cs.endText();
                }
            }
            doc.save(out);
            return out.toByteArray();
        }
    }

    private static byte[] buildRichPptx() throws IOException {
        try (XMLSlideShow ppt = new XMLSlideShow(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            // Slide 1: Title, bullets, table, speaker notes
            XSLFSlideLayout titleAndContent = ppt.getSlideMasters().get(0).getLayout(SlideLayout.TITLE_AND_CONTENT);
            XSLFSlide s1 = ppt.createSlide(titleAndContent);
            s1.getPlaceholder(0).setText("Divide and Conquer");
            XSLFTextBox box1 = s1.createTextBox();
            XSLFTextParagraph p1 = box1.addNewTextParagraph();
            p1.setBullet(true);
            p1.setIndentLevel(0);
            p1.addNewTextRun().setText("Recurrence Relations");
            XSLFTextParagraph p2 = box1.addNewTextParagraph();
            p2.setBullet(true);
            p2.setIndentLevel(1);
            p2.addNewTextRun().setText("Nested O(n log n) bound");

            XSLFTable table = s1.createTable();
            XSLFTableRow r1 = table.addRow();
            XSLFTableCell c11 = r1.addCell();
            c11.setText("Algorithm");
            XSLFTableCell c12 = r1.addCell();
            c12.setText("Time");
            XSLFTableRow r2 = table.addRow();
            r2.addCell().setText("MergeSort");
            r2.addCell().setText("O(n log n)");

            XSLFNotes notes = ppt.getNotesSlide(s1);
            for (XSLFTextBox tb : List.<XSLFTextBox>of()) {
                tb.getText();
            }
            XSLFTextBox notesBox = notes.createTextBox();
            notesBox.setText("Emphasize recursion tree height.");

            // Slide 2: Plain text slide
            XSLFSlide s2 = ppt.createSlide(titleAndContent);
            s2.getPlaceholder(0).setText("Greedy Algorithms");
            s2.createTextBox().setText("Interval Scheduling and Huffman Coding.");

            // Slide 3: Mixed text + embedded image
            XSLFSlide s3 = ppt.createSlide(titleAndContent);
            s3.getPlaceholder(0).setText("Graph Traversal Diagram");
            s3.createTextBox().setText("DFS edge classification.");
            XSLFPictureData pd = ppt.addPicture(buildSamplePng(), PictureData.PictureType.PNG);
            s3.createPicture(pd).setAnchor(new Rectangle(20, 120, 100, 80));

            ppt.write(out);
            return out.toByteArray();
        }
    }

    private static byte[] buildRichLegacyPpt() throws IOException {
        try (HSLFSlideShow ppt = new HSLFSlideShow(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            HSLFSlide s1 = ppt.createSlide();
            HSLFTextBox titleBox = s1.createTextBox();
            titleBox.setText("Legacy Graph Theory");
            HSLFTextBox bulletBox = s1.createTextBox();
            HSLFTextParagraph bp = bulletBox.getTextParagraphs().get(0);
            bp.setBullet(true);
            bp.setIndentLevel(1);
            bulletBox.setText("Shortest Paths");

            HSLFTable table = s1.createTable(2, 2);
            table.getCell(0, 0).setText("BFS");
            table.getCell(0, 1).setText("Queue");
            table.getCell(1, 0).setText("DFS");
            table.getCell(1, 1).setText("Stack");

            HSLFSlide s2 = ppt.createSlide();
            s2.createTextBox().setText("Topological Sort in DAGs");

            ppt.write(out);
            return out.toByteArray();
        }
    }

    private static byte[] buildSamplePng() throws IOException {
        BufferedImage img = new BufferedImage(16, 16, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = img.createGraphics();
        g.setColor(Color.ORANGE);
        g.fillRect(0, 0, 16, 16);
        g.dispose();
        try (ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            ImageIO.write(img, "png", out);
            return out.toByteArray();
        }
    }
}
