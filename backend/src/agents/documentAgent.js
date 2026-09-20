// Document Agent — thin: delegates to MCP tool get_required_documents.
import { executeTool } from "../mcp/registry.js";

export const documentAgent = {
  name: "Document Agent",
  key: "document",
  async getRequiredDocuments({ service, _context }) {
    const start = Date.now();
    const toolResult = await executeTool("get_required_documents", { service, _context: { ..._context, agent: this.name } });
    return {
      success: toolResult.success,
      agent: this.name,
      durationMs: Date.now() - start,
      toolResult,
      error: toolResult.error || null,
    };
  },
};

