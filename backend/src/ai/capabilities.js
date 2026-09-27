// Phase 6 Step 1 — Canonical agent → tool capability map.
// Single source of truth for which tools each agent may use.
// Derived from the MCP tool registry (backend/src/mcp/registry.js) so the
// planner cannot invent tools, and the orchestrator can reuse this later.
//
// Canonical mapping (agent -> allowed actions/tools):
//   identity           -> verify_identity
//   document           -> get_required_documents
//   government_service -> update_address, apply_income_certificate
//   eligibility        -> check_scheme_eligibility (tool: get_scheme_eligibility)
//   status             -> check_application_status, aggregate_results (tool: null)
//   rag                -> search_knowledge

import { tools as mcpTools } from "../mcp/registry.js";

export const AGENT_TOOL_MAP = {
  identity: ["verify_identity"],
  document: ["get_required_documents"],
  government_service: ["update_address", "apply_income_certificate"],
  eligibility: ["check_scheme_eligibility"],
  status: ["check_application_status", "aggregate_results"],
  rag: ["search_knowledge"],
};

// Action -> canonical MCP tool name. `aggregate_results` is an internal
// aggregation step with no MCP tool (tool: null).
export const ACTION_TOOL_MAP = {
  verify_identity: "verify_identity",
  get_required_documents: "get_required_documents",
  update_address: "update_address",
  apply_income_certificate: "apply_income_certificate",
  check_scheme_eligibility: "get_scheme_eligibility",
  check_application_status: "check_application_status",
  search_knowledge: "search_knowledge",
  aggregate_results: null,
};

export const KNOWN_AGENTS = Object.keys(AGENT_TOOL_MAP);

// Union of every tool known to the MCP registry + the internal null tool.
// Falls back to the static map if the registry cannot be loaded.
export function getKnownTools() {
  try {
    const names = Object.keys(mcpTools || {});
    if (names.length > 0) return [...new Set([...names, ...Object.values(ACTION_TOOL_MAP).filter(Boolean)])];
  } catch {
    /* ignore — use static map */
  }
  return [...new Set(Object.values(ACTION_TOOL_MAP).filter(Boolean))];
}

// True when `action` (and its tool) is permitted for `agent`.
export function isAgentActionAllowed(agent, action) {
  const allowed = AGENT_TOOL_MAP[agent];
  if (!allowed) return false;
  return allowed.includes(action);
}

// True when `tool` may be emitted alongside `agent` + `action`.
// `aggregate_results` is the only action allowed to carry tool === null.
export function isAgentToolCompatible(agent, action, tool) {
  if (!isAgentActionAllowed(agent, action)) return false;
  const canonicalTool = ACTION_TOOL_MAP[action];
  if (tool === null || tool === undefined) {
    return canonicalTool === null || canonicalTool === undefined;
  }
  if (canonicalTool !== null && canonicalTool !== undefined) {
    return tool === canonicalTool || tool === action;
  }
  // Action maps to null tool but a tool was supplied — only allow if the
  // tool name itself is a known MCP tool used as an alias of the action.
  return tool === action;
}

export function describeCapabilities() {
  return Object.entries(AGENT_TOOL_MAP).map(([agent, actions]) => ({
    agent,
    actions,
    tools: actions.map((a) => ACTION_TOOL_MAP[a]),
  }));
}
