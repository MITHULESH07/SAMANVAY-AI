package ai.samanvay.orchestrator.vault;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.cos.COSArray;
import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDDocumentCatalog;
import org.apache.pdfbox.pdmodel.PDDocumentNameDictionary;

import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.stream.ImageInputStream;
import java.awt.image.BufferedImage;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Iterator;

/**
 * Hardened server-side file validator for Phase 7.2 — Secure Document Vault.
 *
 * - Bounded streaming ingestion to temp file (never calls unbounded MultipartFile.getBytes()).
 * - Exact magic-byte detection for PDF, PNG, and JPEG only (ignores client MIME/extension).
 * - Real PDF parsing via Apache PDFBox 3.0.4: verifies structure, rejects encrypted PDFs,
 *   enforces exact page-count limit, and rejects catalog/page active content & embedded files.
 * - Pre-decode ImageReader dimension & pixel-count check to prevent decompression bombs,
 *   followed by safe image re-encoding to strip trailing polyglot bytes & EXIF metadata.
 *
 * NOTE: Full commercial Content Disarm and Reconstruction (CDR) for PDFs is NOT implemented.
 */
public class FileContentValidator {

    private static final byte[] PDF_MAGIC = "%PDF-".getBytes(StandardCharsets.US_ASCII);
    private static final byte[] PNG_MAGIC = new byte[]{(byte) 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A};
    private static final byte[] JPEG_MAGIC = new byte[]{(byte) 0xFF, (byte) 0xD8, (byte) 0xFF};

    public record ValidatedFile(
            String detectedContentType,
            String sanitizedFilename,
            long fileSize,
            String checksumSha256,
            byte[] bytes
    ) {}

    /**
     * Phase 7.8 (F-76-06): Temp-file-backed validated upload that avoids materializing
     * the entire document into a Java heap byte[]. Always use inside try-with-resources.
     */
    public static final class ValidatedStream implements AutoCloseable {
        private final String detectedContentType;
        private final String sanitizedFilename;
        private final long fileSize;
        private final String checksumSha256;
        private final Path tempFile;

        public ValidatedStream(String detectedContentType, String sanitizedFilename,
                               long fileSize, String checksumSha256, Path tempFile) {
            this.detectedContentType = detectedContentType;
            this.sanitizedFilename = sanitizedFilename;
            this.fileSize = fileSize;
            this.checksumSha256 = checksumSha256;
            this.tempFile = tempFile;
        }

        public String detectedContentType() { return detectedContentType; }
        public String sanitizedFilename() { return sanitizedFilename; }
        public long fileSize() { return fileSize; }
        public String checksumSha256() { return checksumSha256; }

        public InputStream openStream() throws IOException {
            return Files.newInputStream(tempFile);
        }

        public Path tempFile() { return tempFile; }

        @Override
        public void close() {
            if (tempFile != null) {
                try { Files.deleteIfExists(tempFile); } catch (IOException ignored) {}
            }
        }
    }

    public static class InvalidFileException extends RuntimeException {
        public InvalidFileException(String message) { super(message); }
    }

    private final long maxFileSizeBytes;
    private final int maxPdfPages;
    private final int maxImageDimension;
    private final long maxImagePixels;

    public FileContentValidator(long maxFileSizeBytes, int maxPdfPages, int maxImageDimension) {
        this(maxFileSizeBytes, maxPdfPages, maxImageDimension, 16_000_000L);
    }

    public FileContentValidator(long maxFileSizeBytes, int maxPdfPages, int maxImageDimension, long maxImagePixels) {
        this.maxFileSizeBytes = maxFileSizeBytes;
        this.maxPdfPages = maxPdfPages;
        this.maxImageDimension = maxImageDimension;
        this.maxImagePixels = Math.max(1024L, maxImagePixels);
    }

    /**
     * Phase 7.8 (F-76-06): Bounded streaming ingestion & validation WITHOUT loading the entire
     * file into a heap byte[]. Cleans up temporary files automatically on failure; caller MUST
     * close the returned ValidatedStream (use try-with-resources).
     */
    public ValidatedStream validateStreamToTempFile(InputStream in, String originalFilename) {
        if (in == null) {
            throw new InvalidFileException("Empty files are not allowed.");
        }
        String sanitized = sanitizeFilename(originalFilename);
        Path ingestTmp = null;
        Path finalTmp = null;
        boolean handoff = false;
        try {
            ingestTmp = Files.createTempFile("samanvay-upload-", ".bin");
            long total = 0;
            byte[] buf = new byte[8192];
            byte[] header = new byte[16];
            int headerLen = 0;
            try (OutputStream out = Files.newOutputStream(ingestTmp)) {
                int read;
                while ((read = in.read(buf)) != -1) {
                    total += read;
                    if (total > maxFileSizeBytes) {
                        throw new InvalidFileException("File exceeds maximum allowed size of " + (maxFileSizeBytes / (1024 * 1024)) + " MB.");
                    }
                    if (headerLen < header.length) {
                        int copy = Math.min(header.length - headerLen, read);
                        System.arraycopy(buf, 0, header, headerLen, copy);
                        headerLen += copy;
                    }
                    out.write(buf, 0, read);
                }
            }
            if (total == 0) {
                throw new InvalidFileException("Empty files are not allowed.");
            }
            byte[] magic = new byte[headerLen];
            System.arraycopy(header, 0, magic, 0, headerLen);

            String detectedMime;
            if (startsWith(magic, PDF_MAGIC)) {
                validatePdfFileWithPdfBox(ingestTmp);
                detectedMime = "application/pdf";
                finalTmp = ingestTmp;
            } else if (startsWith(magic, PNG_MAGIC)) {
                finalTmp = validateAndReencodeImageFile(ingestTmp, "png", "PNG");
                detectedMime = "image/png";
            } else if (startsWith(magic, JPEG_MAGIC)) {
                finalTmp = validateAndReencodeImageFile(ingestTmp, "jpg", "JPEG");
                detectedMime = "image/jpeg";
            } else {
                throw new InvalidFileException("Unsupported or spoofed file format. Only valid PDF, JPEG, and PNG files are accepted.");
            }

            if (containsHtmlPolyglotMarker(finalTmp)) {
                throw new InvalidFileException("Rejected polyglot or active HTML content.");
            }

            long finalSize = Files.size(finalTmp);
            String sha256;
            try (InputStream hashIn = Files.newInputStream(finalTmp)) {
                sha256 = sha256Hex(hashIn);
            }
            handoff = true;
            return new ValidatedStream(detectedMime, sanitized, finalSize, sha256, finalTmp);
        } catch (InvalidFileException e) {
            throw e;
        } catch (IOException e) {
            throw new InvalidFileException("Failed to read uploaded file safely.");
        } finally {
            if (!handoff) {
                if (finalTmp != null && !finalTmp.equals(ingestTmp)) {
                    try { Files.deleteIfExists(finalTmp); } catch (IOException ignored) {}
                }
                if (ingestTmp != null) {
                    try { Files.deleteIfExists(ingestTmp); } catch (IOException ignored) {}
                }
            } else if (finalTmp != null && ingestTmp != null && !finalTmp.equals(ingestTmp)) {
                try { Files.deleteIfExists(ingestTmp); } catch (IOException ignored) {}
            }
        }
    }

    /**
     * Reads from an InputStream into a bounded temporary file, aborting immediately if
     * the stream exceeds maxFileSizeBytes, then validates & computes SHA-256.
     */
    public ValidatedFile validateStream(InputStream in, String originalFilename) {
        Path tmp = null;
        try {
            tmp = Files.createTempFile("samanvay-upload-", ".bin");
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            long total = 0;
            byte[] buf = new byte[8192];
            try (OutputStream out = Files.newOutputStream(tmp)) {
                int read;
                while ((read = in.read(buf)) != -1) {
                    total += read;
                    if (total > maxFileSizeBytes) {
                        throw new InvalidFileException("File exceeds maximum allowed size of " + (maxFileSizeBytes / (1024 * 1024)) + " MB.");
                    }
                    md.update(buf, 0, read);
                    out.write(buf, 0, read);
                }
            }
            if (total == 0) {
                throw new InvalidFileException("Empty files are not allowed.");
            }
            byte[] content = Files.readAllBytes(tmp);
            return validateInternal(content, originalFilename, tmp);
        } catch (InvalidFileException e) {
            throw e;
        } catch (NoSuchAlgorithmException | IOException e) {
            throw new InvalidFileException("Failed to read uploaded file safely.");
        } finally {
            if (tmp != null) {
                try { Files.deleteIfExists(tmp); } catch (IOException ignored) {}
            }
        }
    }

    public ValidatedFile validate(byte[] content, String originalFilename) {
        if (content == null || content.length == 0) {
            throw new InvalidFileException("Empty files are not allowed.");
        }
        if (content.length > maxFileSizeBytes) {
            throw new InvalidFileException("File exceeds maximum allowed size of " + (maxFileSizeBytes / (1024 * 1024)) + " MB.");
        }
        return validateInternal(content, originalFilename, null);
    }

    private ValidatedFile validateInternal(byte[] content, String originalFilename, Path existingTmp) {
        String sanitized = sanitizeFilename(originalFilename);
        String detectedMime;
        byte[] finalBytes = content;

        if (startsWith(content, PDF_MAGIC)) {
            validatePdfWithPdfBox(content, existingTmp);
            detectedMime = "application/pdf";
        } else if (startsWith(content, PNG_MAGIC)) {
            finalBytes = validateAndReencodeImage(content, "png", "PNG");
            detectedMime = "image/png";
        } else if (startsWith(content, JPEG_MAGIC)) {
            finalBytes = validateAndReencodeImage(content, "jpg", "JPEG");
            detectedMime = "image/jpeg";
        } else {
            throw new InvalidFileException("Unsupported or spoofed file format. Only valid PDF, JPEG, and PNG files are accepted.");
        }

        // Reject common HTML/polyglot markers inside final payload
        String raw = new String(finalBytes, StandardCharsets.ISO_8859_1).toLowerCase();
        if (raw.contains("<html") || raw.contains("<!doctype html")) {
            throw new InvalidFileException("Rejected polyglot or active HTML content.");
        }

        String sha256 = sha256Hex(finalBytes);
        return new ValidatedFile(detectedMime, sanitized, finalBytes.length, sha256, finalBytes);
    }

    private void validatePdfWithPdfBox(byte[] content, Path existingTmp) {
        Path tmp = existingTmp;
        boolean createdTmp = false;
        try {
            if (tmp == null) {
                tmp = Files.createTempFile("samanvay-pdf-", ".pdf");
                Files.write(tmp, content);
                createdTmp = true;
            }
            try (PDDocument doc = Loader.loadPDF(tmp.toFile())) {
                if (doc.isEncrypted()) {
                    throw new InvalidFileException("Encrypted or password-protected PDF files are not supported.");
                }
                int pages = doc.getNumberOfPages();
                if (pages <= 0) {
                    throw new InvalidFileException("Malformed PDF file: contains zero pages.");
                }
                if (pages > maxPdfPages) {
                    throw new InvalidFileException("PDF exceeds maximum allowed page count (" + maxPdfPages + ").");
                }
                PDDocumentCatalog catalog = doc.getDocumentCatalog();
                if (catalog != null) {
                    // Reject embedded files & JS via PDFBox object model
                    PDDocumentNameDictionary names = catalog.getNames();
                    if (names != null) {
                        if (names.getJavaScript() != null) {
                            throw new InvalidFileException("PDF contains JavaScript active content and was rejected.");
                        }
                        if (names.getEmbeddedFiles() != null) {
                            throw new InvalidFileException("PDF contains embedded files and was rejected.");
                        }
                    }
                    COSDictionary catDict = catalog.getCOSObject();
                    if (catDict.containsKey(COSName.OPEN_ACTION) || catDict.containsKey(COSName.AA)) {
                        throw new InvalidFileException("PDF contains automatic open/additional actions and was rejected.");
                    }
                    if (catalog.getAcroForm() != null && catalog.getAcroForm().hasXFA()) {
                        throw new InvalidFileException("PDF contains dynamic XFA forms and was rejected.");
                    }
                    // Scan indirect COS objects for /JS, /JavaScript, /Launch, /RichMedia
                    if (containsDangerousCosDictionary(catDict, 0)) {
                        throw new InvalidFileException("PDF contains prohibited active-content dictionary entries.");
                    }
                }
                // Secondary raw marker check for obfuscated action entries
                String text = new String(content, StandardCharsets.ISO_8859_1);
                if (text.contains("/JavaScript") || text.contains("/Launch") || text.contains("/EmbeddedFile") || text.contains("/RichMedia")) {
                    throw new InvalidFileException("PDF contains prohibited active-content markers and was rejected.");
                }
            }
        } catch (InvalidFileException e) {
            throw e;
        } catch (Exception e) {
            throw new InvalidFileException("Malformed or unsupported PDF structure.");
        } finally {
            if (createdTmp && tmp != null) {
                try { Files.deleteIfExists(tmp); } catch (IOException ignored) {}
            }
        }
    }

    private boolean containsDangerousCosDictionary(COSDictionary dict, int depth) {
        if (dict == null || depth > 6) return false;
        for (COSName key : dict.keySet()) {
            String n = key.getName();
            if ("JS".equals(n) || "JavaScript".equals(n) || "Launch".equals(n)
                    || "EmbeddedFile".equals(n) || "RichMedia".equals(n) || "SubmitForm".equals(n)) {
                return true;
            }
            var val = dict.getDictionaryObject(key);
            if (val instanceof COSDictionary child && containsDangerousCosDictionary(child, depth + 1)) {
                return true;
            }
            if (val instanceof COSArray arr) {
                for (int i = 0; i < Math.min(arr.size(), 32); i++) {
                    var item = arr.getObject(i);
                    if (item instanceof COSDictionary child && containsDangerousCosDictionary(child, depth + 1)) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    private byte[] validateAndReencodeImage(byte[] content, String formatName, String label) {
        try (ImageInputStream iis = ImageIO.createImageInputStream(new ByteArrayInputStream(content))) {
            if (iis == null) {
                throw new InvalidFileException("Malformed or unreadable " + label + " image stream.");
            }
            Iterator<ImageReader> readers = ImageIO.getImageReaders(iis);
            if (!readers.hasNext()) {
                throw new InvalidFileException("Unsupported or malformed " + label + " image.");
            }
            ImageReader reader = readers.next();
            try {
                reader.setInput(iis, true, true);
                // Enforce dimensions & pixel count BEFORE full pixel decompression!
                int width = reader.getWidth(0);
                int height = reader.getHeight(0);
                if (width <= 0 || height <= 0) {
                    throw new InvalidFileException("Invalid " + label + " image dimensions.");
                }
                if (width > maxImageDimension || height > maxImageDimension) {
                    throw new InvalidFileException(label + " image dimensions exceed maximum allowed " + maxImageDimension + "x" + maxImageDimension + ".");
                }
                long pixels = (long) width * (long) height;
                if (pixels > maxImagePixels) {
                    throw new InvalidFileException(label + " image exceeds maximum allowed pixel count (" + maxImagePixels + ").");
                }

                BufferedImage img = reader.read(0);
                if (img == null) {
                    throw new InvalidFileException("Failed to decode " + label + " image.");
                }

                // Re-encode to strip trailing polyglot bytes & unsafe metadata chunks
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                BufferedImage safe = "jpg".equals(formatName)
                        ? new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB)
                        : img;
                if ("jpg".equals(formatName)) {
                    var g = safe.createGraphics();
                    g.drawImage(img, 0, 0, null);
                    g.dispose();
                }
                if (!ImageIO.write(safe, formatName, out)) {
                    throw new InvalidFileException("Failed to re-encode " + label + " image safely.");
                }
                return out.toByteArray();
            } finally {
                reader.dispose();
            }
        } catch (InvalidFileException e) {
            throw e;
        } catch (Exception e) {
            throw new InvalidFileException("Failed to decode " + label + " image safely.");
        }
    }

    private void validatePdfFileWithPdfBox(Path pdfFile) {
        try (PDDocument doc = Loader.loadPDF(pdfFile.toFile())) {
            if (doc.isEncrypted()) {
                throw new InvalidFileException("Encrypted or password-protected PDF files are not supported.");
            }
            int pages = doc.getNumberOfPages();
            if (pages <= 0) {
                throw new InvalidFileException("Malformed PDF file: contains zero pages.");
            }
            if (pages > maxPdfPages) {
                throw new InvalidFileException("PDF exceeds maximum allowed page count (" + maxPdfPages + ").");
            }
            PDDocumentCatalog catalog = doc.getDocumentCatalog();
            if (catalog != null) {
                PDDocumentNameDictionary names = catalog.getNames();
                if (names != null) {
                    if (names.getJavaScript() != null) {
                        throw new InvalidFileException("PDF contains JavaScript active content and was rejected.");
                    }
                    if (names.getEmbeddedFiles() != null) {
                        throw new InvalidFileException("PDF contains embedded files and was rejected.");
                    }
                }
                COSDictionary catDict = catalog.getCOSObject();
                if (catDict.containsKey(COSName.OPEN_ACTION) || catDict.containsKey(COSName.AA)) {
                    throw new InvalidFileException("PDF contains automatic open/additional actions and was rejected.");
                }
                if (catalog.getAcroForm() != null && catalog.getAcroForm().hasXFA()) {
                    throw new InvalidFileException("PDF contains dynamic XFA forms and was rejected.");
                }
                if (containsDangerousCosDictionary(catDict, 0)) {
                    throw new InvalidFileException("PDF contains prohibited active-content dictionary entries.");
                }
            }
            if (fileContainsAnyMarker(pdfFile, "/JavaScript", "/Launch", "/EmbeddedFile", "/RichMedia")) {
                throw new InvalidFileException("PDF contains prohibited active-content markers and was rejected.");
            }
        } catch (InvalidFileException e) {
            throw e;
        } catch (Exception e) {
            throw new InvalidFileException("Malformed or unsupported PDF structure.");
        }
    }

    private Path validateAndReencodeImageFile(Path sourceFile, String formatName, String label) {
        Path outTmp = null;
        boolean ok = false;
        try (ImageInputStream iis = ImageIO.createImageInputStream(sourceFile.toFile())) {
            if (iis == null) {
                throw new InvalidFileException("Malformed or unreadable " + label + " image stream.");
            }
            Iterator<ImageReader> readers = ImageIO.getImageReaders(iis);
            if (!readers.hasNext()) {
                throw new InvalidFileException("Unsupported or malformed " + label + " image.");
            }
            ImageReader reader = readers.next();
            try {
                reader.setInput(iis, true, true);
                int width = reader.getWidth(0);
                int height = reader.getHeight(0);
                if (width <= 0 || height <= 0) {
                    throw new InvalidFileException("Invalid " + label + " image dimensions.");
                }
                if (width > maxImageDimension || height > maxImageDimension) {
                    throw new InvalidFileException(label + " image dimensions exceed maximum allowed " + maxImageDimension + "x" + maxImageDimension + ".");
                }
                long pixels = (long) width * (long) height;
                if (pixels > maxImagePixels) {
                    throw new InvalidFileException(label + " image exceeds maximum allowed pixel count (" + maxImagePixels + ").");
                }
                BufferedImage img = reader.read(0);
                if (img == null) {
                    throw new InvalidFileException("Failed to decode " + label + " image.");
                }
                BufferedImage safe = "jpg".equals(formatName)
                        ? new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB)
                        : img;
                if ("jpg".equals(formatName)) {
                    var g = safe.createGraphics();
                    g.drawImage(img, 0, 0, null);
                    g.dispose();
                }
                outTmp = Files.createTempFile("samanvay-img-", "." + formatName);
                try (OutputStream out = Files.newOutputStream(outTmp)) {
                    if (!ImageIO.write(safe, formatName, out)) {
                        throw new InvalidFileException("Failed to re-encode " + label + " image safely.");
                    }
                }
                ok = true;
                return outTmp;
            } finally {
                reader.dispose();
            }
        } catch (InvalidFileException e) {
            throw e;
        } catch (Exception e) {
            throw new InvalidFileException("Failed to decode " + label + " image safely.");
        } finally {
            if (!ok && outTmp != null) {
                try { Files.deleteIfExists(outTmp); } catch (IOException ignored) {}
            }
        }
    }

    private boolean containsHtmlPolyglotMarker(Path file) throws IOException {
        return fileContainsAnyMarkerLower(file, "<html", "<!doctype html");
    }

    private boolean fileContainsAnyMarker(Path file, String... markers) throws IOException {
        byte[] buf = new byte[8192];
        String tail = "";
        try (InputStream is = Files.newInputStream(file)) {
            int read;
            while ((read = is.read(buf)) != -1) {
                String chunk = tail + new String(buf, 0, read, StandardCharsets.ISO_8859_1);
                for (String m : markers) {
                    if (chunk.contains(m)) return true;
                }
                int keep = Math.min(chunk.length(), 64);
                tail = chunk.substring(chunk.length() - keep);
            }
        }
        return false;
    }

    private boolean fileContainsAnyMarkerLower(Path file, String... markers) throws IOException {
        byte[] buf = new byte[8192];
        String tail = "";
        try (InputStream is = Files.newInputStream(file)) {
            int read;
            while ((read = is.read(buf)) != -1) {
                String chunk = (tail + new String(buf, 0, read, StandardCharsets.ISO_8859_1)).toLowerCase();
                for (String m : markers) {
                    if (chunk.contains(m)) return true;
                }
                int keep = Math.min(chunk.length(), 64);
                tail = chunk.substring(chunk.length() - keep);
            }
        }
        return false;
    }

    public static String sanitizeFilename(String raw) {
        if (raw == null || raw.isBlank()) return "document";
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

    public static String sha256Hex(InputStream in) throws IOException {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            DigestInputStream dis = new DigestInputStream(in, md);
            byte[] buf = new byte[8192];
            while (dis.read(buf) != -1) { /* digest */ }
            return HexFormat.of().formatHex(md.digest());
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
