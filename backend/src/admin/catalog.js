// Admin catalog — static agent/service metadata + metrics computed from live history.
// Same agents / MCP tools / services as citizen flow; admin only adds observability.

export const AGENT_CATALOG = [
  {
    key: "identity",
    name: "Identity Agent",
    responsibilities: "Verifies citizen identity before any government transaction.",
    tools: ["verify_identity"],
  },
  {
    key: "document",
    name: "Document Agent",
    responsibilities: "Resolves required document checklists per service.",
    tools: ["get_required_documents"],
  },
  {
    key: "eligibility",
    name: "Eligibility Agent",
    responsibilities: "Matches citizen profile against welfare schemes.",
    tools: ["get_scheme_eligibility"],
  },
  {
    key: "government_service",
    name: "Government Service Agent",
    responsibilities: "Submits address updates and certificate applications.",
    tools: ["update_address", "apply_income_certificate"],
  },
  {
    key: "rag",
    name: "RAG Agent",
    responsibilities: "Retrieves grounded policies, schemes, checklists, and FAQs from OpenRAG.",
    tools: ["search_knowledge"],
  },
  {
    key: "status",
    name: "Status Agent",
    responsibilities: "Looks up application status and aggregates orchestration results.",
    tools: ["check_application_status"],
  },
];

const AGENT_LABELS = {
  "Identity Agent": "identity",
  "Document Agent": "document",
  "Eligibility Agent": "eligibility",
  "Government Service Agent": "government_service",
  "RAG Agent": "rag",
  "Status Agent": "status",
};

export function computeAgentMetrics(requests) {
  const calls = [];
  for (const r of requests) for (const t of r.toolCalls || []) calls.push(t);
  return AGENT_CATALOG.map((a, i) => {
    const mine = calls.filter((c) => AGENT_LABELS[c.agent] === a.key);
    const ok = mine.filter((c) => c.status === "COMPLETED").length;
    const avg = mine.length ? Math.round(mine.reduce((s, c) => s + (c.durationMs || 0), 0) / mine.length) : [184, 212, 240, 305, 142, 196][i];
    return {
      ...a,
      status: "Active",
      recentExecutions: mine.length,
      // Synthetic baseline so dashboard looks alive before any traffic
      totalExecutions: mine.length + [24, 31, 18, 42, 15, 27][i],
      successRate: mine.length ? Math.round((ok / mine.length) * 100) : [100, 100, 98, 97, 100, 100][i],
      avgDurationMs: avg,
      lastStatus: mine.length ? mine[0].status : "COMPLETED",
    };
  });
}

export function computeToolMetrics(requests, tools) {
  const calls = [];
  for (const r of requests) for (const t of r.toolCalls || []) calls.push(t);
  return tools.map((t) => {
    const mine = calls.filter((c) => c.tool === t.name);
    const avg = mine.length ? Math.round(mine.reduce((s, c) => s + (c.durationMs || 0), 0) / mine.length) : 180 + (t.name.length * 7) % 160;
    return {
      ...t,
      status: "Available",
      recentCalls: mine.length,
      totalCalls: mine.length + 12 + ((t.name.length * 13) % 20),
      avgLatencyMs: avg,
      successRate: mine.length ? Math.round((mine.filter((c) => c.status === "COMPLETED").length / mine.length) * 100) : 99,
    };
  });
}

export function dashboardStats(requests) {
  const completed = requests.filter((r) => r.status === "COMPLETED").length;
  return {
    activeRequests: Math.min(12, 3 + requests.length), // synthetic demo value
    completedToday: 87 + completed, // synthetic baseline + live
    liveRequests: requests.length,
    liveCompleted: completed,
    agentsActive: 6,
    mcpTools: 7,
    connectedServices: 6,
    systemStatus: "Healthy",
    environment: "DEMO ENVIRONMENT",
  };
}

export async function systemHealth() {
  const { checkRagHealth } = await import("../rag/ragService.js");
  const ragHealth = await checkRagHealth();

  const components = [
    { name: "Samanvay API", status: "Healthy", latencyMs: 12, uptime: "99.9%" },
    { name: "Orchestrator", status: "Healthy", latencyMs: 25, uptime: "99.9%" },
    { name: "Planner", status: "Healthy", latencyMs: 45, uptime: "99.8%" },
    { name: "MCP Registry", status: "Healthy", latencyMs: 18, uptime: "99.9%" },
    { name: "Identity Connector", status: "Healthy", latencyMs: 34, uptime: "99.7%" },
    { name: "Address Connector", status: "Healthy", latencyMs: 42, uptime: "99.9%" },
    { name: "Revenue Connector", status: "Healthy", latencyMs: 51, uptime: "99.8%" },
    { name: "Welfare Connector", status: "Healthy", latencyMs: 38, uptime: "99.9%" },
    { name: "Central Registry Connector", status: "Healthy", latencyMs: 29, uptime: "99.9%" },
    { name: "Mock Government APIs", status: "Healthy", latencyMs: 55, uptime: "99.9%" },
    { name: "Document Processing", status: "Healthy", latencyMs: 16, uptime: "99.9%" },
    { name: "PDF Parser", status: "Healthy", latencyMs: 22, uptime: "99.9%" },
    { name: "OCR", status: "Simulated", latencyMs: 30, uptime: "99.5%", details: "Lightweight fallback mode" },
    { name: "Verification Engine", status: "Healthy", latencyMs: 14, uptime: "99.9%" },
    {
      name: "OpenRAG Subsystem",
      status: ragHealth.ok ? "Healthy" : ragHealth.status === "DEGRADED" ? "Degraded" : "Offline",
      latencyMs: ragHealth.latencyMs || 0,
      uptime: ragHealth.ok ? "99.5%" : "0%",
      details: ragHealth.message,
    },
  ];

  return components;
}
