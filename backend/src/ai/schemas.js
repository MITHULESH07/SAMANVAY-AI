import { z } from "zod";

// Allowed intent types
export const ALLOWED_INTENTS = [
  "MULTI_SERVICE_REQUEST",
  "UPDATE_ADDRESS",
  "APPLY_CERTIFICATE",
  "CHECK_ELIGIBILITY",
  "TRACK_APPLICATION",
  "DOCUMENT_INFO",
  "KNOWLEDGE_QUERY",
  "UNKNOWN",
];

// Allowed agent keys (canonical — mirrors AGENT_TOOL_MAP in capabilities.js)
export const ALLOWED_AGENTS = [
  "identity",
  "document",
  "government_service",
  "eligibility",
  "status",
  "rag",
];

// Registered MCP tool actions (+ null for internal aggregation steps)
export const ALLOWED_TOOLS = [
  "verify_identity",
  "get_required_documents",
  "update_address",
  "apply_income_certificate",
  "get_scheme_eligibility",
  "check_application_status",
  "search_knowledge",
];

export const ALLOWED_PLANNER_SOURCES = ["llm", "fallback"];

// Task id: TASK-001 style preferred, but any non-empty string id is accepted
// at schema level (uniqueness is enforced semantically in the validator).
const TaskIdSchema = z
  .string()
  .min(1, "taskId must be a non-empty string")
  .describe("Unique task identifier, e.g. TASK-001");

// Dependency list: array of task-id strings. `dependencies` is accepted as a
// legacy alias of `dependsOn` and normalized before schema validation.
const DependsOnSchema = z
  .array(z.string().min(1))
  .optional()
  .describe("Task IDs this task depends on (must exist, no self/circular refs)");

// Task params/input: `input` is the canonical Phase-6 name, `params` is the
// legacy alias used by the orchestrator. Both are accepted; normalized to
// contain both keys downstream for backward compatibility.
const ParamsSchema = z
  .record(z.string(), z.any())
  .optional()
  .describe(
    "Optional task execution parameters (e.g. { service: 'income_certificate' }, { applicationId: 'SAM-...' })"
  );

// Zod schema for a single planned task (raw LLM / fallback output shape)
export const TaskSchema = z.object({
  taskId: TaskIdSchema,
  agent: z.enum(ALLOWED_AGENTS).describe("Target specialized agent key"),
  action: z.string().min(1).describe("Specific action to execute"),
  tool: z.string().nullable().optional().describe("Associated MCP tool name, or null for internal aggregation"),
  params: ParamsSchema,
  input: ParamsSchema,
  description: z.string().describe("Human-readable technical description of what this task does"),
  dependsOn: DependsOnSchema,
  dependencies: z.array(z.string().min(1)).optional().describe("Legacy alias of dependsOn"),
});

// Zod schema for extracted entities
export const EntitiesSchema = z.object({
  city: z.string().nullable().optional().describe("City extracted from query if provided, e.g. Chennai, Mumbai"),
  applicationId: z.string().nullable().optional().describe("Application reference number if provided, e.g. SAM-INC-20491"),
  services: z.array(z.string()).optional().describe("List of services mentioned"),
});

// Full Structured Plan Schema (raw input shape — semantic checks live in validator.js)
export const PlanSchema = z.object({
  planId: z.string().min(1).optional().describe("Unique plan identifier, e.g. PLAN-..."),
  intent: z.enum(ALLOWED_INTENTS).describe("Classified primary intent of the citizen's request"),
  entities: EntitiesSchema.optional().describe("Entities extracted from the citizen query"),
  tasks: z.array(TaskSchema).min(1).describe("Ordered sequence of executable tasks to fulfill the request"),
  plannerSource: z.enum(ALLOWED_PLANNER_SOURCES).optional().describe("Which planner produced this plan"),
});
