package ai.samanvay.rag.service;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

@Service
public class KnowledgeIndexService {

    public record Section(String title, String content) {}
    public record KnowledgeDoc(String id, String relativePath, String filename, String title,
                               Map<String, String> metadata, String body, List<Section> sections) {}
    public record ScoredSection(int score, String document, String title, String section,
                                String snippet, Map<String, String> metadata) {}

    private static final Set<String> STOP_WORDS = Set.of(
            "how", "what", "where", "when", "which", "why", "who", "for", "the", "and", "are",
            "can", "with", "this", "that", "from", "have", "need", "want", "tell", "about",
            "give", "please", "does", "will", "would", "should", "could", "apply", "get"
    );

    private static final Pattern FRONTMATTER_PATTERN = Pattern.compile("^---\\r?\\n([\\s\\S]*?)\\r?\\n---\\r?\\n([\\s\\S]*)$");
    private static final Pattern H1_PATTERN = Pattern.compile("^#\\s+(.+)$", Pattern.MULTILINE);
    private static final Pattern H2_PATTERN = Pattern.compile("^##\\s+(.+)$", Pattern.MULTILINE);

    private final Path knowledgeRoot;
    private volatile CopyOnWriteArrayList<KnowledgeDoc> cachedDocs;

    public KnowledgeIndexService(@Value("${samanvay.knowledge-dir:../knowledge}") String knowledgeDir) {
        Path p = Paths.get(knowledgeDir).toAbsolutePath().normalize();
        if (!Files.exists(p)) {
            Path alt = Paths.get("knowledge").toAbsolutePath().normalize();
            if (Files.exists(alt)) p = alt;
            else {
                Path parentAlt = Paths.get("../../knowledge").toAbsolutePath().normalize();
                if (Files.exists(parentAlt)) p = parentAlt;
            }
        }
        this.knowledgeRoot = p;
    }

    public Path getKnowledgeRoot() {
        return knowledgeRoot;
    }

    public List<KnowledgeDoc> getKnowledgeIndex() {
        if (cachedDocs == null) {
            synchronized (this) {
                if (cachedDocs == null) {
                    cachedDocs = new CopyOnWriteArrayList<>(loadAllDocuments());
                }
            }
        }
        return cachedDocs;
    }

    public void addOrReplaceDocument(KnowledgeDoc doc) {
        if (doc == null || doc.id() == null) return;
        getKnowledgeIndex(); // ensure markdown docs are initialized
        synchronized (this) {
            cachedDocs.removeIf(d -> doc.id().equals(d.id()));
            cachedDocs.add(doc);
        }
    }

    public boolean removeDocumentById(String docId) {
        if (docId == null || docId.isBlank()) return false;
        getKnowledgeIndex();
        synchronized (this) {
            return cachedDocs.removeIf(d -> docId.equals(d.id()));
        }
    }

    private List<KnowledgeDoc> loadAllDocuments() {
        List<KnowledgeDoc> docs = new ArrayList<>();
        if (!Files.exists(knowledgeRoot)) return docs;

        try (Stream<Path> walk = Files.walk(knowledgeRoot)) {
            List<Path> mdFiles = walk.filter(Files::isRegularFile)
                    .filter(p -> p.toString().endsWith(".md"))
                    .sorted()
                    .toList();
            for (Path file : mdFiles) {
                String content = Files.readString(file, StandardCharsets.UTF_8);
                String relPath = knowledgeRoot.relativize(file).toString().replace("\\", "/");
                String filename = file.getFileName().toString();

                Map<String, String> metadata = new LinkedHashMap<>();
                String body = content;
                Matcher fm = FRONTMATTER_PATTERN.matcher(content);
                if (fm.matches()) {
                    body = fm.group(2);
                    for (String line : fm.group(1).split("\\r?\\n")) {
                        int idx = line.indexOf(':');
                        if (idx > 0) {
                            metadata.put(line.substring(0, idx).trim(), line.substring(idx + 1).trim());
                        }
                    }
                }

                Matcher h1 = H1_PATTERN.matcher(body);
                String title = h1.find()
                        ? h1.group(1).replaceAll("(?i)\\(DEMO.*?\\)", "").trim()
                        : filename.replace(".md", "");

                String[] rawSections = body.split("\\n(?=##\\s+)");
                List<Section> sections = new ArrayList<>();
                for (String sec : rawSections) {
                    Matcher h2 = H2_PATTERN.matcher(sec);
                    String secTitle = h2.find() ? h2.group(1).trim() : "General";
                    sections.add(new Section(secTitle, sec.trim()));
                }

                docs.add(new KnowledgeDoc("DOC-" + (docs.size() + 1), relPath, filename, title, metadata, body, sections));
            }
        } catch (IOException ignored) {}
        return docs;
    }

    public List<ScoredSection> searchLocalIndex(String query, int limit) {
        if (query == null || query.isBlank()) return List.of();
        List<String> terms = Arrays.stream(query.toLowerCase().replaceAll("[^a-z0-9\\s]", " ").split("\\s+"))
                .filter(t -> t.length() > 2 && !STOP_WORDS.contains(t))
                .distinct()
                .toList();
        if (terms.isEmpty()) return List.of();

        List<ScoredSection> scored = new ArrayList<>();
        for (KnowledgeDoc doc : getKnowledgeIndex()) {
            String titleLower = doc.title().toLowerCase();
            String metaLower = doc.metadata().toString().toLowerCase();
            for (Section sec : doc.sections()) {
                String secTitleLower = sec.title().toLowerCase();
                String secContentLower = sec.content().toLowerCase();
                String haystack = titleLower + " " + secTitleLower + " " + secContentLower + " " + metaLower;
                int score = 0;
                int matched = 0;
                for (String term : terms) {
                    if (haystack.contains(term)) {
                        matched++;
                        if (titleLower.contains(term)) score += 6;
                        if (secTitleLower.contains(term)) score += 4;
                        int tf = Math.min(4, countOccurrences(secContentLower, term));
                        score += 2 + tf;
                    }
                }
                if (score >= 4 && matched > 0) {
                    Map<String, String> meta = new LinkedHashMap<>(doc.metadata());
                    meta.put("filename", doc.filename());
                    meta.put("docId", doc.id());
                    scored.add(new ScoredSection(score, doc.relativePath(), doc.title(), sec.title(), sec.content(), meta));
                }
            }
        }
        scored.sort((a, b) -> Integer.compare(b.score(), a.score()));
        return scored.stream().limit(Math.max(1, limit)).toList();
    }

    private int countOccurrences(String text, String term) {
        int count = 0;
        int idx = 0;
        while ((idx = text.indexOf(term, idx)) != -1) {
            count++;
            idx += term.length();
        }
        return count;
    }
}
