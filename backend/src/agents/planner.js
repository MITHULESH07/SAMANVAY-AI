// Structured Planner Agent — intent + entity extraction + task list.
// Deterministic rules (no LLM). Emits the SAME canonical ExecutionPlan
// contract as the LLM planner so the orchestrator never needs to know which
// planner produced the plan. (Phase 6 Step 1)

import { citizen } from "../data/mockData.js";
import { genPlanId } from "../ai/validator.js";

const CITIES = [
  "Chennai", "Mumbai", "Delhi", "Bengaluru", "Bangalore", "Hyderabad",
  "Kolkata", "Pune", "Ahmedabad", "Jaipur", "Lucknow", "Kochi", "Coimbatore",
  "Madurai", "Trichy", "Salem", "Noida", "Gurgaon", "Bhopal", "Patna",
];

const AGENT_LABELS = {
  identity: "Identity Agent",
  document: "Document Agent",
  government_service: "Government Service Agent",
  eligibility: "Eligibility Agent",
  status: "Status Agent",
  rag: "RAG Agent",
};

function extractCity(query) {
  const q = query.toLowerCase();
  for (const c of CITIES) {
    if (q.includes(c.toLowerCase())) return c;
  }
  // "moved to X" / "shifted to X" / "in X" pattern
  const m = query.match(/(?:moved?\s+to|shifted?\s+to|relocat\w*\s+to|in)\s+([A-Z][a-z]+)/);
  if (m) return m[1];
  return null;
}

function extractApplicationId(query) {
  const m = query.match(/SAM-[A-Z]+-\d[\d-]*/i);
  return m ? m[0].toUpperCase() : null;
}

function detectServices(q) {
  const s = [];
  if (q.includes("address") || q.includes("moved") || q.includes("shifted") || q.includes("relocat")) s.push("address_update");
  if (q.includes("income") || q.includes("certificate")) s.push("income_certificate");
  if (q.includes("scheme") || q.includes("eligible") || q.includes("eligibility") || q.includes("yojana") || q.includes("benefit")) s.push("scheme_eligibility");
  if (q.includes("document") || q.includes("what is") || q.includes("what are") || q.includes("how to") || q.includes("tell me") || q.includes("rules") || q.includes("guidelines")) s.push("knowledge_query");
  if (q.includes("track") || q.includes("status") || q.includes("application") || /sam-[a-z]+-/i.test(q)) s.push("track_status");
  return [...new Set(s)];
}

export function planRequest(query = "") {
  const q = query.toLowerCase();
  const city = extractCity(query) || null;
  const applicationId = extractApplicationId(query);
  const detected = detectServices(q);

  let intent = "KNOWLEDGE_QUERY";
  const realServices = detected.filter((d) => d === "address_update" || d === "income_certificate" || d === "scheme_eligibility");
  const wantsKnowledge = detected.includes("knowledge_query");
  const wantsTrack = detected.includes("track_status");

  if (detected.length === 0) {
    // No recognizable service: do NOT invent an unrelated plan.
    // Emit a minimal safe no-op plan (identity + aggregation).
    intent = "UNKNOWN";
  } else if (wantsTrack && realServices.length === 0) {
    intent = "TRACK_APPLICATION";
  } else if (wantsKnowledge && realServices.length === 0) {
    intent = "KNOWLEDGE_QUERY";
  } else if (realServices.length >= 2 || (realServices.length >= 1 && wantsKnowledge)) {
    intent = "MULTI_SERVICE_REQUEST";
  } else if (realServices.includes("address_update")) {
    intent = "UPDATE_ADDRESS";
  } else if (realServices.includes("income_certificate")) {
    intent = "APPLY_CERTIFICATE";
  } else if (realServices.includes("scheme_eligibility")) {
    intent = "CHECK_ELIGIBILITY";
  }
  // For doc/track-only intents keep detected as-is; orchestrator gates app creation by intent

  const entities = {
    city: city || citizen.city,
    cityProvided: Boolean(city),
    services: detected,
    applicationId,
  };

  // Build canonical task list with dependency edges.
  // Conventions: identity first (no deps); submissions depend on the document
  // checklist; eligibility/rag/track depend on identity only; the final
  // aggregation depends on the preceding task.
  const tasks = [];
  let n = 0;
  const tid = () => `TASK-${String(++n).padStart(3, "0")}`;

  const pushTask = ({ agent, action, tool, description, input = {}, dependsOn = [] }) => {
    const taskId = tid();
    tasks.push({
      id: taskId,
      taskId,
      agent,
      agentLabel: AGENT_LABELS[agent] || agent,
      action,
      tool,
      params: input,
      input,
      description,
      dependsOn: [...dependsOn],
      dependencies: [...dependsOn],
      status: "pending",
    });
    return taskId;
  };

  const identityId = pushTask({
    agent: "identity",
    action: "verify_identity",
    tool: "verify_identity",
    description: "Verify citizen identity",
    input: {},
    dependsOn: [],
  });

  const needsDocs =
    detected.includes("address_update") ||
    detected.includes("income_certificate") ||
    detected.includes("documents_only") ||
    intent === "MULTI_SERVICE_REQUEST";
  let docsId = null;
  if (needsDocs) {
    const docService =
      detected.includes("income_certificate") ? "income_certificate"
      : detected.includes("address_update") ? "address_update"
      : "income_certificate";
    docsId = pushTask({
      agent: "document",
      action: "get_required_documents",
      tool: "get_required_documents",
      description: `Identify required documents for ${docService}`,
      input: { service: docService },
      dependsOn: [identityId],
    });
  }

  const infoOnly = intent === "DOCUMENT_INFO" || intent === "TRACK_APPLICATION";
  const submissionDep = docsId ? [docsId] : [identityId];

  if (detected.includes("address_update") || intent === "MULTI_SERVICE_REQUEST") {
    if (!infoOnly) pushTask({
      agent: "government_service",
      action: "update_address",
      tool: "update_address",
      description: `Submit address update${city ? ` to ${city}` : ""}`,
      input: city ? { city } : {},
      dependsOn: submissionDep,
    });
  }
  if (detected.includes("income_certificate") || intent === "MULTI_SERVICE_REQUEST") {
    if (!infoOnly) pushTask({
      agent: "government_service",
      action: "apply_income_certificate",
      tool: "apply_income_certificate",
      description: "Submit income certificate application",
      input: {},
      dependsOn: submissionDep,
    });
  }
  if (detected.includes("scheme_eligibility") || intent === "MULTI_SERVICE_REQUEST" || intent === "CHECK_ELIGIBILITY") {
    if (!infoOnly) pushTask({
      agent: "eligibility",
      action: "check_scheme_eligibility",
      tool: "get_scheme_eligibility",
      description: "Check matching welfare schemes",
      input: {},
      dependsOn: [identityId],
    });
  }
  if (detected.includes("track_status") || intent === "TRACK_APPLICATION") {
    pushTask({
      agent: "status",
      action: "check_application_status",
      tool: "check_application_status",
      description: applicationId ? `Check status of application ${applicationId}` : "Check application status",
      input: applicationId ? { applicationId } : {},
      dependsOn: [identityId],
    });
  }

  // RAG / Knowledge retrieval task
  if (wantsKnowledge || intent === "KNOWLEDGE_QUERY" || intent === "DOCUMENT_INFO") {
    pushTask({
      agent: "rag",
      action: "search_knowledge",
      tool: "search_knowledge",
      input: { query },
      description: `Retrieve grounded government guidelines for "${query}"`,
      dependsOn: [identityId],
    });
  }

  // Always end with status aggregation, depending on the preceding task
  const tailDep = tasks.length > 0 ? [tasks[tasks.length - 1].id] : [];
  pushTask({
    agent: "status",
    action: "aggregate_results",
    tool: null,
    description: "Aggregate orchestration results",
    input: {},
    dependsOn: tailDep,
  });

  return {
    planId: genPlanId(),
    intent,
    entities,
    tasks,
    plannerSource: "fallback",
  };
}

// Backwards-compat for old /api/agents/plan consumers
export function planTasks(query = "") {
  return planRequest(query).tasks.map((t) => ({
    id: t.id,
    agent: t.agentLabel,
    action: t.action,
    tool: t.tool,
    status: "pending",
  }));
}
