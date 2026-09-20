// Government Service Agent — thin: delegates to update_address / apply_income_certificate.
import { executeTool } from "../mcp/registry.js";

export const governmentServiceAgent = {
  name: "Government Service Agent",
  key: "government_service",
  async updateAddress({ citizenId, newAddress, _context }) {
    const start = Date.now();
    const toolResult = await executeTool("update_address", { citizenId, newAddress, _context: { ..._context, agent: this.name } });
    return {
      success: toolResult.success,
      agent: this.name,
      durationMs: Date.now() - start,
      toolResult,
      error: toolResult.error || null,
    };
  },
  async applyIncomeCertificate({ citizenId, documents, _context }) {
    const start = Date.now();
    const toolResult = await executeTool("apply_income_certificate", { citizenId, documents, _context: { ..._context, agent: this.name } });
    return {
      success: toolResult.success,
      agent: this.name,
      durationMs: Date.now() - start,
      toolResult,
      error: toolResult.error || null,
    };
  },
};

