// Orchestrator — delegates to Planner -> specialized Agents -> MCP tools -> connectors -> mock APIs.
// No business logic inline; uses dispatcher getAgentForTask().

import { planRequestWithAi } from "../ai/planner.js";
import { identityAgent } from "./identityAgent.js";
import { documentAgent } from "./documentAgent.js";
import { eligibilityAgent } from "./eligibilityAgent.js";
import { governmentServiceAgent } from "./governmentServiceAgent.js";
import { statusAgent } from "./statusAgent.js";
import { buildSummary } from "./summary.js";
import { citizen, getApplications, addRequest } from "../data/mockData.js";
import { genRequestId, nowTime, nowIso } from "../utils/ids.js";
import { eventBus } from "../events/eventBus.js";

const AGENT_LABELS = {
  identity: "Identity Agent",
  document: "Document Agent",
  eligibility: "Eligibility Agent",
  government_service: "Government Service Agent",
  status: "Status Agent",
};

export function getAgentForTask(task) {
  switch (task.agent) {
    case "identity": return identityAgent;
    case "document": return documentAgent;
    case "eligibility": return eligibilityAgent;
    case "government_service": return governmentServiceAgent;
    case "status": return statusAgent;
    default: return null;
  }
}

export async function startOrchestration(query, providedRequestId = null) {
  const requestId = providedRequestId || genRequestId();
  const orchStart = Date.now();
  const timestamp = nowIso();

  // 1. Initial event & state tracking
  eventBus.emitEvent(requestId, {
    type: "orchestration_started",
    requestId,
    query,
    timestamp,
  });

  addRequest({
    requestId,
    status: "RUNNING",
    request: { text: query },
    timestamp,
    plan: null,
    tasks: [],
    toolCalls: [],
    agentActivities: [{ time: nowTime(), message: `Orchestrator started (${requestId})` }],
    applications: [],
    eligibleSchemes: [],
    requiredDocuments: { income: [], address: [] },
  });

  try {
    // 2. Planner Execution (AI LangChain with deterministic fallback)
    const plannerStart = Date.now();
    eventBus.emitEvent(requestId, {
      type: "planner_started",
      requestId,
      status: "RUNNING",
    });

    const plan = await planRequestWithAi(query, requestId);
    const plannerDurationMs = Date.now() - plannerStart;
    const city = plan.entities?.city || citizen.city;

    eventBus.emitEvent(requestId, {
      type: "planner_completed",
      requestId,
      intent: plan.intent,
      city,
      tasksCount: plan.tasks.length,
      durationMs: plannerDurationMs,
      tasks: plan.tasks,
      plannerMeta: plan.plannerMeta || { type: "fallback", framework: "rule-based" },
      status: "COMPLETED",
    });

    const agentActivities = [];
    const toolCalls = [];
    const applications = [];
    const failed = [];
    let eligibleSchemes = [];
    let requiredDocuments = { income: [], address: [] };
    let identityOk = false;

    const log = (message) => {
      const entry = { time: nowTime(), message };
      agentActivities.push(entry);
    };


    const pushToolCall = (toolResult, agentKey) => {
      if (!toolResult) return;
      toolCalls.push({
        toolCallId: toolResult.toolCallId,
        tool: toolResult.tool,
        agent: AGENT_LABELS[agentKey] || agentKey,
        connector: toolResult.connector,
        status: toolResult.success ? "COMPLETED" : "FAILED",
        durationMs: toolResult.durationMs,
        timestamp: toolResult.timestamp,
      });
    };

    log(`Orchestrator started (${requestId})`);
    log(`Planner: intent=${plan.intent}, city=${city}, ${plan.tasks.length} tasks`);

    // 3. Sequential Agent Execution
    for (const task of plan.tasks) {
      const agent = getAgentForTask(task);
      const agentLabel = AGENT_LABELS[task.agent] || task.agent;
      const agentStart = Date.now();

      if (!agent) {
        task.status = "failed";
        failed.push(task.action);
        eventBus.emitEvent(requestId, {
          type: "agent_failed",
          agent: agentLabel,
          action: task.action,
          taskId: task.id,
          error: "Agent not found",
          status: "FAILED",
        });
        continue;
      }

      eventBus.emitEvent(requestId, {
        type: "agent_started",
        agent: agentLabel,
        action: task.action,
        taskId: task.id,
        tool: task.tool,
        status: "RUNNING",
      });

      const context = {
        requestId,
        agent: agentLabel,
        taskId: task.id,
        action: task.action,
        tool: task.tool,
      };

      try {
        if (task.agent === "identity" && task.action === "verify_identity") {
          log("Identity Agent → verify_identity via MCP");
          const r = await agent.verifyIdentity({ citizenId: citizen.id, _context: context });
          pushToolCall(r.toolResult, "identity");
          if (r.success) {
            identityOk = true;
            task.status = "completed";
            log("Identity verified (simulated)");
            eventBus.emitEvent(requestId, {
              type: "agent_completed",
              agent: agentLabel,
              action: task.action,
              taskId: task.id,
              durationMs: Date.now() - agentStart,
              status: "COMPLETED",
            });
          } else {
            task.status = "failed";
            failed.push("Identity verification");
            log(`Identity verification failed: ${r.error?.message}`);
            eventBus.emitEvent(requestId, {
              type: "agent_failed",
              agent: agentLabel,
              action: task.action,
              taskId: task.id,
              error: r.error?.message || "Verification failed",
              durationMs: Date.now() - agentStart,
              status: "FAILED",
            });
          }
        } else if (task.agent === "document" && task.action === "get_required_documents") {
          log("Document Agent → get_required_documents via MCP");
          const svc = task.params?.service || "income_certificate";
          const r1 = await agent.getRequiredDocuments({ service: "income_certificate", _context: context });
          pushToolCall(r1.toolResult, "document");
          const r2 = await agent.getRequiredDocuments({ service: "address_update", _context: context });
          pushToolCall(r2.toolResult, "document");

          if (r1.success) requiredDocuments.income = r1.toolResult.result.documents || [];
          if (r2.success) requiredDocuments.address = r2.toolResult.result.documents || [];

          if (svc !== "income_certificate" && svc !== "address_update") {
            const r3 = await agent.getRequiredDocuments({ service: svc, _context: context });
            pushToolCall(r3.toolResult, "document");
          }

          task.status = r1.success || r2.success ? "completed" : "failed";
          if (task.status === "completed") {
            const totalDocs = requiredDocuments.income.length + requiredDocuments.address.length;
            log(`Required documents identified: ${totalDocs} items`);
            eventBus.emitEvent(requestId, {
              type: "agent_completed",
              agent: agentLabel,
              action: task.action,
              taskId: task.id,
              requiredDocuments,
              durationMs: Date.now() - agentStart,
              status: "COMPLETED",
            });
          } else {
            failed.push("Document checklist");
            log("Document lookup failed");
            eventBus.emitEvent(requestId, {
              type: "agent_failed",
              agent: agentLabel,
              action: task.action,
              taskId: task.id,
              error: "Document lookup failed",
              durationMs: Date.now() - agentStart,
              status: "FAILED",
            });
          }
        } else if (task.agent === "government_service" && task.action === "update_address") {
          log("Government Service Agent → update_address via MCP → AddressConnector");
          const r = await agent.updateAddress({
            citizenId: citizen.id,
            newAddress: { city, state: citizen.state },
            _context: context,
          });
          pushToolCall(r.toolResult, "government_service");
          if (r.success) {
            task.status = "completed";
            const { applicationId, status: appStatus } = r.toolResult.result;
            const appRecord = { id: applicationId, service: "Address Update", status: capitalize(appStatus) };
            applications.push(appRecord);
            log(`Address update submitted: ${applicationId}`);

            eventBus.emitEvent(requestId, {
              type: "application_created",
              applicationId,
              service: "Address Update",
              status: capitalize(appStatus),
            });

            eventBus.emitEvent(requestId, {
              type: "agent_completed",
              agent: agentLabel,
              action: task.action,
              taskId: task.id,
              applicationId,
              durationMs: Date.now() - agentStart,
              status: "COMPLETED",
            });
          } else {
            task.status = "failed";
            failed.push("Address Update");
            log(`Address update failed: ${r.error?.message}`);
            eventBus.emitEvent(requestId, {
              type: "agent_failed",
              agent: agentLabel,
              action: task.action,
              taskId: task.id,
              error: r.error?.message,
              durationMs: Date.now() - agentStart,
              status: "FAILED",
            });
          }
        } else if (task.agent === "government_service" && task.action === "apply_income_certificate") {
          log("Government Service Agent → apply_income_certificate via MCP → RevenueConnector");
          const r = await agent.applyIncomeCertificate({
            citizenId: citizen.id,
            documents: requiredDocuments.income,
            _context: context,
          });
          pushToolCall(r.toolResult, "government_service");
          if (r.success) {
            task.status = "completed";
            const { applicationId, status: appStatus, partial } = r.toolResult.result;
            const appRecord = { id: applicationId, service: "Income Certificate", status: capitalize(appStatus) };
            applications.push(appRecord);
            log(`Income certificate application created: ${applicationId}${partial ? " (partial docs)" : ""}`);
            if (partial) failed.push("Income Certificate (documents partial)");

            eventBus.emitEvent(requestId, {
              type: "application_created",
              applicationId,
              service: "Income Certificate",
              status: capitalize(appStatus),
              partial,
            });

            eventBus.emitEvent(requestId, {
              type: "agent_completed",
              agent: agentLabel,
              action: task.action,
              taskId: task.id,
              applicationId,
              durationMs: Date.now() - agentStart,
              status: "COMPLETED",
            });
          } else {
            task.status = "failed";
            failed.push("Income Certificate");
            log(`Income certificate failed: ${r.error?.message}`);
            eventBus.emitEvent(requestId, {
              type: "agent_failed",
              agent: agentLabel,
              action: task.action,
              taskId: task.id,
              error: r.error?.message,
              durationMs: Date.now() - agentStart,
              status: "FAILED",
            });
          }
        } else if (task.agent === "eligibility" && task.action === "check_scheme_eligibility") {
          log("Eligibility Agent → get_scheme_eligibility via MCP → WelfareConnector");
          const r = await agent.checkEligibility({ citizenId: citizen.id, _context: context });
          pushToolCall(r.toolResult, "eligibility");
          if (r.success) {
            task.status = "completed";
            eligibleSchemes = r.toolResult.result.eligible || [];
            log(`${eligibleSchemes.length} schemes matched`);
            eventBus.emitEvent(requestId, {
              type: "agent_completed",
              agent: agentLabel,
              action: task.action,
              taskId: task.id,
              eligibleCount: eligibleSchemes.length,
              durationMs: Date.now() - agentStart,
              status: "COMPLETED",
            });
          } else {
            task.status = "failed";
            failed.push("Scheme Eligibility");
            log(`Eligibility check failed: ${r.error?.message}`);
            eventBus.emitEvent(requestId, {
              type: "agent_failed",
              agent: agentLabel,
              action: task.action,
              taskId: task.id,
              error: r.error?.message,
              durationMs: Date.now() - agentStart,
              status: "FAILED",
            });
          }
        } else if (task.agent === "status" && task.action === "check_application_status") {
          const appId = task.params?.applicationId || applications[0]?.id || getApplications()[0]?.id;
          log(`Status Agent → check_application_status (${appId}) via MCP`);
          const r = await agent.checkStatus({ applicationId: appId, _context: context });
          pushToolCall(r.toolResult, "status");
          task.status = r.success ? "completed" : "failed";
          if (r.success) {
            log(`Status for ${appId}: ${r.toolResult.result.displayStatus}`);
            eventBus.emitEvent(requestId, {
              type: "agent_completed",
              agent: agentLabel,
              action: task.action,
              taskId: task.id,
              applicationStatus: r.toolResult.result.displayStatus,
              durationMs: Date.now() - agentStart,
              status: "COMPLETED",
            });
          } else {
            failed.push("Application status lookup");
            log(`Status lookup failed: ${r.error?.message}`);
            eventBus.emitEvent(requestId, {
              type: "agent_failed",
              agent: agentLabel,
              action: task.action,
              taskId: task.id,
              error: r.error?.message,
              durationMs: Date.now() - agentStart,
              status: "FAILED",
            });
          }
        } else if (task.agent === "status" && task.action === "aggregate_results") {
          log("Status Agent aggregating results");
          task.status = "completed";
          eventBus.emitEvent(requestId, {
            type: "agent_completed",
            agent: agentLabel,
            action: task.action,
            taskId: task.id,
            durationMs: Date.now() - agentStart,
            status: "COMPLETED",
          });
        } else {
          task.status = "skipped";
          log(`Skipped unknown task ${task.action}`);
          eventBus.emitEvent(requestId, {
            type: "agent_completed",
            agent: agentLabel,
            action: task.action,
            taskId: task.id,
            status: "SKIPPED",
            durationMs: Date.now() - agentStart,
          });
        }
      } catch (e) {
        task.status = "failed";
        failed.push(task.action);
        log(`Task ${task.action} threw: ${e?.message}`);
        eventBus.emitEvent(requestId, {
          type: "agent_failed",
          agent: agentLabel,
          action: task.action,
          taskId: task.id,
          error: e?.message || "Task execution failed",
          durationMs: Date.now() - agentStart,
          status: "FAILED",
        });
      }
    }

    log("Orchestration completed");
    const status = failed.length === 0 ? "COMPLETED" : failed.length < plan.tasks.length ? "PARTIAL" : "FAILED";
    const summary = buildSummary({ intent: plan.intent, city, identityOk, applications, eligibleSchemes, requiredDocuments, failed });
    const durationMs = Date.now() - orchStart;

    const result = {
      success: true,
      requestId,
      status,
      request: { text: query, city },
      planner: plan.plannerMeta || { type: "fallback", framework: "rule-based" },
      plan: { intent: plan.intent, entities: plan.entities, tasks: plan.tasks, plannerMeta: plan.plannerMeta },
      tasks: plan.tasks.map((t) => ({ id: t.id, agent: t.agentLabel, action: t.action, tool: t.tool, status: t.status })),
      citizen,
      agentActivities,
      toolCalls,
      applications,
      eligibleSchemes,
      requiredDocuments,
      summary,
      durationMs,
      timestamp: new Date().toISOString(),
    };

    // Store final record in history
    try { addRequest(result); } catch { /* never fail orchestration on history */ }


    // Final completion event
    eventBus.emitEvent(requestId, {
      type: "orchestration_completed",
      requestId,
      status,
      durationMs,
      applicationsCreated: applications.length,
      eligibleSchemesCount: eligibleSchemes.length,
      requiredDocumentsCount: (requiredDocuments.income || []).length + (requiredDocuments.address || []).length,
      result,
      summary,
    });

    eventBus.cleanup(requestId, 120000);
    return result;
  } catch (fatalError) {
    const durationMs = Date.now() - orchStart;
    eventBus.emitEvent(requestId, {
      type: "orchestration_failed",
      requestId,
      status: "FAILED",
      error: fatalError?.message || "Fatal orchestration error",
      durationMs,
    });
    addRequest({
      requestId,
      status: "FAILED",
      request: { text: query },
      error: fatalError?.message,
      durationMs,
      timestamp: new Date().toISOString(),
    });
    eventBus.cleanup(requestId, 120000);
    throw fatalError;
  }
}

export async function orchestrate(query) {
  return startOrchestration(query);
}

function capitalize(s = "") {
  return s.toLowerCase().replace(/_/g, " ").replace(/\b\w/g, (c) => c.toUpperCase());
}

