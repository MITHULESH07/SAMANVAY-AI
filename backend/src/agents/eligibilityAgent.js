// Eligibility Agent — thin: delegates to MCP tool get_scheme_eligibility.
import { executeTool } from "../mcp/registry.js";

export const eligibilityAgent = {
  name: "Eligibility Agent",
  key: "eligibility",
  async checkEligibility({ citizenId, _context }) {
    const start = Date.now();
    const toolResult = await executeTool("get_scheme_eligibility", { citizenId, _context: { ..._context, agent: this.name } });
    return {
      success: toolResult.success,
      agent: this.name,
      durationMs: Date.now() - start,
      toolResult,
      error: toolResult.error || null,
    };
  },
};

