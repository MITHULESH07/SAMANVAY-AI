// Structured Planner Agent — intent + entity extraction + task list.
// No LLM: deterministic rules. No hardcoded city default here beyond citizen fallback in orchestrator.

import { citizen } from "../data/mockData.js";

const CITIES = [
  "Chennai", "Mumbai", "Delhi", "Bengaluru", "Bangalore", "Hyderabad",
  "Kolkata", "Pune", "Ahmedabad", "Jaipur", "Lucknow", "Kochi", "Coimbatore",
  "Madurai", "Trichy", "Salem", "Noida", "Gurgaon", "Bhopal", "Patna",
];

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
  if (q.includes("document")) s.push("documents_only");
  if (q.includes("track") || q.includes("status") || q.includes("application") || /sam-[a-z]+-/i.test(q)) s.push("track_status");
  return [...new Set(s)];
}

export function planRequest(query = "") {
  const q = query.toLowerCase();
  const city = extractCity(query) || null;
  const applicationId = extractApplicationId(query);
  const detected = detectServices(q);

  let intent = "GENERAL_INQUIRY";
  const real = detected.filter((d) => d !== "documents_only" && d !== "track_status");
  const wantsDocs = detected.includes("documents_only");
  const wantsTrack = detected.includes("track_status");
  if (wantsTrack && real.length === 0) intent = "TRACK_APPLICATION";
  else if (wantsDocs && real.length <= 1) intent = "DOCUMENT_INFO";
  else if (real.length >= 2) intent = "MULTI_SERVICE_REQUEST";
  else if (real.includes("address_update")) intent = "UPDATE_ADDRESS";
  else if (real.includes("income_certificate")) intent = "APPLY_CERTIFICATE";
  else if (real.includes("scheme_eligibility")) intent = "CHECK_ELIGIBILITY";
  else if (detected.length === 0) {
    intent = "MULTI_SERVICE_REQUEST"; // demo default: full coordination
    detected.push("address_update", "income_certificate", "scheme_eligibility");
    real.push("address_update", "income_certificate", "scheme_eligibility");
  }
  // For doc/track-only intents keep detected as-is; orchestrator gates app creation by intent

  const entities = {
    city: city || citizen.city,
    cityProvided: Boolean(city),
    services: detected,
    applicationId,
  };

  // Build task list — identity + document always first
  const tasks = [];
  let n = 0;
  const tid = () => `TASK-${String(++n).padStart(3, "0")}`;

  tasks.push({ id: tid(), agent: "identity", agentLabel: "Identity Agent", action: "verify_identity", tool: "verify_identity", status: "pending" });

  const needsDocs =
    detected.includes("address_update") ||
    detected.includes("income_certificate") ||
    detected.includes("documents_only") ||
    intent === "MULTI_SERVICE_REQUEST";
  if (needsDocs) {
    const docService =
      detected.includes("income_certificate") ? "income_certificate"
      : detected.includes("address_update") ? "address_update"
      : "income_certificate";
    tasks.push({ id: tid(), agent: "document", agentLabel: "Document Agent", action: "get_required_documents", tool: "get_required_documents", params: { service: docService }, status: "pending" });
  }

  const infoOnly = intent === "DOCUMENT_INFO" || intent === "TRACK_APPLICATION";

  if (detected.includes("address_update") || intent === "MULTI_SERVICE_REQUEST") {
    if (!infoOnly) tasks.push({ id: tid(), agent: "government_service", agentLabel: "Government Service Agent", action: "update_address", tool: "update_address", status: "pending" });
  }
  if (detected.includes("income_certificate") || intent === "MULTI_SERVICE_REQUEST") {
    if (!infoOnly) tasks.push({ id: tid(), agent: "government_service", agentLabel: "Government Service Agent", action: "apply_income_certificate", tool: "apply_income_certificate", status: "pending" });
  }
  if (detected.includes("scheme_eligibility") || intent === "MULTI_SERVICE_REQUEST" || intent === "CHECK_ELIGIBILITY") {
    if (!infoOnly) tasks.push({ id: tid(), agent: "eligibility", agentLabel: "Eligibility Agent", action: "check_scheme_eligibility", tool: "get_scheme_eligibility", status: "pending" });
  }
  if (detected.includes("track_status") || intent === "TRACK_APPLICATION") {
    tasks.push({ id: tid(), agent: "status", agentLabel: "Status Agent", action: "check_application_status", tool: "check_application_status", params: applicationId ? { applicationId } : {}, status: "pending" });
  }

  // Always end with status aggregation
  tasks.push({ id: tid(), agent: "status", agentLabel: "Status Agent", action: "aggregate_results", tool: null, status: "pending" });

  return { intent, entities, tasks };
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
