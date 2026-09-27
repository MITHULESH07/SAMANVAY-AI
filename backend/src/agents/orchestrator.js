// Orchestrator — delegates to Planner -> specialized Agents -> MCP tools -> connectors -> mock APIs.
// No business logic inline; uses dispatcher getAgentForTask().
//
// Phase 6 Step 2: dependency-aware execution. Tasks run when all of their
// `dependsOn` dependencies have completed (not in raw array order). Ready
// tasks are executed sequentially in plan order; no parallel workers yet.

import { planRequestWithAi } from "../ai/planner.js";
import { identityAgent } from "./identityAgent.js";
import { documentAgent } from "./documentAgent.js";
import { eligibilityAgent } from "./eligibilityAgent.js";
import { governmentServiceAgent } from "./governmentServiceAgent.js";
import { statusAgent } from "./statusAgent.js";
import { ragAgent } from "./ragAgent.js";
import { buildSummary } from "./summary.js";
import { citizen, getApplications, addRequest } from "../data/mockData.js";
import { genRequestId, nowTime, nowIso } from "../utils/ids.js";
import { eventBus } from "../events/eventBus.js";
import { shouldDeferTask, buildPendingApplication, APPROVAL_STATES } from "./approval.js";

const AGENT_LABELS = {
  identity: "Identity Agent",
  document: "Document Agent",
  eligibility: "Eligibility Agent",
  government_service: "Government Service Agent",
  status: "Status Agent",
  rag: "RAG Agent",
};

// Demo citizen profile override (frontend localStorage profile passed via
// POST /api/orchestrate { query, citizen }). Sanitized to known fields only;
// falls back to the default mock citizen so legacy requests keep working.
function resolveActiveCitizen(override) {
  if (!override || typeof override !== "object") return citizen;
  const pick = (v) => (typeof v === "string" ? v.slice(0, 120) : "");
  const id = pick(override.citizenId) || citizen.id;
  return {
    id,
    name: pick(override.name) || citizen.name,
    dob: pick(override.dateOfBirth) || citizen.dob,
    gender: pick(override.gender) || citizen.gender,
    mobile: pick(override.mobile) || citizen.mobile,
    email: pick(override.email) || citizen.email,
    address: pick(override.address) || "",
    city: pick(override.city) || citizen.city,
    state: pick(override.state) || citizen.state,
    pincode: pick(override.pinCode) || citizen.pincode,
    verified: true,
  };
}
export function getAgentForTask(task) {
  switch (task.agent) {
    case "identity": return identityAgent;
    case "document": return documentAgent;
    case "eligibility": return eligibilityAgent;
    case "government_service": return governmentServiceAgent;
    case "status": return statusAgent;
    case "rag": return ragAgent;
    default: return null;
  }
}

// ---------------------------------------------------------------------------
// Dependency scheduler primitives (exported for unit tests).
// ---------------------------------------------------------------------------

// Canonical task key. The validator guarantees id === taskId; accept either
// so unvalidated / legacy plans still schedule deterministically.
export function getTaskKey(task) {
  return task?.id ?? task?.taskId ?? null;
}

// Canonical dependency list. Prefers `dependsOn`, falls back to the legacy
// `dependencies` alias. Always returns an array.
export function getTaskDeps(task) {
  const deps = task?.dependsOn ?? task?.dependencies ?? [];
  return Array.isArray(deps) ? deps : [];
}

export const TERMINAL_FAILURE_STATES = new Set(["failed", "blocked", "skipped"]);

// ---------------------------------------------------------------------------
// Inter-agent context propagation (Phase 6 Step 3).
//
// taskResults: { <taskKey>: <lean result of that task> } — the single
// in-memory execution context for the request, keyed by task id with
// provenance preserved (dependencyResults.T1 is T1's own result object).
// ---------------------------------------------------------------------------

export function buildMissingResultError({ taskId = null, dependencyTaskId = null, requestId = null, planId = null } = {}) {
  const err = new Error(
    `ORCHESTRATION_DEPENDENCY_RESULT_MISSING: task ${taskId} depends on ${dependencyTaskId} which has no stored result (requestId=${requestId}, planId=${planId})`
  );
  err.code = "ORCHESTRATION_DEPENDENCY_RESULT_MISSING";
  err.details = { taskId, dependencyTaskId, requestId, planId };
  return err;
}

// Collect results of ONLY the task's declared dependencies. Never mutates
// the task or its input. Throws ORCHESTRATION_DEPENDENCY_RESULT_MISSING when
// a supposedly-completed dependency has no stored result.
export function resolveDependencyResults(task, taskResults = {}, { requestId = null, planId = null } = {}) {
  const results = {};
  for (const dep of getTaskDeps(task)) {
    if (taskResults[dep] === undefined) {
      throw buildMissingResultError({
        taskId: getTaskKey(task),
        dependencyTaskId: dep,
        requestId,
        planId,
      });
    }
    results[dep] = taskResults[dep];
  }
  return results;
}

// Build the internal execution context for one task. The task's own input
// (`params`/`input`) is passed through by reference and never overwritten;
// dependency results travel alongside it under `dependencyResults`.
export function buildTaskContext(task, taskResults = {}, base = {}) {
  const taskInput = task?.params ?? task?.input ?? {};
  return {
    ...base,
    input: taskInput,
    dependsOn: getTaskDeps(task),
    dependencyTaskIds: getTaskDeps(task),
    dependencyResults: resolveDependencyResults(task, taskResults, {
      requestId: base.requestId ?? null,
      planId: base.planId ?? null,
    }),
  };
}

// Find the first declared-dependency result satisfying `pick`. Returns
// `{ key, value }` or null — used for genuine provenance-based consumption
// (e.g. checklist documents feeding a certificate application).
export function findDependencyValue(dependencyResults = {}, pick) {
  for (const [key, result] of Object.entries(dependencyResults)) {
    const value = pick(result, key);
    if (value !== undefined && value !== null) return { key, value };
  }
  return null;
}

// ---------------------------------------------------------------------------
// Failure classification & controlled retries (Phase 6 Step 4).
//
// Single orchestration-level retry mechanism: the MCP / connector / mock
// layers only report `{ code, message }`; classification happens here.
// Design decisions (documented, conservative):
// - Unknown/unclassified failures are NON-retryable (safer default: never
//   repeat an operation we do not understand, especially government submits).
// - `TOOL_EXECUTION_FAILED` (registry catch-all for thrown exceptions) is
//   NON-retryable for the same reason.
// - Side-effecting submit actions (`update_address`, `apply_income_certificate`)
//   are NEVER auto-retried: the mock tools expose no idempotency keys, so a
//   retry could submit the same government application twice.
// ---------------------------------------------------------------------------

export const DEFAULT_MAX_RETRIES = 2; // 1 initial attempt + up to 2 retries = 3 executions max

// Infrastructure-like, transient failures where repeating the same operation
// may succeed. Everything else (INVALID_INPUT, IDENTITY_NOT_FOUND,
// NOT_FOUND, TOOL_NOT_FOUND, DOCUMENT_*, business-rule rejections, unknown
// codes) is non-retryable.
export const RETRYABLE_ERROR_CODES = new Set([
  "TOOL_TEMPORARILY_UNAVAILABLE",
  "SERVICE_UNAVAILABLE",
  "TEMPORARY_FAILURE",
  "TIMEOUT",
  "TOOL_TIMEOUT",
  "GATEWAY_TIMEOUT",
  "CONNECTOR_TIMEOUT",
  "RATE_LIMITED",
]);

// Actions with real-world side effects that must not be blindly repeated.
export const NON_RETRYABLE_ACTIONS = new Set([
  "update_address",
  "apply_income_certificate",
]);

export function getRetryConfig(overrides = {}) {
  const fromEnv = Number.parseInt(process.env.ORCHESTRATOR_MAX_RETRIES ?? "", 10);
  const maxRetries = [overrides.maxRetries, Number.isFinite(fromEnv) ? fromEnv : NaN, DEFAULT_MAX_RETRIES]
    .find((v) => Number.isFinite(v) && v >= 0);
  const clamped = Math.min(Math.max(maxRetries ?? DEFAULT_MAX_RETRIES, 0), 5);
  return { maxRetries: clamped, maxAttempts: clamped + 1 };
}

export function isActionAutoRetryable(task) {
  return !NON_RETRYABLE_ACTIONS.has(task?.action);
}

// Normalize any thrown value or `{ code, message }` failure shape into a
// structured `{ errorCode, message, retryable, failedLabel, details }`.
// Never leaks stack traces; unknown failures default to non-retryable.
export function normalizeTaskError(input, fallbackLabel = "Task execution") {
  let code;
  let message;
  let details;
  if (input instanceof Error) {
    code = input.code ?? input.errorCode;
    message = input.message;
    details = input.details;
  } else if (input && typeof input === "object") {
    code = input.code ?? input.errorCode;
    message = input.message ?? input.error?.message;
    details = input.details ?? input.error?.details;
  } else if (input !== undefined && input !== null) {
    message = String(input);
  }
  const errorCode = code || "UNKNOWN_TASK_ERROR";
  return {
    errorCode,
    message: message || fallbackLabel,
    retryable: RETRYABLE_ERROR_CODES.has(errorCode),
    failedLabel: fallbackLabel,
    details,
  };
}

// Generic bounded retry driver (exported for deterministic tests).
// `attempt(n)` runs one attempt and resolves to `{ status, extra?, error? }`.
// Never retries non-retryable errors, skipped tasks, or beyond maxAttempts.
// Only the FAILED TASK ITSELF is retried — dependencies are never re-run.
export async function executeWithRetry({ task, maxAttempts = 3, attempt, onRetry } = {}) {
  const limit = Math.max(1, maxAttempts);
  let outcome = null;
  let attemptsMade = 0;
  for (let n = 1; n <= limit; n++) {
    attemptsMade = n;
    outcome = await attempt(n);
    if (!outcome || outcome.status !== "failed") {
      return { status: outcome?.status ?? "failed", attempts: attemptsMade, outcome };
    }
    const retryable = Boolean(outcome.error?.retryable) && isActionAutoRetryable(task);
    if (!retryable || n >= limit) break;
    if (typeof onRetry === "function") {
      await onRetry({ task, attempt: n, maxAttempts: limit, error: outcome.error });
    }
  }
  return { status: "failed", attempts: attemptsMade, error: outcome?.error };
}

export function buildDeadlockError({ requestId = null, planId = null, tasks = [], statuses = {} } = {}) {
  const remaining = tasks
    .filter((t) => {
      const s = statuses[getTaskKey(t)];
      return s !== "completed" && s !== "failed" && s !== "blocked" && s !== "skipped";
    })
    .map((t) => getTaskKey(t));
  const dependencyState = {};
  for (const t of tasks) {
    const key = getTaskKey(t);
    if (remaining.includes(key)) {
      dependencyState[key] = {
        dependsOn: getTaskDeps(t),
        depStatuses: getTaskDeps(t).map((d) => ({ taskId: d, status: statuses[d] ?? "unknown" })),
      };
    }
  }
  const err = new Error(
    `ORCHESTRATION_DEPENDENCY_DEADLOCK: no executable task but ${remaining.length} unfinished (requestId=${requestId}, planId=${planId}, remaining=[${remaining.join(", ")}])`
  );
  err.code = "ORCHESTRATION_DEPENDENCY_DEADLOCK";
  err.details = { requestId, planId, remainingTaskIds: remaining, dependencyState };
  return err;
}

// Minimal in-process dependency scheduler.
//
// `execute(task)` runs one ready task and resolves to its terminal status
// ("completed" | "failed" | "skipped"). `onBlocked(task, reason)` is called
// for tasks whose dependencies can never complete.
//
// Guarantees:
// - a task executes only after ALL dependencies are "completed"
// - a task is marked "blocked" when any dependency ended failed/blocked/skipped
// - independent branches keep executing when another branch fails
// - throws ORCHESTRATION_DEPENDENCY_DEADLOCK instead of looping forever
export async function runDependencyScheduler(tasks, { execute, onBlocked, requestId = null, planId = null } = {}) {
  const list = Array.isArray(tasks) ? tasks : [];
  const statuses = {};
  for (const t of list) statuses[getTaskKey(t)] = "pending";
  const order = [];

  for (;;) {
    const pending = list.filter((t) => statuses[getTaskKey(t)] === "pending");
    if (pending.length === 0) return { order, statuses };

    // 1. Propagate failures: block tasks whose deps can never complete.
    let blockedAny = false;
    for (const t of pending) {
      const key = getTaskKey(t);
      if (statuses[key] !== "pending") continue;
      const failedDep = getTaskDeps(t).find(
        (d) => statuses[d] !== undefined && TERMINAL_FAILURE_STATES.has(statuses[d])
      );
      if (failedDep !== undefined) {
        statuses[key] = "blocked";
        order.push(key);
        blockedAny = true;
        if (typeof onBlocked === "function") {
          await onBlocked(t, `Dependency ${failedDep} ${statuses[failedDep]}`);
        }
      }
    }

    // 2. Find ready tasks (all deps completed), preserving plan array order.
    const ready = list.filter(
      (t) =>
        statuses[getTaskKey(t)] === "pending" &&
        getTaskDeps(t).every((d) => statuses[d] === "completed")
    );

    for (const t of ready) {
      const key = getTaskKey(t);
      statuses[key] = "running";
      order.push(key);
      let finalStatus = "failed";
      try {
        finalStatus = (await execute(t)) || "failed";
      } catch {
        finalStatus = "failed";
      }
      if (finalStatus !== "completed" && finalStatus !== "skipped") finalStatus = "failed";
      statuses[key] = finalStatus;
    }

    // 3. Deadlock guard: nothing executed and nothing newly blocked, but work remains.
    if (ready.length === 0 && !blockedAny) {
      throw buildDeadlockError({ requestId, planId, tasks: list, statuses });
    }
  }
}

// ---------------------------------------------------------------------------
// Single-task execution. Identical agent/tool dispatch as before; extracted
// so the scheduler can invoke it in dependency order. Returns the terminal
// task status and records shared state on `exec.state`.
// ---------------------------------------------------------------------------
// Single-task execution with controlled retries. Exported so tests can drive
// deterministic failure injection via `exec.runAttempt`.
export async function executeSingleTask(task, exec) {
  const { requestId, query, city, log, pushToolCall, failed, state } = exec;
  const activeCitizen = exec.activeCitizen || citizen;
  const agent = getAgentForTask(task);
  const agentLabel = AGENT_LABELS[task.agent] || task.agent;
  const agentStart = Date.now();
  const taskKey = getTaskKey(task);
  const dependsOn = getTaskDeps(task);

  if (!agent) {
    task.status = "failed";
    failed.push(task.action);
    eventBus.emitEvent(requestId, {
      type: "agent_failed",
      agent: agentLabel,
      action: task.action,
      taskId: taskKey,
      dependsOn,
      error: "Agent not found",
      status: "FAILED",
    });
    return "failed";
  }

  eventBus.emitEvent(requestId, {
    type: "agent_started",
    agent: agentLabel,
    action: task.action,
    taskId: taskKey,
    tool: task.tool,
    dependsOn,
    status: "RUNNING",
  });

  // Inter-agent context (Phase 6 Step 3): resolve declared-dependency
  // results BEFORE dispatch. A completed dependency with no stored result
  // is a structured failure — never execute with incomplete context.
  let dependencyResults;
  try {
    dependencyResults = resolveDependencyResults(task, state.taskResults, {
      requestId,
      planId: exec.planId ?? null,
    });
  } catch (missingErr) {
    task.status = "failed";
    task.errorCode = missingErr.code;
    failed.push(`${task.action} (${missingErr.code})`);
    state.taskResults[taskKey] = {
      status: "failed",
      action: task.action,
      agent: agentLabel,
      error: missingErr.message,
      errorCode: missingErr.code,
    };
    log(`Task ${task.action} missing dependency result: ${missingErr.message}`);
    eventBus.emitEvent(requestId, {
      type: "agent_failed",
      agent: agentLabel,
      action: task.action,
      taskId: taskKey,
      dependsOn,
      dependencyTaskIds: dependsOn,
      error: missingErr.message,
      errorCode: missingErr.code,
      durationMs: Date.now() - agentStart,
      status: "FAILED",
    });
    return "failed";
  }

  const context = {
    requestId,
    agent: agentLabel,
    taskId: taskKey,
    action: task.action,
    tool: task.tool,
    planId: exec.planId ?? null,
    // Original task input, passed through untouched (never overwritten by
    // dependency data) alongside the declared dependencies' results.
    input: task.params ?? task.input ?? {},
    dependsOn,
    dependencyTaskIds: dependsOn,
    dependencyResults,
  };

  // Attempt outcome factories. A single attempt never records final state
  // itself — the retry driver below decides whether to retry, and only the
  // final outcome is recorded on the task / taskResults / failed list.
  const ok = (extra = {}) => ({ status: "completed", extra });
  const err = (failedLabel, errorMessage, errorCode) => ({
    status: "failed",
    error: normalizeTaskError({ code: errorCode, message: errorMessage }, failedLabel),
  });

  // Provenance-based input resolution: prefer a value produced by a declared
  // dependency, fall back to the pre-existing source. Keeps data flow
  // explicit without changing agent signatures.
  const citizenIdFromDeps =
    findDependencyValue(dependencyResults, (r) => r?.citizenId)?.value ?? activeCitizen.id;

  const defaultRunAttempt = async () => {
    if (task.agent === "identity" && task.action === "verify_identity") {
      log("Identity Agent → verify_identity via MCP");
      const r = await agent.verifyIdentity({ citizenId: activeCitizen.id, citizenProfile: { ...activeCitizen }, _context: context });
      pushToolCall(r.toolResult, "identity");
      if (r.success) {
        state.identityOk = true;
        log("Identity verified (simulated)");
        // Lean, provenance-safe result: downstream tasks resolve citizenId
        // from this instead of reaching for global state.
        return ok({ verified: r.toolResult.result?.verified ?? true, citizenId: activeCitizen.id });
      }
      log(`Identity verification failed: ${r.error?.message}`);
      return err("Identity verification", r.error?.message || "Verification failed", r.error?.code ?? "IDENTITY_VERIFICATION_FAILED");
    } else if (task.agent === "document" && task.action === "get_required_documents") {
      log("Document Agent → get_required_documents via MCP");
      const svc = task.params?.service ?? task.input?.service ?? "income_certificate";
      const r1 = await agent.getRequiredDocuments({ service: "income_certificate", _context: context });
      pushToolCall(r1.toolResult, "document");
      const r2 = await agent.getRequiredDocuments({ service: "address_update", _context: context });
      pushToolCall(r2.toolResult, "document");

      if (r1.success) state.requiredDocuments.income = r1.toolResult.result.documents || [];
      if (r2.success) state.requiredDocuments.address = r2.toolResult.result.documents || [];

      if (svc !== "income_certificate" && svc !== "address_update") {
        const r3 = await agent.getRequiredDocuments({ service: svc, _context: context });
        pushToolCall(r3.toolResult, "document");
      }

      if (r1.success || r2.success) {
        const totalDocs = state.requiredDocuments.income.length + state.requiredDocuments.address.length;
        log(`Required documents identified: ${totalDocs} items`);
        eventBus.emitEvent(requestId, {
          type: "agent_completed",
          agent: agentLabel,
          action: task.action,
          taskId: taskKey,
          dependsOn,
          dependencyTaskIds: dependsOn,
          requiredDocuments: state.requiredDocuments,
          durationMs: Date.now() - agentStart,
          status: "COMPLETED",
        });
        task.status = "completed";
        // Store the checklist in the task result so certificate submissions
        // with a declared document dependency consume THIS result.
        return ok({
          documents: {
            income: [...state.requiredDocuments.income],
            address: [...state.requiredDocuments.address],
          },
        });
      }
      log("Document lookup failed");
      return err("Document checklist", "Document lookup failed", "DOCUMENT_LOOKUP_FAILED");
    } else if (task.agent === "government_service" && task.action === "update_address") {
      log("Government Service Agent → update_address via MCP → AddressConnector");
      const r = await agent.updateAddress({
        citizenId: citizenIdFromDeps,
        newAddress: { city, state: activeCitizen.state },
        _context: context,
      });
      pushToolCall(r.toolResult, "government_service");
      if (r.success) {
        const { applicationId, status: appStatus } = r.toolResult.result;
        const appRecord = { id: applicationId, service: "Address Update", status: capitalize(appStatus) };
        state.applications.push(appRecord);
        log(`Address update submitted: ${applicationId}`);

        eventBus.emitEvent(requestId, {
          type: "application_created",
          applicationId,
          service: "Address Update",
          status: capitalize(appStatus),
        });

        return ok({ applicationId });
      }
      log(`Address update failed: ${r.error?.message}`);
      return err("Address Update", r.error?.message, r.error?.code ?? "ADDRESS_UPDATE_FAILED");
    } else if (task.agent === "government_service" && task.action === "apply_income_certificate") {
      // Human-in-the-loop (SIH demo): NEVER submit during initial
      // orchestration. Prepare the application details and stop at
      // READY_FOR_REVIEW — the citizen must click "Approve & Apply" first.
      // Uses the declared document-checklist dependency's output when
      // present; falls back to the shared checklist otherwise.
      const docsFromDep = findDependencyValue(dependencyResults, (res) => res?.documents?.income);
      const incomeDocuments = docsFromDep ? [...docsFromDep.value] : [...state.requiredDocuments.income];
      task.deferred = true;
      state.pendingIncome = {
        citizenId: citizenIdFromDeps,
        documents: incomeDocuments,
        documentsSource: docsFromDep ? `dependency:${docsFromDep.key}` : "shared-checklist",
      };
      log(`Income certificate prepared for citizen review (${incomeDocuments.length} documents); submission deferred until approval`);
      eventBus.emitEvent(requestId, {
        type: "agent_completed",
        agent: agentLabel,
        action: task.action,
        taskId: taskKey,
        dependsOn,
        dependencyTaskIds: dependsOn,
        deferred: true,
        deferredReason: "AWAITING_CITIZEN_APPROVAL",
        durationMs: Date.now() - agentStart,
        status: "COMPLETED",
      });
      return ok({
        deferred: true,
        deferredReason: "AWAITING_CITIZEN_APPROVAL",
        documentsSource: state.pendingIncome.documentsSource,
      });
    } else if (task.agent === "eligibility" && task.action === "check_scheme_eligibility") {
      log("Eligibility Agent → get_scheme_eligibility via MCP → WelfareConnector");
      const r = await agent.checkEligibility({ citizenId: citizenIdFromDeps, _context: context });
      pushToolCall(r.toolResult, "eligibility");
      if (r.success) {
        state.eligibleSchemes = r.toolResult.result.eligible || [];
        log(`${state.eligibleSchemes.length} schemes matched`);
        eventBus.emitEvent(requestId, {
          type: "agent_completed",
          agent: agentLabel,
          action: task.action,
          taskId: taskKey,
          dependsOn,
          dependencyTaskIds: dependsOn,
          eligibleCount: state.eligibleSchemes.length,
          durationMs: Date.now() - agentStart,
          status: "COMPLETED",
        });
        task.status = "completed";
        return ok({ eligibleCount: state.eligibleSchemes.length });
      }
      log(`Eligibility check failed: ${r.error?.message}`);
      return err("Scheme Eligibility", r.error?.message, r.error?.code ?? "ELIGIBILITY_CHECK_FAILED");
    } else if (task.agent === "status" && task.action === "check_application_status") {
      // Application id resolution preserves provenance: explicit task input
      // first, then a declared dependency's application, then shared state.
      const appFromDep = findDependencyValue(dependencyResults, (res) => res?.applicationId);
      const appId =
        task.params?.applicationId ??
        task.input?.applicationId ??
        appFromDep?.value ??
        state.applications[0]?.id ??
        getApplications()[0]?.id;
      const applicationIdSource = appFromDep
        ? `dependency:${appFromDep.key}`
        : (task.params?.applicationId ?? task.input?.applicationId)
          ? "input"
          : "shared-state";
      log(`Status Agent → check_application_status (${appId}) via MCP`);
      const r = await agent.checkStatus({ applicationId: appId, _context: context });
      pushToolCall(r.toolResult, "status");
      if (r.success) {
        log(`Status for ${appId}: ${r.toolResult.result.displayStatus}`);
        eventBus.emitEvent(requestId, {
          type: "agent_completed",
          agent: agentLabel,
          action: task.action,
          taskId: taskKey,
          dependsOn,
          dependencyTaskIds: dependsOn,
          applicationStatus: r.toolResult.result.displayStatus,
          durationMs: Date.now() - agentStart,
          status: "COMPLETED",
        });
        task.status = "completed";
        return ok({
          applicationId: appId,
          applicationIdSource,
        });
      }
      log(`Status lookup failed: ${r.error?.message}`);
      return err("Application status lookup", r.error?.message, r.error?.code ?? "STATUS_LOOKUP_FAILED");
    } else if (task.agent === "rag" && task.action === "search_knowledge") {
      log(`RAG Agent → querying OpenRAG knowledge layer for "${task.params?.query ?? task.input?.query ?? query}"`);

      eventBus.emitEvent(requestId, {
        type: "rag_started",
        agent: agentLabel,
        action: task.action,
        taskId: taskKey,
        dependsOn,
        query: task.params?.query ?? task.input?.query ?? query,
        timestamp: nowIso(),
      });

      eventBus.emitEvent(requestId, {
        type: "rag_search_started",
        query: task.params?.query ?? task.input?.query ?? query,
        timestamp: nowIso(),
      });

      const ragSearchStart = Date.now();
      const r = await agent.executeTask(task, { query: task.params?.query ?? task.input?.query ?? query, requestId });
      const searchDurationMs = Date.now() - ragSearchStart;

      if (r && r.status === "COMPLETED") {
        task.status = "completed";
        state.knowledgeResponse = r;

        eventBus.emitEvent(requestId, {
          type: "rag_search_completed",
          query: r.query,
          retrievedChunks: r.retrievedChunks,
          durationMs: searchDurationMs,
          provider: r.provider,
          sourcesCount: (r.sources || []).length,
        });

        eventBus.emitEvent(requestId, {
          type: "rag_completed",
          agent: agentLabel,
          action: task.action,
          taskId: taskKey,
          dependsOn,
          answer: r.answer,
          sources: r.sources,
          grounded: r.grounded,
          retrievalLatencyMs: r.retrievalLatencyMs,
          provider: r.provider,
          durationMs: Date.now() - agentStart,
          status: "COMPLETED",
        });

        state.toolCalls.push({
          toolCallId: `TOOL-RAG-${Date.now()}`,
          tool: "search_knowledge",
          agent: "RAG Agent",
          connector: "OpenRAGConnector",
          status: "COMPLETED",
          durationMs: searchDurationMs,
          timestamp: nowIso(),
          metadata: {
            chunks: r.retrievedChunks,
            provider: r.provider,
            grounded: r.grounded,
          },
        });

        log(`RAG retrieved ${r.retrievedChunks} chunks (${r.provider}, ${searchDurationMs}ms)`);
        task.status = "completed";
        return ok();
      }
      log(`RAG search failed`);

      eventBus.emitEvent(requestId, {
        type: "rag_failed",
        agent: agentLabel,
        action: task.action,
        taskId: taskKey,
        dependsOn,
        error: "Knowledge retrieval failed",
        durationMs: Date.now() - agentStart,
        status: "FAILED",
      });
      return err("Knowledge retrieval", "Knowledge retrieval failed", "KNOWLEDGE_RETRIEVAL_FAILED");
    } else if (task.agent === "status" && task.action === "aggregate_results") {
      log("Status Agent aggregating results");
      return ok();
    } else {
      task.status = "skipped";
      state.taskResults[taskKey] = { status: "skipped", action: task.action, agent: agentLabel, attempts: 1 };
      task.attempts = 1;
      log(`Skipped unknown task ${task.action}`);
      eventBus.emitEvent(requestId, {
        type: "agent_completed",
        agent: agentLabel,
        action: task.action,
        taskId: taskKey,
        dependsOn,
        status: "SKIPPED",
        durationMs: Date.now() - agentStart,
      });
      // Skipped tasks are terminal and never retried.
      return { status: "skipped" };
    }
  };

  // Test seam (§14): deterministic failure injection without touching
  // production agents. Tests may supply `exec.runAttempt`.
  const runAttempt = exec.runAttempt ?? defaultRunAttempt;

  // Retry driver: only THIS task is re-attempted (dependencies never re-run).
  // Intermediate failures stay internal; only the final outcome is recorded.
  const maxAttempts = exec.retry?.maxAttempts ?? getRetryConfig().maxAttempts;
  const final = await executeWithRetry({
    task,
    maxAttempts,
    attempt: async () => {
      try {
        return await runAttempt();
      } catch (e) {
        return { status: "failed", error: normalizeTaskError(e, task.action) };
      }
    },
    onRetry: async ({ attempt, error }) => {
      log(`Task ${task.action} attempt ${attempt} failed (${error.errorCode}); retrying (${attempt + 1}/${maxAttempts})`);
      eventBus.emitEvent(requestId, {
        type: "agent_retrying",
        agent: agentLabel,
        action: task.action,
        taskId: taskKey,
        tool: task.tool,
        dependsOn,
        dependencyTaskIds: dependsOn,
        attempt: attempt + 1,
        maxAttempts,
        errorCode: error.errorCode,
        retryable: true,
        status: "RETRYING",
      });
    },
  });

  task.attempts = final.attempts;

  if (final.status === "completed") {
    task.status = "completed";
    const extra = final.outcome?.extra || {};
    state.taskResults[taskKey] = {
      status: "completed",
      action: task.action,
      agent: agentLabel,
      ...extra,
      attempts: final.attempts,
      ...(final.attempts > 1 ? { recovered: true } : {}),
    };
    eventBus.emitEvent(requestId, {
      type: "agent_completed",
      agent: agentLabel,
      action: task.action,
      taskId: taskKey,
      dependsOn,
      dependencyTaskIds: dependsOn,
      attempts: final.attempts,
      ...(final.attempts > 1 ? { recovered: true } : {}),
      durationMs: Date.now() - agentStart,
      status: "COMPLETED",
    });
    return "completed";
  }

  if (final.status === "skipped") {
    return "skipped";
  }

  // Permanent failure: record once, with structured error info. Dependents
  // block via the Step 2 scheduler; independent branches continue.
  const failure = final.error || normalizeTaskError(undefined, task.action);
  task.status = "failed";
  task.errorCode = failure.errorCode;
  failed.push(failure.failedLabel);
  state.taskResults[taskKey] = {
    status: "failed",
    action: task.action,
    agent: agentLabel,
    error: failure.message,
    errorCode: failure.errorCode,
    retryable: failure.retryable,
    attempts: final.attempts,
  };
  log(`Task ${task.action} failed after ${final.attempts} attempt(s): ${failure.message} (${failure.errorCode})`);
  eventBus.emitEvent(requestId, {
    type: "agent_failed",
    agent: agentLabel,
    action: task.action,
    taskId: taskKey,
    dependsOn,
    dependencyTaskIds: dependsOn,
    error: failure.message,
    errorCode: failure.errorCode,
    retryable: failure.retryable,
    attempts: final.attempts,
    durationMs: Date.now() - agentStart,
    status: "FAILED",
  });
  return "failed";
}

export async function startOrchestration(query, providedRequestId = null, citizenOverride = null) {
  const requestId = providedRequestId || genRequestId();
  const activeCitizen = resolveActiveCitizen(citizenOverride);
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
    // Phase 6 Step 1: the planner may return a structured planning failure
    // (both LLM and fallback unable to plan). Fail fast with a traceable
    // error instead of executing an empty/unrelated plan.
    if (plan && plan.success === false && plan.stage === "planning") {
      eventBus.emitEvent(requestId, {
        type: "planner_failed",
        requestId,
        status: "FAILED",
        errorCode: plan.errorCode,
        error: plan.message,
      });
      throw new Error(`${plan.errorCode}: ${plan.message}`);
    }
    const plannerDurationMs = Date.now() - plannerStart;
    const city = plan.entities?.city || activeCitizen.city;

    eventBus.emitEvent(requestId, {
      type: "planner_completed",
      requestId,
      planId: plan.planId || null,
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
    const failed = [];
    // Shared execution state (replaces the previous closure scalars so the
    // extracted single-task runner can read and update them).
    const state = {
      applications: [],
      eligibleSchemes: [],
      requiredDocuments: { income: [], address: [] },
      knowledgeResponse: null,
      identityOk: false,
      taskResults: {},
      toolCalls,
      // Human-in-the-loop: set when an income-certificate task is prepared
      // but NOT submitted (awaits citizen approval via /approve).
      pendingIncome: null,
    };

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

    // 3. Dependency-aware Agent Execution (Phase 6 Step 2)
    // Tasks execute only when ALL dependencies completed; dependents of
    // failed/blocked/skipped tasks are marked blocked; independent branches
    // continue. Ready tasks run sequentially in plan order (no workers yet).
    const exec = { requestId, query, city, planId: plan.planId || null, log, pushToolCall, failed, state, activeCitizen };

    const onBlocked = async (task, reason) => {
      const taskKey = getTaskKey(task);
      const agentLabel = AGENT_LABELS[task.agent] || task.agent;
      task.status = "blocked";
      task.blockedReason = reason;
      failed.push(`${task.action} (blocked: ${reason})`);
      state.taskResults[taskKey] = { status: "blocked", action: task.action, agent: agentLabel, reason };
      log(`Task ${task.action} blocked: ${reason}`);
      eventBus.emitEvent(requestId, {
        type: "agent_blocked",
        agent: agentLabel,
        action: task.action,
        taskId: taskKey,
        dependsOn: getTaskDeps(task),
        reason,
        status: "BLOCKED",
      });
    };

    const { order: executionOrder } = await runDependencyScheduler(plan.tasks, {
      execute: (task) => executeSingleTask(task, exec),
      onBlocked,
      requestId,
      planId: plan.planId || null,
    });
    log(`Execution order: ${executionOrder.join(" -> ")}`);

    const { applications, eligibleSchemes, requiredDocuments, knowledgeResponse, identityOk } = state;

    log("Orchestration completed");
    // Human-in-the-loop: when an income-certificate application was prepared
    // but deferred, stop here at READY_FOR_REVIEW. No application ID exists
    // yet — submission happens only via explicit approval.
    const awaitingApproval = state.pendingIncome !== null;
    const pendingApplication = awaitingApproval
      ? buildPendingApplication({
          activeCitizen,
          requiredDocuments,
          eligibleSchemes,
          query,
          city,
        })
      : null;
    const status = awaitingApproval
      ? APPROVAL_STATES.READY_FOR_REVIEW
      : failed.length === 0 ? "COMPLETED" : failed.length < plan.tasks.length ? "PARTIAL" : "FAILED";
    const summary = buildSummary({ intent: plan.intent, city, identityOk, applications, eligibleSchemes, requiredDocuments, failed });
    const durationMs = Date.now() - orchStart;

    const result = {
      success: true,
      requestId,
      status,
      // Human-in-the-loop state machine: PREPARING -> READY_FOR_REVIEW ->
      // APPROVED -> SUBMITTING -> SUBMITTED. Initial orchestration stops at
      // READY_FOR_REVIEW when an application awaits citizen approval.
      approvalState: awaitingApproval ? APPROVAL_STATES.READY_FOR_REVIEW : null,
      pendingApplication,
      request: { text: query, city },
      planner: plan.plannerMeta || { type: "fallback", framework: "rule-based" },
      plan: { intent: plan.intent, entities: plan.entities, tasks: plan.tasks, plannerMeta: plan.plannerMeta },
      tasks: plan.tasks.map((t) => ({
        id: t.id,
        agent: t.agentLabel,
        action: t.action,
        tool: t.tool,
        status: t.status,
        dependsOn: getTaskDeps(t),
        attempts: t.attempts ?? 1,
        ...(t.deferred ? { deferred: true } : {}),
        ...(t.errorCode ? { errorCode: t.errorCode } : {}),
        ...(t.blockedReason ? { blockedReason: t.blockedReason } : {}),
        ...(state.taskResults[getTaskKey(t)]?.recovered ? { recovered: true } : {}),
      })),
      executionOrder,
      citizen: activeCitizen,
      agentActivities,
      toolCalls,
      applications,
      eligibleSchemes,
      requiredDocuments,
      // Lean per-task results keyed by task id (provenance-preserving:
      // taskResults.T1 is T1's own result). No document contents or full
      // citizen objects are stored here, so this is safe to expose.
      taskResults: state.taskResults,
      knowledge: knowledgeResponse,
      summary,
      durationMs,
      timestamp: new Date().toISOString(),
    };

    // Store final record in history
    try { addRequest(result); } catch { /* never fail orchestration on history */ }

    // Human-in-the-loop: notify the Review screen that the prepared
    // application is ready (no application ID exists at this point).
    if (awaitingApproval) {
      eventBus.emitEvent(requestId, {
        type: "application_ready_for_review",
        requestId,
        applicationType: pendingApplication.type,
        status: APPROVAL_STATES.READY_FOR_REVIEW,
        pendingApplication,
      });
    }

    // Final completion event
    eventBus.emitEvent(requestId, {
      type: "orchestration_completed",
      requestId,
      status,
      durationMs,
      applicationsCreated: applications.length,
      eligibleSchemesCount: eligibleSchemes.length,
      requiredDocumentsCount: (requiredDocuments.income || []).length + (requiredDocuments.address || []).length,
      knowledge: knowledgeResponse,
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
      errorCode: fatalError?.code || undefined,
      error: fatalError?.message || "Fatal orchestration error",
      details: fatalError?.details || undefined,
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

export async function orchestrate(query, citizenOverride = null) {
  return startOrchestration(query, null, citizenOverride);
}

function capitalize(s = "") {
  return s.toLowerCase().replace(/_/g, " ").replace(/\b\w/g, (c) => c.toUpperCase());
}
