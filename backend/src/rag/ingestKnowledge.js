// Ingestion & Knowledge Indexer
// Reads markdown files under knowledge/, extracts frontmatter metadata, and builds searchable chunks.

import fs from "fs";
import path from "path";
import { fileURLToPath } from "url";

const __filename = fileURLToPath(import.meta.url);
const __dirname = path.dirname(__filename);
const KNOWLEDGE_ROOT = path.resolve(__dirname, "../../../knowledge");

export function parseFrontmatter(content) {
  const match = content.match(/^---\r?\n([\s\S]*?)\r?\n---\r?\n([\s\S]*)$/);
  if (!match) {
    return { metadata: {}, body: content };
  }

  const rawMeta = match[1];
  const body = match[2];
  const metadata = {};

  rawMeta.split(/\r?\n/).forEach((line) => {
    const colonIdx = line.indexOf(":");
    if (colonIdx > 0) {
      const key = line.slice(0, colonIdx).trim();
      const val = line.slice(colonIdx + 1).trim();
      metadata[key] = val;
    }
  });

  return { metadata, body };
}

export function loadAllKnowledgeDocuments() {
  const documents = [];

  function scanDir(dir) {
    if (!fs.existsSync(dir)) return;
    const entries = fs.readdirSync(dir, { withFileTypes: true });

    for (const entry of entries) {
      const fullPath = path.join(dir, entry.name);
      if (entry.isDirectory()) {
        scanDir(fullPath);
      } else if (entry.isFile() && entry.name.endsWith(".md")) {
        const relativePath = path.relative(KNOWLEDGE_ROOT, fullPath).replace(/\\/g, "/");
        const fileContent = fs.readFileSync(fullPath, "utf-8");
        const { metadata, body } = parseFrontmatter(fileContent);

        // Extract title
        const titleMatch = body.match(/^#\s+(.+)$/m);
        const title = titleMatch ? titleMatch[1].replace(/\(DEMO.*?\)/i, "").trim() : entry.name.replace(".md", "");

        // Extract sections
        const rawSections = body.split(/\n(?=##\s+)/);
        const sections = rawSections.map((sec) => {
          const secTitleMatch = sec.match(/^##\s+(.+)$/m);
          return {
            title: secTitleMatch ? secTitleMatch[1].trim() : "General",
            content: sec.trim(),
          };
        });

        documents.push({
          id: `DOC-${documents.length + 1}`,
          relativePath,
          filename: entry.name,
          title,
          metadata,
          body,
          sections,
          fullPath,
        });
      }
    }
  }

  scanDir(KNOWLEDGE_ROOT);
  return documents;
}

// In-memory structured knowledge cache
let cachedDocuments = null;

export function getKnowledgeIndex() {
  if (!cachedDocuments) {
    cachedDocuments = loadAllKnowledgeDocuments();
  }
  return cachedDocuments;
}

const STOP_WORDS = new Set([
  "how", "what", "where", "when", "which", "why", "who", "for", "the", "and", "are",
  "can", "with", "this", "that", "from", "have", "need", "want", "tell", "about",
  "give", "please", "does", "will", "would", "should", "could", "apply", "get"
]);

export function searchLocalIndex(query, options = {}) {
  const docs = getKnowledgeIndex();
  const limit = options.limit || 4;
  const qTerms = query
    .toLowerCase()
    .replace(/[^a-z0-9\s]/g, " ")
    .split(/\s+/)
    .filter((t) => t.length > 2 && !STOP_WORDS.has(t));

  if (qTerms.length === 0) {
    return [];
  }

  const scoredSections = [];

  for (const doc of docs) {
    for (const sec of doc.sections) {
      const text = `${doc.title} ${sec.title} ${sec.content} ${JSON.stringify(doc.metadata)}`.toLowerCase();
      let score = 0;
      let matchedTerms = 0;

      for (const term of qTerms) {
        if (text.includes(term)) {
          matchedTerms++;
          if (doc.title.toLowerCase().includes(term)) score += 6;
          if (sec.title.toLowerCase().includes(term)) score += 4;
          score += 2;
        }
      }

      // Require meaningful match score
      if (score >= 4 && matchedTerms > 0) {
        scoredSections.push({
          score,
          document: doc.relativePath,
          title: doc.title,
          section: sec.title,
          snippet: sec.content,
          metadata: {
            ...doc.metadata,
            filename: doc.filename,
          },
        });
      }
    }
  }

  scoredSections.sort((a, b) => b.score - a.score);
  return scoredSections.slice(0, limit);
}
