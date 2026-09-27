import { runPlannerChain } from "./plannerChain.js";
import { validatePlan, genPlanId } from "./validator.js";
import { isLlmConfigured, getLlmMetadata } from "./llm.js";
import { recordEvaluation } from "./evaluation.js";
import { planRequest as fallbackPlanRequest } from "../agents/planner.js";

// Structured planning failure (Step 8). Returned only when BOTH the LLM
// path and the deterministic fallback cannot produce a usable plan — never
// used to mask a fallback plan that is available.
export function buildPlanningFailure({ query = "", requestId = null, reason = "", validationErrors = [] } = {}) {
  return {
    success: false,
    stage: "planning",
    errorCode: "PLAN_GENERATION_FAILED",
    message: "Unable to generate a valid execution plan.",
    reason,
    validationErrors,
    planId: genPlanId(),
    requestId,
    query,
    intent: "UNKNOWN",
    entities: { city: null, applicationId: null, services: [] },
    tasks: [],
    plannerMeta: {
      type: "none",
      framework: "none",
      model: getLlmMetadata().model,
      validationPassed: false,
      fallbackUsed: true,
      validationErrors,
      latencyMs: 0,
    },
  };
}

function withMeta(plan, meta) {
  return {
    success: true,
    ...plan,
    plannerSource: meta.type === "llm" ? "llm" : "fallback",
    plannerMeta: { ...meta, plannerSource: meta.type === "llm" ? "llm" : "fallback" },
  };
}

function tryFallback(query, reason, validationErrors = []) {
  try {
    const fallbackPlan = fallbackPlanRequest(query);
    // The fallback always emits at least identity + aggregation, so an empty
    // task list here means the fallback itself is broken.
    if (!fallbackPlan || !Array.isArray(fallbackPlan.tasks) || fallbackPlan.tasks.length === 0) {
      return { failed: true, failure: buildPlanningFailure({ query, reason, validationErrors }) };
    }
    // Validate the fallback output through the same gate: the orchestrator
    // must only ever receive validated canonical plans.
    const check = validatePlan(fallbackPlan);
    if (!check.isValid || !check.sanitizedPlan) {
      return {
        failed: true,
        failure: buildPlanningFailure({ query, reason: `Fallback plan invalid: ${reason}`, validationErrors: check.errors }),
      };
    }
    return { failed: false, plan: check.sanitizedPlan };
  } catch (err) {
    return {
      failed: true,
      failure: buildPlanningFailure({ query, reason: `Fallback planner threw: ${err.message}`, validationErrors: [err.message] }),
    };
  }
}

export async function planRequestWithAi(query = "", requestId = null) {
  const start = Date.now();
  const llmMeta = getLlmMetadata();

  // Case B: LLM is not configured -> Deterministic Rule-Based Fallback
  if (!isLlmConfigured()) {
    const outcome = tryFallback(query, "LLM not configured");
    const latencyMs = Date.now() - start;

    if (outcome.failed) {
      recordEvaluation({
        requestId,
        query,
        plannerType: "fallback",
        framework: "rule-based",
        model: null,
        intent: "UNKNOWN",
        taskCount: 0,
        latencyMs,
        fallbackUsed: true,
        validationPassed: false,
        validationErrors: outcome.failure.validationErrors,
      });
      return { ...outcome.failure, plannerMeta: { ...outcome.failure.plannerMeta, latencyMs } };
    }

    recordEvaluation({
      requestId,
      query,
      plannerType: "fallback",
      framework: "rule-based",
      model: null,
      intent: outcome.plan.intent,
      taskCount: outcome.plan.tasks.length,
      latencyMs,
      fallbackUsed: false,
      validationPassed: true,
    });

    return withMeta(outcome.plan, {
      type: "fallback",
      framework: "rule-based",
      model: null,
      validationPassed: true,
      fallbackUsed: false,
      latencyMs,
    });
  }

  // Case A: LLM is configured -> Try LangChain Planner Chain
  try {
    const rawOutput = await runPlannerChain(query);
    // validatePlan normalizes first: JSON strings (incl. malformed JSON),
    // id/taskId, params/input and dependencies/dependsOn aliases.
    const validation = validatePlan(rawOutput);
    const latencyMs = Date.now() - start;

    // Subcase: Plan passes strict validation
    if (validation.isValid && validation.sanitizedPlan) {
      recordEvaluation({
        requestId,
        query,
        plannerType: "llm",
        framework: "langchain",
        model: llmMeta.model,
        intent: validation.sanitizedPlan.intent,
        taskCount: validation.sanitizedPlan.tasks.length,
        latencyMs,
        fallbackUsed: false,
        validationPassed: true,
      });

      return withMeta(validation.sanitizedPlan, {
        type: "llm",
        framework: "langchain",
        model: llmMeta.model,
        validationPassed: true,
        fallbackUsed: false,
        latencyMs,
      });
    }

    // Case C: Plan output failed validation -> Fallback to deterministic planner
    console.warn(`[Planner] LLM generated invalid plan for '${query}'. Errors:`, validation.errors);
    const outcome = tryFallback(query, "LLM output failed validation", validation.errors);

    if (outcome.failed) {
      recordEvaluation({
        requestId,
        query,
        plannerType: "llm",
        framework: "langchain",
        model: llmMeta.model,
        intent: "UNKNOWN",
        taskCount: 0,
        latencyMs,
        fallbackUsed: true,
        validationPassed: false,
        validationErrors: [...validation.errors, ...outcome.failure.validationErrors],
      });
      return { ...outcome.failure, plannerMeta: { ...outcome.failure.plannerMeta, latencyMs } };
    }

    recordEvaluation({
      requestId,
      query,
      plannerType: "llm",
      framework: "langchain",
      model: llmMeta.model,
      intent: outcome.plan.intent,
      taskCount: outcome.plan.tasks.length,
      latencyMs,
      fallbackUsed: true,
      validationPassed: false,
      validationErrors: validation.errors,
    });

    return withMeta(outcome.plan, {
      type: "fallback",
      framework: "rule-based",
      model: llmMeta.model,
      validationPassed: false,
      fallbackUsed: true,
      validationErrors: validation.errors,
      latencyMs,
    });
  } catch (err) {
    // LLM execution error (network, timeout, malformed JSON, etc.) -> Fallback
    const latencyMs = Date.now() - start;
    console.warn(`[Planner] LangChain LLM planning failed (${err.message}). Falling back to rule-based planner.`);
    const outcome = tryFallback(query, `LLM execution failed: ${err.message}`, [err.message]);

    if (outcome.failed) {
      recordEvaluation({
        requestId,
        query,
        plannerType: "llm",
        framework: "langchain",
        model: llmMeta.model,
        intent: "UNKNOWN",
        taskCount: 0,
        latencyMs,
        fallbackUsed: true,
        validationPassed: false,
        validationErrors: [err.message],
      });
      return { ...outcome.failure, plannerMeta: { ...outcome.failure.plannerMeta, latencyMs } };
    }

    recordEvaluation({
      requestId,
      query,
      plannerType: "llm",
      framework: "langchain",
      model: llmMeta.model,
      intent: outcome.plan.intent,
      taskCount: outcome.plan.tasks.length,
      latencyMs,
      fallbackUsed: true,
      validationPassed: false,
      validationErrors: [err.message],
    });

    return withMeta(outcome.plan, {
      type: "fallback",
      framework: "rule-based",
      model: llmMeta.model,
      validationPassed: false,
      fallbackUsed: true,
      error: err.message,
      latencyMs,
    });
  }
}

// Synchronous wrapper for back-compat
export function planRequest(query = "") {
  return fallbackPlanRequest(query);
}

export function planTasks(query = "") {
  return fallbackPlanRequest(query).tasks.map((t) => ({
    id: t.id,
    agent: t.agentLabel,
    action: t.action,
    tool: t.tool,
    status: "pending",
  }));
}
