package com.assessment.platform.ai.extract;

import com.assessment.platform.exception.InvalidOperationException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Locale;
import org.springframework.web.multipart.MultipartFile;

public final class SyllabusUploadSecuritySupport {

    private static final byte[] PDF_MAGIC = "%PDF-".getBytes(StandardCharsets.US_ASCII);
    private static final byte[] ZIP_MAGIC = new byte[]{0x50, 0x4B, 0x03, 0x04};
    private static final byte[] OLE2_MAGIC = new byte[]{
        (byte) 0xD0, (byte) 0xCF, 0x11, (byte) 0xE0, (byte) 0xA1, (byte) 0xB1, 0x1A, (byte) 0xE1
    };

    private SyllabusUploadSecuritySupport() {
    }

    public static String sanitizeFilename(String rawFilename, String fallbackFilename) {
        if (rawFilename == null || rawFilename.isBlank()) {
            return fallbackFilename;
        }
        String leaf = rawFilename.replace('\\', '/');
        int lastSlash = leaf.lastIndexOf('/');
        if (lastSlash >= 0) {
            leaf = leaf.substring(lastSlash + 1);
        }
        StringBuilder cleaned = new StringBuilder(Math.min(leaf.length(), 120));
        for (int i = 0; i < leaf.length() && cleaned.length() < 120; i++) {
            char c = leaf.charAt(i);
            if ((c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z')
                    || (c >= '0' && c <= '9') || c == '.' || c == '-' || c == '_') {
                cleaned.append(c);
            } else if (c == ' ') {
                cleaned.append('_');
            }
        }
        String result = cleaned.toString().replaceAll("^\\.+", "");
        return result.isBlank() ? fallbackFilename : result;
    }

    public static String extractLowerExtension(String sanitizedFilename) {
        if (sanitizedFilename == null) {
            return "";
        }
        int dot = sanitizedFilename.lastIndexOf('.');
        if (dot < 0 || dot == sanitizedFilename.length() - 1) {
            return "";
        }
        return sanitizedFilename.substring(dot + 1).toLowerCase(Locale.ROOT);
    }

    public static String normalizeMime(String rawContentType) {
        if (rawContentType == null || rawContentType.isBlank()) {
            return "";
        }
        String trimmed = rawContentType.trim().toLowerCase(Locale.ROOT);
        int semi = trimmed.indexOf(';');
        return (semi >= 0 ? trimmed.substring(0, semi) : trimmed).trim();
    }

    public static Path writeMultipartToTempFile(
            MultipartFile file,
            String tempSuffix,
            long maxBytes) {
        if (file == null || file.isEmpty()) {
            throw new InvalidOperationException("Uploaded document file is empty.");
        }
        if (file.getSize() > maxBytes) {
            throw new InvalidOperationException(
                    "Uploaded file exceeds maximum allowed size of " + (maxBytes / (1024 * 1024)) + " MB.");
        }
        Path tempFile = null;
        try {
            tempFile = Files.createTempFile("learnforge-syllabus-", tempSuffix);
            long totalRead = 0L;
            byte[] buf = new byte[8192];
            try (InputStream in = file.getInputStream(); OutputStream out = Files.newOutputStream(tempFile)) {
                int read;
                while ((read = in.read(buf)) != -1) {
                    totalRead += read;
                    if (totalRead > maxBytes) {
                        throw new InvalidOperationException(
                                "Uploaded file exceeds maximum allowed size of " + (maxBytes / (1024 * 1024)) + " MB.");
                    }
                    out.write(buf, 0, read);
                }
            }
            if (totalRead == 0L) {
                throw new InvalidOperationException("Uploaded document file is empty.");
            }
            return tempFile;
        } catch (InvalidOperationException ex) {
            deleteQuietly(tempFile);
            throw ex;
        } catch (IOException ex) {
            deleteQuietly(tempFile);
            throw new InvalidOperationException("Unable to read uploaded document stream.");
        }
    }

    public static void deleteQuietly(Path path) {
        if (path != null) {
            try {
                Files.deleteIfExists(path);
            } catch (IOException ignored) {
                // Best-effort temp cleanup
            }
        }
    }

    public static boolean hasPdfSignature(Path file) {
        return startsWithMagic(file, PDF_MAGIC);
    }

    public static boolean hasZipSignature(Path file) {
        return startsWithMagic(file, ZIP_MAGIC);
    }

    public static boolean hasOle2Signature(Path file) {
        return startsWithMagic(file, OLE2_MAGIC);
    }

    private static boolean startsWithMagic(Path file, byte[] magic) {
        if (file == null || !Files.isRegularFile(file)) {
            return false;
        }
        byte[] header = new byte[magic.length];
        try (InputStream in = Files.newInputStream(file)) {
            int offset = 0;
            while (offset < magic.length) {
                int r = in.read(header, offset, magic.length - offset);
                if (r < 0) {
                    return false;
                }
                offset += r;
            }
            for (int i = 0; i < magic.length; i++) {
                if (header[i] != magic[i]) {
                    return false;
                }
            }
            return true;
        } catch (IOException ex) {
            return false;
        }
    }

    public static String computeSha256Hex(Path file) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] buf = new byte[8192];
            try (InputStream in = Files.newInputStream(file)) {
                int r;
                while ((r = in.read(buf)) != -1) {
                    md.update(buf, 0, r);
                }
            }
            return HexFormat.of().formatHex(md.digest());
        } catch (NoSuchAlgorithmException | IOException ex) {
            throw new IllegalStateException("Failed to hash uploaded syllabus document", ex);
        }
    }

    public static String sha256Hex(String text) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest((text == null ? "" : text).getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 unavailable", ex);
        }
    }

    public static String normalizeText(String raw) {
        if (raw == null) {
            return "";
        }
        StringBuilder sb = new StringBuilder(raw.length());
        for (int i = 0; i < raw.length(); i++) {
            char c = raw.charAt(i);
            if (c == '\n' || c == '\t' || (c >= 0x20 && c != 0x7F)) {
                sb.append(c);
            } else if (c == '\r') {
                // Convert CRLF/CR to LF
                if (i + 1 >= raw.length() || raw.charAt(i + 1) != '\n') {
                    sb.append('\n');
                }
            }
        }
        return sb.toString()
                .replaceAll("[ \\t]+\\n", "\n")
                .replaceAll("\\n{3,}", "\n\n")
                .trim();
    }
}
