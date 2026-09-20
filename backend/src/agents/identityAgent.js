// Identity Agent — thin: delegates to MCP tool verify_identity.
import { executeTool } from "../mcp/registry.js";

export const identityAgent = {
  name: "Identity Agent",
  key: "identity",
  async verifyIdentity({ citizenId, _context }) {
    const start = Date.now();
    const toolResult = await executeTool("verify_identity", { citizenId, _context: { ..._context, agent: this.name } });
    return {
      success: toolResult.success,
      agent: this.name,
      durationMs: Date.now() - start,
      toolResult,
      error: toolResult.error || null,
    };
  },
};

