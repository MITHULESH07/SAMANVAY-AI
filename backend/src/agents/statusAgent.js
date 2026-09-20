// Status Agent — thin: aggregates results + delegates to check_application_status.
import { executeTool } from "../mcp/registry.js";

export const statusAgent = {
  name: "Status Agent",
  key: "status",
  async checkStatus({ applicationId, _context }) {
    const start = Date.now();
    const toolResult = await executeTool("check_application_status", { applicationId, _context: { ..._context, agent: this.name } });
    return {
      success: toolResult.success,
      agent: this.name,
      durationMs: Date.now() - start,
      toolResult,
      error: toolResult.error || null,
    };
  },
  summarize(results) {
    // Deterministic aggregation helper (no LLM)
    const completed = results.filter((r) => r.success).length;
    return { completed, total: results.length };
  },
};

