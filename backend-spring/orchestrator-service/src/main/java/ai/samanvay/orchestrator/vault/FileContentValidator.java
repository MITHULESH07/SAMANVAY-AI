package ai.samanvay.orchestrator.vault;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Strict server-side file validation for Phase 7.2 — Secure Document Vault.
 * Ignores client-supplied MIME types and extensions; validates actual magic bytes,
 * structural validity (PDF markers & ImageIO decoding), resource limits, and active content.
 */
public class FileContentValidator {

    private static final byte[] PDF_MAGIC = "%PDF-".getBytes(StandardCharsets.US_ASCII);
    private static final byte[] PNG_MAGIC = new byte[]{(byte) 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A};
    private static final byte[] JPEG_MAGIC = new byte[]{(byte) 0xFF, (byte) 0xD8, (byte) 0xFF};

    private static final Pattern PDF_PAGE_PATTERN = Pattern.compile("/Type\\s*/Page\\b");
    private static final Pattern DANGEROUS_PDF_TOKENS = Pattern.compile(
            "/(?:JavaScript|JS|Launch|EmbeddedFile|OpenAction\\s*<<[^>]*?/S\\s*/(?:JavaScript|Launch))\\b"
    );

    public record ValidatedFile(
            String detectedContentType,
            String sanitizedFilename,
            long fileSize,
            String checksumSha256,
            byte[] bytes
    ) {}

    public static class InvalidFileException extends RuntimeException {
        public InvalidFileException(String message) { super(message); }
    }

    private final long maxFileSizeBytes;
    private final int maxPdfPages;
    private final int maxImageDimension;

    public FileContentValidator(long maxFileSizeBytes, int maxPdfPages, int maxImageDimension) {
        this.maxFileSizeBytes = maxFileSizeBytes;
        this.maxPdfPages = maxPdfPages;
        this.maxImageDimension = maxImageDimension;
    }

    public ValidatedFile validate(byte[] content, String originalFilename) {
        if (content == null || content.length == 0) {
            throw new InvalidFileException("Empty files are not allowed.");
        }
        if (content.length > maxFileSizeBytes) {
            throw new InvalidFileException("File exceeds maximum allowed size of " + (maxFileSizeBytes / (1024 * 1024)) + " MB.");
        }

        String sanitized = sanitizeFilename(originalFilename);
        String detectedMime;
        if (startsWith(content, PDF_MAGIC)) {
            validatePdf(content);
            detectedMime = "application/pdf";
        } else if (startsWith(content, PNG_MAGIC)) {
            validateImage(content, "PNG");
            detectedMime = "image/png";
        } else if (startsWith(content, JPEG_MAGIC)) {
            validateImage(content, "JPEG");
            detectedMime = "image/jpeg";
        } else {
            throw new InvalidFileException("Unsupported or spoofed file format. Only valid PDF, JPEG, and PNG files are accepted.");
        }

        // Reject common HTML/polyglot markers inside image/PDF binary payloads
        String raw = new String(content, StandardCharsets.ISO_8859_1).toLowerCase();
        if (raw.contains("<html") || raw.contains("<!doctype html")) {
            throw new InvalidFileException("Rejected polyglot or active HTML content.");
        }

        String sha256 = sha256Hex(content);
        return new ValidatedFile(detectedMime, sanitized, content.length, sha256, content);
    }

    private void validatePdf(byte[] content) {
        String text = new String(content, StandardCharsets.ISO_8859_1);
        int tailStart = Math.max(0, text.length() - 2048);
        String tail = text.substring(tailStart);
        if (!tail.contains("%%EOF")) {
            throw new InvalidFileException("Malformed PDF file: missing %%EOF trailer.");
        }
        if (DANGEROUS_PDF_TOKENS.matcher(text).find()) {
            throw new InvalidFileException("PDF contains active content (JavaScript/Launch/EmbeddedFile) and was rejected.");
        }
        Matcher m = PDF_PAGE_PATTERN.matcher(text);
        int pages = 0;
        while (m.find()) {
            pages++;
            if (pages > maxPdfPages) {
                throw new InvalidFileException("PDF exceeds maximum allowed page count (" + maxPdfPages + ").");
            }
        }
    }

    private void validateImage(byte[] content, String label) {
        try {
            BufferedImage img = ImageIO.read(new ByteArrayInputStream(content));
            if (img == null || img.getWidth() <= 0 || img.getHeight() <= 0) {
                throw new InvalidFileException("Malformed or unreadable " + label + " image.");
            }
            if (img.getWidth() > maxImageDimension || img.getHeight() > maxImageDimension) {
                throw new InvalidFileException(label + " image dimensions exceed maximum allowed " + maxImageDimension + "x" + maxImageDimension + ".");
            }
        } catch (InvalidFileException e) {
            throw e;
        } catch (Exception e) {
            throw new InvalidFileException("Failed to decode " + label + " image safely.");
        }
    }

    public static String sanitizeFilename(String raw) {
        if (raw == null || raw.isBlank()) return "document";
        // Strip path separators & control characters; never use as storage key!
        String base = raw.replace('\\', '/');
        int slash = base.lastIndexOf('/');
        if (slash >= 0) base = base.substring(slash + 1);
        base = base.replaceAll("[\\p{Cntrl}\"<>|:;*?]", "_").trim();
        if (base.isBlank() || base.equals(".") || base.equals("..")) return "document";
        return base.length() > 120 ? base.substring(0, 120) : base;
    }

    public static String sha256Hex(byte[] bytes) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(md.digest(bytes));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 not available", e);
        }
    }

    private static boolean startsWith(byte[] data, byte[] prefix) {
        if (data.length < prefix.length) return false;
        for (int i = 0; i < prefix.length; i++) {
            if (data[i] != prefix[i]) return false;
        }
        return true;
    }
}
