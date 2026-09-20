// Service Connectors — represent external government/service systems.
// Each connector delegates to a Mock Government API today.
// To integrate a real authorized API later, replace only the mock call
// inside the connector; agents and MCP tools remain unchanged.

import * as gov from "../gov/mockGovApis.js";
import { eventBus } from "../events/eventBus.js";

async function executeWithConnectorEvent(connectorName, systemName, input, fn, toolName = "") {
  const context = input?._context || {};
  const requestId = context.requestId;
  const agent = context.agent;
  const tool = toolName || context.tool;
  const start = Date.now();

  if (requestId) {
    eventBus.emitEvent(requestId, {
      type: "connector_started",
      agent,
      tool,
      connector: connectorName,
      system: systemName,
      status: "RUNNING",
    });
  }

  try {
    const result = await fn(input);
    const durationMs = Date.now() - start;
    if (requestId) {
      eventBus.emitEvent(requestId, {
        type: "connector_completed",
        agent,
        tool,
        connector: connectorName,
        system: systemName,
        status: result && result.success === false ? "FAILED" : "COMPLETED",
        durationMs,
      });
    }
    return result;
  } catch (err) {
    const durationMs = Date.now() - start;
    if (requestId) {
      eventBus.emitEvent(requestId, {
        type: "connector_completed",
        agent,
        tool,
        connector: connectorName,
        system: systemName,
        status: "FAILED",
        durationMs,
        error: err?.message,
      });
    }
    throw err;
  }
}

export const IdentityConnector = {
  name: "IdentityConnector",
  system: "Mock Identity Service",
  async verifyIdentity(input) {
    return executeWithConnectorEvent(this.name, this.system, input, (i) => gov.mockVerifyIdentity(i), "verify_identity");
  },
};

export const DocumentConnector = {
  name: "DocumentConnector",
  system: "Mock Document Registry",
  async getRequiredDocuments(input) {
    return executeWithConnectorEvent(this.name, this.system, input, (i) => gov.mockGetRequiredDocuments(i), "get_required_documents");
  },
};

export const AddressConnector = {
  name: "AddressConnector",
  system: "Mock Address Service",
  async updateAddress(input) {
    return executeWithConnectorEvent(this.name, this.system, input, (i) => gov.mockUpdateAddress(i), "update_address");
  },
};

export const RevenueConnector = {
  name: "RevenueConnector",
  system: "Mock Revenue Service",
  async applyIncomeCertificate(input) {
    return executeWithConnectorEvent(this.name, this.system, input, (i) => gov.mockApplyIncomeCertificate(i), "apply_income_certificate");
  },
};

export const WelfareConnector = {
  name: "WelfareConnector",
  system: "Mock Welfare Service",
  async getSchemeEligibility(input) {
    return executeWithConnectorEvent(this.name, this.system, input, (i) => gov.mockGetSchemeEligibility(i), "get_scheme_eligibility");
  },
};

export const CentralRegistryConnector = {
  name: "CentralRegistryConnector",
  system: "Mock Central Registry",
  async getApplicationStatus(input) {
    return executeWithConnectorEvent(this.name, this.system, input, (i) => gov.mockGetApplicationStatus(i), "check_application_status");
  },
};

