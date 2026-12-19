package ai.samanvay.rag.service;

import ai.samanvay.common.util.IdGenerator;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.annotation.PostConstruct;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Stream;

@Service
public class PdfStorageAndIngestService {

    public record StoredChunk(String chunkId, int pageNumber, String title, String content) {}

    public record StoredPdfManifest(
            String id,
            String title,
            String originalFilename,
            String storedFilename,
            long sizeBytes,
            int pageCount,
            int chunkCount,
            String domain,
            String department,
            String uploadedAt,
            List<StoredChunk> chunks
    ) {
        public Map<String, Object> toSummaryMap() {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", id);
            m.put("title", title);
            m.put("originalFilename", originalFilename);
            m.put("storedFilename", storedFilename);
            m.put("sizeBytes", sizeBytes);
            m.put("pageCount", pageCount);
            m.put("chunkCount", chunkCount);
            m.put("domain", domain);
            m.put("department", department);
            m.put("uploadedAt", uploadedAt);
            m.put("sourceType", "uploaded_pdf");
            m.put("downloadUrl", "/api/rag/documents/" + id + "/file");
            return m;
        }
    }

    private static final int CHUNK_SIZE = 800;
    private static final int CHUNK_OVERLAP = 150;

    private final KnowledgeIndexService indexService;
    private final ChromaVectorClient chromaClient;
    private final ObjectMapper objectMapper;
    private final Path uploadRoot;
    private final Path pdfDir;
    private final Path manifestDir;
    private final Map<String, StoredPdfManifest> manifests = new ConcurrentHashMap<>();

    public PdfStorageAndIngestService(
            KnowledgeIndexService indexService,
            ChromaVectorClient chromaClient,
            ObjectMapper objectMapper,
            @Value("${samanvay.rag-upload-dir:../knowledge/uploads}") String uploadDir) {
        this.indexService = indexService;
        this.chromaClient = chromaClient;
        this.objectMapper = objectMapper;
        this.uploadRoot = resolveUploadRoot(uploadDir, indexService.getKnowledgeRoot());
        this.pdfDir = this.uploadRoot.resolve("pdfs");
        this.manifestDir = this.uploadRoot.resolve("index");
    }

    private Path resolveUploadRoot(String uploadDir, Path knowledgeRoot) {
        Path configured = Paths.get(uploadDir);
        if (configured.isAbsolute()) {
            return configured.normalize();
        }
        Path candidate = knowledgeRoot.resolve("uploads").toAbsolutePath().normalize();
        if (uploadDir.endsWith("knowledge/uploads") || uploadDir.endsWith("knowledge\\uploads")) {
            return candidate;
        }
        return configured.toAbsolutePath().normalize();
    }

    @PostConstruct
    public void init() {
        ensureDirectories();
        loadPersistedDocuments();
    }

    private void ensureDirectories() {
        try {
            Files.createDirectories(pdfDir);
            Files.createDirectories(manifestDir);
        } catch (IOException e) {
            throw new IllegalStateException("Failed to initialize RAG upload directories at " + uploadRoot, e);
        }
    }

    public void loadPersistedDocuments() {
        ensureDirectories();
        if (!Files.exists(manifestDir)) return;
        try (Stream<Path> files = Files.list(manifestDir)) {
            files.filter(p -> p.toString().endsWith(".json"))
                    .sorted()
                    .forEach(this::loadManifestFile);
        } catch (IOException ignored) {}
    }

    private void loadManifestFile(Path manifestPath) {
        try {
            StoredPdfManifest manifest = objectMapper.readValue(manifestPath.toFile(), StoredPdfManifest.class);
            manifests.put(manifest.id(), manifest);
            indexService.addOrReplaceDocument(toKnowledgeDoc(manifest));
        } catch (IOException ignored) {}
    }

    public Map<String, Object> ingestPdf(MultipartFile file, String title, String domain, String department) throws IOException {
        if (file == null || file.isEmpty()) {
            throw new IllegalArgumentException("PDF file is empty or missing.");
        }
        String originalName = Optional.ofNullable(file.getOriginalFilename()).orElse("document.pdf").trim();
        String contentType = Optional.ofNullable(file.getContentType()).orElse("").toLowerCase();
        boolean isPdf = originalName.toLowerCase().endsWith(".pdf") || contentType.contains("pdf");
        if (!isPdf) {
            throw new IllegalArgumentException("Only PDF files (.pdf) are supported for RAG ingestion.");
        }

        byte[] bytes = file.getBytes();
        if (bytes.length < 5 || bytes[0] != '%' || bytes[1] != 'P' || bytes[2] != 'D' || bytes[3] != 'F') {
            throw new IllegalArgumentException("Uploaded file is not a valid PDF document.");
        }

        ensureDirectories();
        String docId = "PDF-" + System.currentTimeMillis() + "-" + UUID.randomUUID().toString().substring(0, 6).toUpperCase();
        String safeFilename = sanitizeFilename(originalName);
        String storedFilename = docId + "_" + safeFilename;
        Path storedPdfPath = pdfDir.resolve(storedFilename).normalize();
        if (!storedPdfPath.startsWith(pdfDir)) {
            throw new IllegalArgumentException("Invalid file path.");
        }

        // Persist raw PDF file to disk
        Files.write(storedPdfPath, bytes, StandardOpenOption.CREATE_NEW);

        int pageCount;
        List<StoredChunk> chunks;
        try {
            ExtractedPdf extracted = extractAndChunkPdf(bytes, docId);
            pageCount = extracted.pageCount();
            chunks = extracted.chunks();
        } catch (Exception e) {
            Files.deleteIfExists(storedPdfPath);
            throw new IOException("Failed to extract text from PDF: " + e.getMessage(), e);
        }

        String resolvedTitle = (title != null && !title.isBlank())
                ? title.trim()
                : safeFilename.replaceAll("(?i)\\.pdf$", "").replaceAll("[_-]+", " ").trim();
        String resolvedDomain = (domain != null && !domain.isBlank()) ? domain.trim() : "uploaded_pdf";
        String resolvedDepartment = (department != null && !department.isBlank()) ? department.trim() : "User Knowledge Upload";

        StoredPdfManifest manifest = new StoredPdfManifest(
                docId,
                resolvedTitle,
                originalName,
                storedFilename,
                bytes.length,
                pageCount,
                chunks.size(),
                resolvedDomain,
                resolvedDepartment,
                IdGenerator.nowIso(),
                chunks
        );

        Path manifestPath = manifestDir.resolve(docId + ".json").normalize();
        objectMapper.writerWithDefaultPrettyPrinter().writeValue(manifestPath.toFile(), manifest);

        manifests.put(docId, manifest);
        indexService.addOrReplaceDocument(toKnowledgeDoc(manifest));

        // Upsert embeddings into ChromaDB (gracefully degrades to local index if offline)
        Map<String, Object> vectorResult = upsertManifestToChroma(manifest);

        Map<String, Object> response = new LinkedHashMap<>(manifest.toSummaryMap());
        boolean vectorIndexed = Boolean.TRUE.equals(vectorResult.get("ok"));
        response.put("vectorIndexed", vectorIndexed);
        response.put("vectorStore", vectorIndexed ? "ChromaDB" : "LocalFallback");
        if (vectorIndexed) {
            response.put("embeddingBackend", vectorResult.getOrDefault("embeddingBackend", "default"));
            response.put("embeddingModel", vectorResult.getOrDefault("embeddingModel", "all-MiniLM-L6-v2"));
            response.put("collection", vectorResult.getOrDefault("collection", ""));
        } else if (vectorResult.get("error") != null) {
            response.put("vectorError", vectorResult.get("error"));
        }
        response.put("status", chunks.isEmpty() ? "STORED_NO_TEXT" : "INDEXED");
        response.put("message", chunks.isEmpty()
                ? "PDF stored on disk, but no selectable text was found (it may be a scanned image PDF)."
                : vectorIndexed
                ? "PDF stored on disk and embedded into ChromaDB (" + chunks.size() + " chunks across " + pageCount + " pages using " + vectorResult.getOrDefault("embeddingModel", "default") + ")."
                : "PDF stored and indexed into the local RAG index (" + chunks.size() + " chunks across " + pageCount + " pages). ChromaDB offline.");
        return response;
    }

    public List<Map<String, Object>> listStoredDocuments() {
        return manifests.values().stream()
                .sorted(Comparator.comparing(StoredPdfManifest::uploadedAt).reversed())
                .map(StoredPdfManifest::toSummaryMap)
                .toList();
    }

    public Optional<StoredPdfManifest> getManifest(String docId) {
        return Optional.ofNullable(manifests.get(docId));
    }

    public Optional<Path> getStoredPdfPath(String docId) {
        StoredPdfManifest manifest = manifests.get(docId);
        if (manifest == null) return Optional.empty();
        Path pdfPath = pdfDir.resolve(manifest.storedFilename()).normalize();
        if (!pdfPath.startsWith(pdfDir) || !Files.exists(pdfPath)) return Optional.empty();
        return Optional.of(pdfPath);
    }

    public boolean deleteDocument(String docId) {
        StoredPdfManifest removed = manifests.remove(docId);
        if (removed == null) return false;
        indexService.removeDocumentById(docId);
        chromaClient.deleteDocument(docId);
        try {
            Files.deleteIfExists(pdfDir.resolve(removed.storedFilename()).normalize());
        } catch (IOException ignored) {}
        try {
            Files.deleteIfExists(manifestDir.resolve(docId + ".json").normalize());
        } catch (IOException ignored) {}
        return true;
    }

    private Map<String, Object> upsertManifestToChroma(StoredPdfManifest manifest) {
        if (manifest.chunks().isEmpty()) {
            return Map.of("ok", true, "upserted", 0);
        }
        List<Map<String, Object>> payloadChunks = new ArrayList<>();
        for (StoredChunk c : manifest.chunks()) {
            Map<String, Object> meta = new LinkedHashMap<>();
            meta.put("docId", manifest.id());
            meta.put("title", manifest.title());
            meta.put("document", "uploads/pdfs/" + manifest.storedFilename());
            meta.put("filename", manifest.originalFilename());
            meta.put("section", c.title());
            meta.put("pageNumber", c.pageNumber());
            meta.put("domain", manifest.domain());
            meta.put("department", manifest.department());
            meta.put("sourceType", "uploaded_pdf");
            meta.put("downloadUrl", "/api/rag/documents/" + manifest.id() + "/file");

            Map<String, Object> item = new LinkedHashMap<>();
            item.put("chunkId", c.chunkId());
            item.put("text", c.content());
            item.put("metadata", meta);
            payloadChunks.add(item);
        }
        return chromaClient.upsertDocument(manifest.id(), payloadChunks);
    }

    private record ExtractedPdf(int pageCount, List<StoredChunk> chunks) {}

    private ExtractedPdf extractAndChunkPdf(byte[] bytes, String docId) throws IOException {
        List<StoredChunk> chunks = new ArrayList<>();
        try (PDDocument document = Loader.loadPDF(bytes)) {
            int pageCount = document.getNumberOfPages();
            PDFTextStripper stripper = new PDFTextStripper();
            stripper.setSortByPosition(true);

            int chunkCounter = 1;
            for (int page = 1; page <= pageCount; page++) {
                stripper.setStartPage(page);
                stripper.setEndPage(page);
                String rawText = stripper.getText(document);
                if (rawText == null) continue;
                String normalized = rawText.replaceAll("\\r\\n?", "\n")
                        .replaceAll("[ \\t]+", " ")
                        .replaceAll("\\n{3,}", "\n\n")
                        .trim();
                if (normalized.isEmpty()) continue;

                List<String> pageChunks = splitIntoChunks(normalized, CHUNK_SIZE, CHUNK_OVERLAP);
                for (int i = 0; i < pageChunks.size(); i++) {
                    String sectionTitle = pageChunks.size() == 1
                            ? "Page " + page
                            : "Page " + page + " (Part " + (i + 1) + ")";
                    chunks.add(new StoredChunk(
                            docId + "-C" + chunkCounter++,
                            page,
                            sectionTitle,
                            pageChunks.get(i)
                    ));
                }
            }
            return new ExtractedPdf(pageCount, chunks);
        }
    }

    private List<String> splitIntoChunks(String text, int chunkSize, int overlap) {
        if (text.length() <= chunkSize) {
            return List.of(text);
        }
        List<String> result = new ArrayList<>();
        int start = 0;
        while (start < text.length()) {
            int end = Math.min(text.length(), start + chunkSize);
            if (end < text.length()) {
                int breakIdx = Math.max(text.lastIndexOf("\n\n", end), text.lastIndexOf(". ", end));
                if (breakIdx > start + (chunkSize / 2)) {
                    end = breakIdx + 1;
                }
            }
            String chunk = text.substring(start, end).trim();
            if (!chunk.isEmpty()) {
                result.add(chunk);
            }
            if (end >= text.length()) break;
            start = Math.max(start + 1, end - overlap);
        }
        return result;
    }

    private KnowledgeIndexService.KnowledgeDoc toKnowledgeDoc(StoredPdfManifest manifest) {
        Map<String, String> metadata = new LinkedHashMap<>();
        metadata.put("domain", manifest.domain());
        metadata.put("service", "uploaded_knowledge_pdf");
        metadata.put("department", manifest.department());
        metadata.put("sourceType", "uploaded_pdf");
        metadata.put("pageCount", String.valueOf(manifest.pageCount()));
        metadata.put("uploadedAt", manifest.uploadedAt());
        metadata.put("downloadUrl", "/api/rag/documents/" + manifest.id() + "/file");

        List<KnowledgeIndexService.Section> sections = manifest.chunks().stream()
                .map(c -> new KnowledgeIndexService.Section(c.title(), c.content()))
                .toList();

        String body = manifest.chunks().stream()
                .map(StoredChunk::content)
                .reduce("", (a, b) -> a.isEmpty() ? b : a + "\n\n" + b);

        return new KnowledgeIndexService.KnowledgeDoc(
                manifest.id(),
                "uploads/pdfs/" + manifest.storedFilename(),
                manifest.originalFilename(),
                manifest.title(),
                metadata,
                body,
                sections
        );
    }

    private String sanitizeFilename(String filename) {
        String base = Paths.get(filename).getFileName().toString();
        String cleaned = base.replaceAll("[^a-zA-Z0-9._-]", "_");
        return cleaned.isBlank() ? "document.pdf" : cleaned;
    }
}
