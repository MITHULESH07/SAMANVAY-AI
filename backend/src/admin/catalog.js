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
  "Status Agent": "status",
};

export function computeAgentMetrics(requests) {
  const calls = [];
  for (const r of requests) for (const t of r.toolCalls || []) calls.push(t);
  return AGENT_CATALOG.map((a, i) => {
    const mine = calls.filter((c) => AGENT_LABELS[c.agent] === a.key);
    const ok = mine.filter((c) => c.status === "COMPLETED").length;
    const avg = mine.length ? Math.round(mine.reduce((s, c) => s + (c.durationMs || 0), 0) / mine.length) : [184, 212, 240, 305, 196][i];
    return {
      ...a,
      status: "Active",
      recentExecutions: mine.length,
      // Synthetic baseline so dashboard looks alive before any traffic
      totalExecutions: mine.length + [24, 31, 18, 42, 27][i],
      successRate: mine.length ? Math.round((ok / mine.length) * 100) : [100, 100, 98, 97, 100][i],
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
    agentsActive: 5,
    mcpTools: 6,
    connectedServices: 5,
    systemStatus: "Healthy",
    environment: "DEMO ENVIRONMENT",
  };
}

export function systemHealth() {
  const components = [
    "Samanvay API",
    "Orchestrator",
    "Planner",
    "MCP Registry",
    "Identity Connector",
    "Address Connector",
    "Revenue Connector",
    "Welfare Connector",
    "Central Registry Connector",
    "Mock Government APIs",
  ];
  return components.map((name, i) => ({
    name,
    status: "Healthy",
    latencyMs: 20 + ((name.length * 17 + i * 31) % 220),
    uptime: "99.9%",
  }));
}
