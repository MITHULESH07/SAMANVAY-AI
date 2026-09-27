import { z } from "zod";

// Citation Source Schema
export const SourceCitationSchema = z.object({
  title: z.string().describe("Human readable title of the document"),
  document: z.string().describe("File name or relative document path"),
  domain: z.string().optional().describe("Domain category (certificate, scheme, service, document, faq)"),
  service: z.string().optional().describe("Specific government service key"),
  department: z.string().optional().describe("Issuing or managing department"),
  section: z.string().optional().describe("Matching section or heading"),
  snippet: z.string().optional().describe("Extracted text snippet from source"),
  metadata: z.record(z.any()).optional().describe("Raw OpenRAG/document metadata"),
});

// Normalized RAG Response Schema
export const RagResponseSchema = z.object({
  query: z.string().describe("The search or knowledge query"),
  answer: z.string().describe("Grounded, factual answer generated from retrieved knowledge"),
  sources: z.array(SourceCitationSchema).describe("List of verified, non-fabricated citations"),
  retrievedChunks: z.number().int().nonnegative().describe("Number of relevant chunks or documents retrieved"),
  grounded: z.boolean().describe("Whether the answer is grounded in retrieved knowledge"),
  confidence: z.number().min(0).max(1).optional().describe("Estimated confidence score (0 to 1)"),
  retrievalLatencyMs: z.number().nonnegative().describe("Time taken in milliseconds to retrieve knowledge"),
  provider: z.string().describe("Knowledge retrieval provider (e.g. OpenRAG, LocalFallback)"),
});

// Evaluation Data Structure (Prepared for Phase 8)
export const RagEvaluationRecordSchema = z.object({
  id: z.string(),
  timestamp: z.string(),
  query: z.string(),
  retrievedDocuments: z.array(z.string()),
  retrievedChunks: z.number(),
  answer: z.string(),
  sources: z.array(SourceCitationSchema),
  latencyMs: z.number(),
  groundedness: z.boolean(),
  metrics: z.object({
    contextPrecision: z.number().nullable().optional(),
    contextRecall: z.number().nullable().optional(),
    faithfulness: z.number().nullable().optional(),
    answerRelevance: z.number().nullable().optional(),
  }).optional(),
});
