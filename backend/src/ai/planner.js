import { runPlannerChain } from "./plannerChain.js";
import { validatePlan } from "./validator.js";
import { isLlmConfigured, getLlmMetadata } from "./llm.js";
import { recordEvaluation } from "./evaluation.js";
import { planRequest as fallbackPlanRequest } from "../agents/planner.js";

export async function planRequestWithAi(query = "", requestId = null) {
  const start = Date.now();
  const llmMeta = getLlmMetadata();

  // Case B: LLM is not configured -> Deterministic Rule-Based Fallback
  if (!isLlmConfigured()) {
    const fallbackPlan = fallbackPlanRequest(query);
    const latencyMs = Date.now() - start;

    recordEvaluation({
      requestId,
      query,
      plannerType: "fallback",
      framework: "rule-based",
      model: null,
      intent: fallbackPlan.intent,
      taskCount: fallbackPlan.tasks.length,
      latencyMs,
      fallbackUsed: false,
      validationPassed: true,
    });

    return {
      ...fallbackPlan,
      plannerMeta: {
        type: "fallback",
        framework: "rule-based",
        model: null,
        validationPassed: true,
        fallbackUsed: false,
        latencyMs,
      },
    };
  }

  // Case A: LLM is configured -> Try LangChain Planner Chain
  try {
    const rawOutput = await runPlannerChain(query);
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

      return {
        ...validation.sanitizedPlan,
        plannerMeta: {
          type: "llm",
          framework: "langchain",
          model: llmMeta.model,
          validationPassed: true,
          fallbackUsed: false,
          latencyMs,
        },
      };
    }

    // Case C: Plan output failed validation -> Fallback to deterministic planner
    console.warn(`[Planner] LLM generated invalid plan for '${query}'. Errors:`, validation.errors);
    const fallbackPlan = fallbackPlanRequest(query);

    recordEvaluation({
      requestId,
      query,
      plannerType: "llm",
      framework: "langchain",
      model: llmMeta.model,
      intent: fallbackPlan.intent,
      taskCount: fallbackPlan.tasks.length,
      latencyMs,
      fallbackUsed: true,
      validationPassed: false,
      validationErrors: validation.errors,
    });

    return {
      ...fallbackPlan,
      plannerMeta: {
        type: "fallback",
        framework: "rule-based",
        model: llmMeta.model,
        validationPassed: false,
        fallbackUsed: true,
        validationErrors: validation.errors,
        latencyMs,
      },
    };
  } catch (err) {
    // LLM execution error (network, timeout, etc.) -> Fallback to deterministic planner
    const latencyMs = Date.now() - start;
    console.warn(`[Planner] LangChain LLM planning failed (${err.message}). Falling back to rule-based planner.`);
    const fallbackPlan = fallbackPlanRequest(query);

    recordEvaluation({
      requestId,
      query,
      plannerType: "llm",
      framework: "langchain",
      model: llmMeta.model,
      intent: fallbackPlan.intent,
      taskCount: fallbackPlan.tasks.length,
      latencyMs,
      fallbackUsed: true,
      validationPassed: false,
      validationErrors: [err.message],
    });

    return {
      ...fallbackPlan,
      plannerMeta: {
        type: "fallback",
        framework: "rule-based",
        model: llmMeta.model,
        validationPassed: false,
        fallbackUsed: true,
        error: err.message,
        latencyMs,
      },
    };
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
