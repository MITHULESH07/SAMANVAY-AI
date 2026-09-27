// MCP Tool Registry — central tool layer.
// Architecture: MCP Tool -> Connector -> Mock Government API.
// Tools NEVER touch mockData.js directly.

import {
  IdentityConnector,
  DocumentConnector,
  AddressConnector,
  RevenueConnector,
  WelfareConnector,
  CentralRegistryConnector,
} from "./connectors.js";
import { genToolCallId, nowIso } from "../utils/ids.js";

function requireFields(input, fields) {
  for (const f of fields) {
    if (input?.[f] === undefined || input?.[f] === null || input?.[f] === "") {
      return `Field '${f}' is required`;
    }
  }
  return null;
}

function wrapTool({ name, description, inputSchema, connector, connectorFn }) {
  return {
    name,
    description,
    inputSchema,
    connector,
    async execute(input = {}) {
      const toolCallId = genToolCallId();
      const timestamp = nowIso();
      const start = Date.now();
      return { toolCallId, _meta: { start, timestamp, name, connector } };
    },
    async _runConnector(input) {
      return connectorFn(input);
    },
  };
}

import { eventBus } from "../events/eventBus.js";

// Simpler explicit definitions with validation + timing + structured result
async function runTool({ name, connector, input, validate, call }) {
  const toolCallId = genToolCallId();
  const timestamp = nowIso();
  const start = Date.now();
  const context = input?._context || {};
  const requestId = context.requestId;
  const agent = context.agent;

  if (requestId) {
    eventBus.emitEvent(requestId, {
      type: "tool_started",
      tool: name,
      agent,
      connector,
      toolCallId,
      status: "RUNNING",
    });
  }

  const err = validate ? validate(input) : null;
  if (err) {
    const durationMs = Date.now() - start;
    if (requestId) {
      eventBus.emitEvent(requestId, {
        type: "tool_failed",
        tool: name,
        agent,
        connector,
        toolCallId,
        status: "FAILED",
        durationMs,
        error: { code: "INVALID_INPUT", message: err },
      });
    }
    return {
      success: false,
      tool: name,
      toolCallId,
      connector,
      durationMs,
      timestamp,
      error: { code: "INVALID_INPUT", message: err },
    };
  }
  try {
    const result = await call(input);
    const durationMs = Date.now() - start;
    if (result && result.success === false) {
      if (requestId) {
        eventBus.emitEvent(requestId, {
          type: "tool_failed",
          tool: name,
          agent,
          connector,
          toolCallId,
          status: "FAILED",
          durationMs,
          error: result.error,
        });
      }
      return { success: false, tool: name, toolCallId, connector, durationMs, timestamp, error: result.error, result };
    }
    if (requestId) {
      eventBus.emitEvent(requestId, {
        type: "tool_completed",
        tool: name,
        agent,
        connector,
        toolCallId,
        status: "COMPLETED",
        durationMs,
      });
    }
    return { success: true, tool: name, toolCallId, connector, durationMs, timestamp, result };
  } catch (e) {
    const durationMs = Date.now() - start;
    if (requestId) {
      eventBus.emitEvent(requestId, {
        type: "tool_failed",
        tool: name,
        agent,
        connector,
        toolCallId,
        status: "FAILED",
        durationMs,
        error: { code: "TOOL_EXECUTION_FAILED", message: e?.message || "Tool failed" },
      });
    }
    return {
      success: false,
      tool: name,
      toolCallId,
      connector,
      durationMs,
      timestamp,
      error: { code: "TOOL_EXECUTION_FAILED", message: e?.message || "Tool failed" },
    };
  }
}


export const tools = {
  verify_identity: {
    name: "verify_identity",
    description: "Verify citizen identity (simulated Aadhaar check)",
    inputSchema: { citizenId: "string" },
    connector: IdentityConnector.name,
    async execute(input = {}) {
      return runTool({
        name: "verify_identity",
        connector: IdentityConnector.name,
        input,
        validate: (i) => requireFields(i, ["citizenId"]),
        call: (i) => IdentityConnector.verifyIdentity(i),
      });
    },
  },
  get_required_documents: {
    name: "get_required_documents",
    description: "Get required documents for a service",
    inputSchema: { service: "string" },
    connector: DocumentConnector.name,
    async execute(input = {}) {
      return runTool({
        name: "get_required_documents",
        connector: DocumentConnector.name,
        input,
        validate: (i) => requireFields(i, ["service"]),
        call: (i) => DocumentConnector.getRequiredDocuments(i),
      });
    },
  },
  update_address: {
    name: "update_address",
    description: "Submit address update application",
    inputSchema: { citizenId: "string", newAddress: "object" },
    connector: AddressConnector.name,
    async execute(input = {}) {
      return runTool({
        name: "update_address",
        connector: AddressConnector.name,
        input,
        validate: (i) => requireFields(i, ["citizenId", "newAddress"]),
        call: (i) => AddressConnector.updateAddress(i),
      });
    },
  },
  apply_income_certificate: {
    name: "apply_income_certificate",
    description: "Submit an income certificate application",
    inputSchema: { citizenId: "string", documents: "array" },
    connector: RevenueConnector.name,
    async execute(input = {}) {
      return runTool({
        name: "apply_income_certificate",
        connector: RevenueConnector.name,
        input,
        validate: (i) => requireFields(i, ["citizenId"]),
        call: (i) => RevenueConnector.applyIncomeCertificate(i),
      });
    },
  },
  get_scheme_eligibility: {
    name: "get_scheme_eligibility",
    description: "Check eligibility for welfare schemes",
    inputSchema: { citizenId: "string" },
    connector: WelfareConnector.name,
    async execute(input = {}) {
      return runTool({
        name: "get_scheme_eligibility",
        connector: WelfareConnector.name,
        input,
        validate: (i) => requireFields(i, ["citizenId"]),
        call: (i) => WelfareConnector.getSchemeEligibility(i),
      });
    },
  },
  check_application_status: {
    name: "check_application_status",
    description: "Check status of an application",
    inputSchema: { applicationId: "string" },
    connector: CentralRegistryConnector.name,
    async execute(input = {}) {
      return runTool({
        name: "check_application_status",
        connector: CentralRegistryConnector.name,
        input,
        validate: (i) => requireFields(i, ["applicationId"]),
        call: (i) => CentralRegistryConnector.getApplicationStatus(i),
      });
    },
  },
  search_knowledge: {
    name: "search_knowledge",
    description: "Search grounded government regulations, document checklists, and schemes via OpenRAG",
    inputSchema: { query: "string" },
    connector: "OpenRAGConnector",
    async execute(input = {}) {
      return runTool({
        name: "search_knowledge",
        connector: "OpenRAGConnector",
        input,
        validate: (i) => requireFields(i, ["query"]),
        call: async (i) => {
          const { searchKnowledge } = await import("../rag/ragService.js");
          const r = await searchKnowledge(i.query, i.options || {});
          return {
            success: true,
            data: r,
          };
        },
      });
    },
  },
};

export async function executeTool(name, input) {
  const tool = tools[name];
  if (!tool) {
    return {
      success: false,
      tool: name,
      toolCallId: genToolCallId(),
      connector: "Unknown",
      durationMs: 0,
      timestamp: nowIso(),
      error: { code: "TOOL_NOT_FOUND", message: `Tool ${name} not found` },
    };
  }
  return tool.execute(input);
}

export function listTools() {
  return Object.values(tools).map((t) => ({
    name: t.name,
    description: t.description,
    inputSchema: t.inputSchema,
    connector: t.connector,
  }));
}

// Keep unused helper referenced to avoid lint noise
export { wrapTool };
