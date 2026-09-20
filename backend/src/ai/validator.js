import { PlanSchema, ALLOWED_INTENTS, ALLOWED_AGENTS, ALLOWED_TOOLS } from "./schemas.js";

const AGENT_LABELS = {
  identity: "Identity Agent",
  document: "Document Agent",
  government_service: "Government Service Agent",
  eligibility: "Eligibility Agent",
  status: "Status Agent",
};

export function validatePlan(rawPlan) {
  const errors = [];

  if (!rawPlan || typeof rawPlan !== "object") {
    return {
      isValid: false,
      errors: ["Plan output must be a non-null object"],
      sanitizedPlan: null,
    };
  }

  // 1. Zod Schema validation
  const parseResult = PlanSchema.safeParse(rawPlan);
  if (!parseResult.success) {
    const zodIssues = parseResult.error.issues.map((i) => `${i.path.join(".")}: ${i.message}`);
    return {
      isValid: false,
      errors: zodIssues,
      sanitizedPlan: null,
    };
  }

  const plan = parseResult.data;

  // 2. Intent validation
  if (!ALLOWED_INTENTS.includes(plan.intent)) {
    errors.push(`Invalid intent '${plan.intent}'. Allowed: ${ALLOWED_INTENTS.join(", ")}`);
  }

  // 3. Task array validation
  if (!Array.isArray(plan.tasks) || plan.tasks.length === 0) {
    errors.push("Plan tasks must be a non-empty array");
  }

  const sanitizedTasks = [];
  let taskIndex = 0;

  for (const task of plan.tasks) {
    taskIndex++;
    const taskId = task.taskId || `TASK-${String(taskIndex).padStart(3, "0")}`;

    // Agent check
    if (!ALLOWED_AGENTS.includes(task.agent)) {
      errors.push(`Task ${taskId} uses unauthorized agent '${task.agent}'. Allowed: ${ALLOWED_AGENTS.join(", ")}`);
      continue;
    }

    // Tool / Action check
    if (task.tool && !ALLOWED_TOOLS.includes(task.tool)) {
      errors.push(`Task ${taskId} uses unauthorized tool '${task.tool}'. Allowed: ${ALLOWED_TOOLS.join(", ")}`);
      continue;
    }

    // Known action sanity for agent
    if (task.agent === "identity" && task.action !== "verify_identity") {
      errors.push(`Task ${taskId}: Identity Agent only supports 'verify_identity' action`);
    } else if (task.agent === "document" && task.action !== "get_required_documents") {
      errors.push(`Task ${taskId}: Document Agent only supports 'get_required_documents' action`);
    } else if (task.agent === "eligibility" && task.action !== "check_scheme_eligibility") {
      errors.push(`Task ${taskId}: Eligibility Agent only supports 'check_scheme_eligibility' action`);
    } else if (
      task.agent === "government_service" &&
      task.action !== "update_address" &&
      task.action !== "apply_income_certificate"
    ) {
      errors.push(`Task ${taskId}: Government Service Agent only supports 'update_address' or 'apply_income_certificate'`);
    } else if (
      task.agent === "status" &&
      task.action !== "check_application_status" &&
      task.action !== "aggregate_results"
    ) {
      errors.push(`Task ${taskId}: Status Agent only supports 'check_application_status' or 'aggregate_results'`);
    }

    sanitizedTasks.push({
      id: taskId,
      agent: task.agent,
      agentLabel: AGENT_LABELS[task.agent] || task.agent,
      action: task.action,
      tool: task.tool || (task.action === "aggregate_results" ? null : task.action),
      params: task.params || {},
      description: task.description || "",
      status: "pending",
    });
  }

  // 4. Structural Guarantee: Always ensure Identity check is at the start and status aggregation at the end
  if (sanitizedTasks.length > 0) {
    const hasIdentity = sanitizedTasks.some((t) => t.agent === "identity");
    if (!hasIdentity) {
      sanitizedTasks.unshift({
        id: "TASK-001",
        agent: "identity",
        agentLabel: "Identity Agent",
        action: "verify_identity",
        tool: "verify_identity",
        params: {},
        description: "Verify citizen identity",
        status: "pending",
      });
    }

    const hasStatus = sanitizedTasks.some((t) => t.action === "aggregate_results");
    if (!hasStatus) {
      sanitizedTasks.push({
        id: `TASK-${String(sanitizedTasks.length + 1).padStart(3, "0")}`,
        agent: "status",
        agentLabel: "Status Agent",
        action: "aggregate_results",
        tool: null,
        params: {},
        description: "Aggregate orchestration results",
        status: "pending",
      });
    }
  }

  if (errors.length > 0) {
    return {
      isValid: false,
      errors,
      sanitizedPlan: null,
    };
  }

  return {
    isValid: true,
    errors: [],
    sanitizedPlan: {
      intent: plan.intent,
      entities: {
        city: plan.entities?.city || null,
        applicationId: plan.entities?.applicationId || null,
        services: plan.entities?.services || [],
      },
      tasks: sanitizedTasks,
    },
  };
}
