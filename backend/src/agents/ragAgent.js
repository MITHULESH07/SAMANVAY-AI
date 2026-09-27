// RAG / Knowledge Agent
// Responsible for querying OpenRAG / Knowledge Layer to retrieve grounded information, document checklists, and policy rules.
// Note: This agent is READ-ONLY and NEVER executes government service mutations.

import { searchKnowledge } from "../rag/ragService.js";

export const ragAgent = {
  key: "rag",
  name: "RAG / Knowledge Agent",
  description: "Retrieves grounded government knowledge, scheme guidelines, document checklists, and FAQs from OpenRAG.",

  async executeTask(task, context = {}) {
    const query = task.params?.query || context.query || task.description || "";
    const options = {
      limit: task.params?.limit || 4,
      filter: task.params?.filter || {},
    };

    const ragResult = await searchKnowledge(query, options);

    return {
      agent: "rag",
      agentLabel: "RAG Agent",
      action: task.action || "search_knowledge",
      status: "COMPLETED",
      query,
      answer: ragResult.answer,
      sources: ragResult.sources,
      retrievedChunks: ragResult.retrievedChunks,
      grounded: ragResult.grounded,
      retrievalLatencyMs: ragResult.retrievalLatencyMs,
      provider: ragResult.provider,
      data: ragResult,
    };
  },
};
