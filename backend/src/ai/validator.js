import { PlanSchema, ALLOWED_INTENTS, ALLOWED_AGENTS, ALLOWED_TOOLS } from "./schemas.js";
import {
  isAgentActionAllowed,
  isAgentToolCompatible,
  getKnownTools,
} from "./capabilities.js";

const AGENT_LABELS = {
  identity: "Identity Agent",
  document: "Document Agent",
  government_service: "Government Service Agent",
  eligibility: "Eligibility Agent",
  status: "Status Agent",
  rag: "RAG Agent",
};

export function genPlanId() {
  const rand = Math.random().toString(36).slice(2, 6).toUpperCase();
  return `PLAN-${Date.now()}-${rand}`;
}

// ---------------------------------------------------------------------------
// Normalization: raw LLM / fallback output -> canonical raw shape.
// Accepts common aliases so arbitrary-but-close LLM JSON never reaches the
// orchestrator unvalidated:
//   task.id | task.taskId        -> taskId
//   task.params | task.input     -> params + input (both)
//   task.dependencies | task.dependsOn -> dependsOn
// Also accepts a JSON string (with optional ``` fences) and parses it.
// Returns { plan } on success or { error } when the payload is unparseable.
// ---------------------------------------------------------------------------
export function normalizePlan(rawPlan) {
  let plan = rawPlan;

  if (typeof plan === "string") {
    const text = plan.replace(/^```(?:json)?\s*/i, "").replace(/```\s*$/i, "").trim();
    if (!text) return { error: "Plan output is an empty string" };
    try {
      plan = JSON.parse(text);
    } catch (e) {
      return { error: `Plan output is malformed JSON: ${e.message}` };
    }
  }

  if (!plan || typeof plan !== "object" || Array.isArray(plan)) {
    return { error: "Plan output must be a non-null object" };
  }

  const normalized = { ...plan };

  if (!Array.isArray(normalized.tasks)) {
    return { plan: normalized };
  }

  normalized.tasks = normalized.tasks.map((t, idx) => {
    if (!t || typeof t !== "object" || Array.isArray(t)) return t;
    const out = { ...t };
    // id <-> taskId
    if (out.taskId === undefined && out.id !== undefined) out.taskId = out.id;
    // params <-> input (canonical Phase-6 name is `input`; `params` kept for compat)
    if (out.input === undefined && out.params !== undefined) out.input = out.params;
    if (out.params === undefined && out.input !== undefined) out.params = out.input;
    // dependencies <-> dependsOn (canonical name is `dependsOn`)
    if (out.dependsOn === undefined && out.dependencies !== undefined) out.dependsOn = out.dependencies;
    if (out.taskId === undefined) out.taskId = `TASK-${String(idx + 1).padStart(3, "0")}`;
    if (out.dependsOn === undefined) out.dependsOn = [];
    return out;
  });

  return { plan: normalized };
}

// Detect a cycle in the task dependency graph. Returns an array describing
// the cycle (e.g. ["T1", "T2", "T1"]) or null when acyclic.
export function findDependencyCycle(taskIds, depMap) {
  const visited = new Set();
  const stack = [];

  const visit = (id) => {
    if (stack.includes(id)) {
      return [...stack.slice(stack.indexOf(id)), id];
    }
    if (visited.has(id)) return null;
    visited.add(id);
    stack.push(id);
    for (const dep of depMap.get(id) || []) {
      const cycle = visit(dep);
      if (cycle) return cycle;
    }
    stack.pop();
    return null;
  };

  for (const id of taskIds) {
    const cycle = visit(id);
    if (cycle) return cycle;
  }
  return null;
}

export function validatePlan(rawPlan) {
  // 0. Normalize (aliases + JSON-string parsing)
  const normalized = normalizePlan(rawPlan);
  if (normalized.error) {
    return { isValid: false, errors: [normalized.error], sanitizedPlan: null };
  }
  const raw = normalized.plan;

  // 1. Zod schema validation (types, enums, non-empty tasks, required fields)
  const parseResult = PlanSchema.safeParse(raw);
  if (!parseResult.success) {
    const zodIssues = parseResult.error.issues.map((i) => `${i.path.join(".") || "(root)"}: ${i.message}`);
    return { isValid: false, errors: zodIssues, sanitizedPlan: null };
  }

  const plan = parseResult.data;
  const errors = [];

  // 2. Intent validation (redundant with zod enum, kept for clear messages)
  if (!ALLOWED_INTENTS.includes(plan.intent)) {
    errors.push(`Invalid intent '${plan.intent}'. Allowed: ${ALLOWED_INTENTS.join(", ")}`);
  }

  // 3. Task array must be non-empty (zod min(1) covers it; explicit message here)
  if (!Array.isArray(plan.tasks) || plan.tasks.length === 0) {
    errors.push("Plan tasks must be a non-empty array");
    return { isValid: false, errors, sanitizedPlan: null };
  }

  // 4. Per-task semantic checks
  const knownTools = getKnownTools();
  const seenIds = new Set();
  const duplicateIds = new Set();
  const depMap = new Map();

  for (const task of plan.tasks) {
    if (!task || typeof task !== "object" || Array.isArray(task)) {
      errors.push("Malformed task structure: each task must be an object with taskId, agent, action, description");
      continue;
    }
    const taskId = task.taskId;

    // 4a. Duplicate task IDs
    if (seenIds.has(taskId)) duplicateIds.add(taskId);
    seenIds.add(taskId);

    // 4b. Unknown agent
    if (!ALLOWED_AGENTS.includes(task.agent)) {
      errors.push(
        `Task ${taskId} uses unknown agent '${task.agent}'. Allowed: ${ALLOWED_AGENTS.join(", ")}`
      );
      continue; // skip combo checks for unknown agents
    }

    // 4c. Unknown tool (null is only legal for internal aggregation)
    const tool = task.tool ?? null;
    if (tool !== null && tool !== undefined && !knownTools.includes(tool) && !ALLOWED_TOOLS.includes(tool)) {
      errors.push(`Task ${taskId} uses unknown tool '${tool}'. Allowed: ${ALLOWED_TOOLS.join(", ")}`);
    }

    // 4d. Invalid agent/tool/action combination (single reusable rule)
    if (!isAgentActionAllowed(task.agent, task.action)) {
      errors.push(
        `Task ${taskId}: agent '${task.agent}' cannot perform action '${task.action}'`
      );
    } else if (!isAgentToolCompatible(task.agent, task.action, tool)) {
      errors.push(
        `Task ${taskId}: tool '${tool}' is not compatible with agent '${task.agent}' action '${task.action}'`
      );
    }

    // 4e. Dependency references: must exist, no self-dependencies
    const deps = Array.isArray(task.dependsOn) ? task.dependsOn : [];
    for (const dep of deps) {
      if (dep === taskId) {
        errors.push(`Task ${taskId} depends on itself (self-dependency is not allowed)`);
      }
    }
    depMap.set(taskId, deps);
  }

  if (duplicateIds.size > 0) {
    for (const id of duplicateIds) errors.push(`Duplicate task ID '${id}'`);
  }

  // 4f. Invalid dependency references (unknown task IDs)
  for (const [taskId, deps] of depMap) {
    for (const dep of deps) {
      if (!seenIds.has(dep)) {
        errors.push(`Task ${taskId} depends on unknown task '${dep}'`);
      }
    }
  }

  // 4g. Circular dependencies
  const cycle = findDependencyCycle([...seenIds], depMap);
  if (cycle) {
    errors.push(`Circular dependency detected: ${cycle.join(" -> ")}`);
  }

  if (errors.length > 0) {
    return { isValid: false, errors, sanitizedPlan: null };
  }

  // 5. Build canonical sanitized tasks (compat: both id/taskId, params/input)
  const sanitizedTasks = plan.tasks.map((task) => {
    const taskId = task.taskId;
    const params = task.params ?? task.input ?? {};
    const dependsOn = [...(task.dependsOn ?? task.dependencies ?? [])];
    return {
      id: taskId,
      taskId,
      agent: task.agent,
      agentLabel: AGENT_LABELS[task.agent] || task.agent,
      action: task.action,
      tool: task.tool ?? (task.action === "aggregate_results" ? null : task.action),
      params,
      input: params,
      description: task.description || "",
      dependsOn,
      dependencies: dependsOn,
      status: "pending",
    };
  });

  // 6. Structural guarantee: identity verification first, status aggregation last.
  // (Preserved from the pre-Phase-6 validator; dependency edges are wired so
  // later Phase-6 steps can execute the graph.)
  if (sanitizedTasks.length > 0) {
    const existingIds = new Set(sanitizedTasks.map((t) => t.id));
    const freshId = (base) => {
      let candidate = base;
      let i = 1;
      while (existingIds.has(candidate)) candidate = `${base}-A${i++}`;
      existingIds.add(candidate);
      return candidate;
    };

    const hasIdentity = sanitizedTasks.some((t) => t.agent === "identity");
    if (!hasIdentity) {
      const id = freshId("TASK-001");
      sanitizedTasks.unshift({
        id,
        taskId: id,
        agent: "identity",
        agentLabel: "Identity Agent",
        action: "verify_identity",
        tool: "verify_identity",
        params: {},
        input: {},
        description: "Verify citizen identity",
        dependsOn: [],
        dependencies: [],
        status: "pending",
      });
    }

    const hasStatus = sanitizedTasks.some((t) => t.action === "aggregate_results");
    if (!hasStatus) {
      const id = freshId(`TASK-${String(sanitizedTasks.length + 1).padStart(3, "0")}`);
      const tailDep = sanitizedTasks.length > 0 ? [sanitizedTasks[sanitizedTasks.length - 1].id] : [];
      sanitizedTasks.push({
        id,
        taskId: id,
        agent: "status",
        agentLabel: "Status Agent",
        action: "aggregate_results",
        tool: null,
        params: {},
        input: {},
        description: "Aggregate orchestration results",
        dependsOn: tailDep,
        dependencies: tailDep,
        status: "pending",
      });
    }
  }

  return {
    isValid: true,
    errors: [],
    sanitizedPlan: {
      planId: plan.planId || genPlanId(),
      intent: plan.intent,
      entities: {
        city: plan.entities?.city || null,
        applicationId: plan.entities?.applicationId || null,
        services: plan.entities?.services || [],
      },
      tasks: sanitizedTasks,
      plannerSource: plan.plannerSource || "llm",
    },
  };
}

// Reusable agent/tool compatibility check for the orchestrator (Phase 6 Step 2+).
export function isTaskCompatible(task = {}) {
  const agent = task.agent;
  const action = task.action;
  const tool = task.tool ?? null;
  if (!ALLOWED_AGENTS.includes(agent)) return false;
  if (!isAgentActionAllowed(agent, action)) return false;
  return isAgentToolCompatible(agent, action, tool);
}
