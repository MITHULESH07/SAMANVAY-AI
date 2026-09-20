import { z } from "zod";

// Allowed intent types
export const ALLOWED_INTENTS = [
  "MULTI_SERVICE_REQUEST",
  "UPDATE_ADDRESS",
  "APPLY_CERTIFICATE",
  "CHECK_ELIGIBILITY",
  "TRACK_APPLICATION",
  "DOCUMENT_INFO",
  "UNKNOWN",
];

// Allowed agent keys
export const ALLOWED_AGENTS = [
  "identity",
  "document",
  "government_service",
  "eligibility",
  "status",
];

// Registered MCP tool actions
export const ALLOWED_TOOLS = [
  "verify_identity",
  "get_required_documents",
  "update_address",
  "apply_income_certificate",
  "get_scheme_eligibility",
  "check_application_status",
];

// Zod schema for a single planned task
export const TaskSchema = z.object({
  taskId: z.string().describe("Unique task identifier, e.g. TASK-001"),
  agent: z.enum(ALLOWED_AGENTS).describe("Target specialized agent key"),
  action: z.string().describe("Specific action or tool name to execute"),
  tool: z.string().nullable().optional().describe("Associated MCP tool name, or null for internal aggregation"),
  params: z.record(z.any()).optional().describe("Optional task execution parameters (e.g. { service: 'income_certificate' }, { applicationId: 'SAM-...' })"),
  description: z.string().describe("Human-readable technical description of what this task does"),
});

// Zod schema for extracted entities
export const EntitiesSchema = z.object({
  city: z.string().nullable().optional().describe("City extracted from query if provided, e.g. Chennai, Mumbai"),
  applicationId: z.string().nullable().optional().describe("Application reference number if provided, e.g. SAM-INC-20491"),
  services: z.array(z.string()).optional().describe("List of services mentioned"),
});

// Full Structured Plan Schema
export const PlanSchema = z.object({
  intent: z.enum(ALLOWED_INTENTS).describe("Classified primary intent of the citizen's request"),
  entities: EntitiesSchema.describe("Entities extracted from the citizen query"),
  tasks: z.array(TaskSchema).min(1).describe("Ordered sequence of executable tasks to fulfill the request"),
});
