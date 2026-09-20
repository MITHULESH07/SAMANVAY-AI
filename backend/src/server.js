import "dotenv/config";
import express from "express";
import cors from "cors";
import { startOrchestration, orchestrate } from "./agents/orchestrator.js";
import { planRequestWithAi, planTasks } from "./ai/planner.js";
import { citizen, getApplications, schemes, servicesRegistry, getRequests, getRequestById } from "./data/mockData.js";
import { tools, listTools } from "./mcp/registry.js";
import { AGENT_CATALOG, computeAgentMetrics, computeToolMetrics, dashboardStats, systemHealth } from "./admin/catalog.js";
import { eventBus } from "./events/eventBus.js";
import { genRequestId } from "./utils/ids.js";
import { getPlannerStats } from "./ai/evaluation.js";
import { getLlmMetadata } from "./ai/llm.js";


const app = express();
app.use(cors());
app.use(express.json());

app.get("/api/health", (req,res)=>res.json({ ok:true, mode:"Demo - Simulated Government Services" }));

app.post("/api/orchestrate", async (req, res) => {
  try {
    const { query } = req.body || {};
    if (!query || typeof query !== "string") {
      return res.status(400).json({ success: false, error: { code: "INVALID_INPUT", message: "query (string) required" } });
    }
    const requestId = genRequestId();
    
    // Start orchestration asynchronously in the background
    startOrchestration(query, requestId).catch((err) => {
      console.error(`[${requestId}] Async orchestration error:`, err);
    });

    // Return immediately to frontend
    res.json({
      success: true,
      requestId,
      status: "RUNNING",
    });
  } catch (e) {
    res.status(500).json({ success: false, error: { code: "ORCHESTRATION_START_FAILED", message: e?.message || "Failed to start orchestration" } });
  }
});

app.get("/api/orchestrate/:requestId/events", (req, res) => {
  const { requestId } = req.params;
  if (!requestId) {
    return res.status(400).json({ success: false, error: { code: "INVALID_INPUT", message: "requestId required" } });
  }

  res.setHeader("Content-Type", "text/event-stream");
  res.setHeader("Cache-Control", "no-cache, no-transform");
  res.setHeader("Connection", "keep-alive");
  res.setHeader("X-Accel-Buffering", "no");
  if (res.flushHeaders) res.flushHeaders();

  // Send initial comment
  res.write(": keep-alive\n\n");

  const listener = (event) => {
    try {
      res.write(`event: ${event.type}\n`);
      res.write(`data: ${JSON.stringify(event)}\n\n`);
    } catch (err) {
      console.error("Error writing SSE event:", err);
    }
  };

  const unsubscribe = eventBus.subscribe(requestId, listener);

  req.on("close", () => {
    unsubscribe();
    res.end();
  });
});


app.post("/api/agents/plan", async (req, res) => {
  try {
    const { query } = req.body || {};
    const plan = await planRequestWithAi(query || "");
    res.json({
      intent: plan.intent,
      entities: plan.entities,
      tasks: plan.tasks,
      plannerMeta: plan.plannerMeta,
      legacyTasks: planTasks(query || ""),
    });
  } catch (err) {
    res.status(500).json({ success: false, error: err.message });
  }
});


app.post("/api/gov/identity/verify", async (req,res)=>{
  const r = await tools.verify_identity.execute(req.body || {});
  res.json(r);
});
app.post("/api/gov/address/update", async (req,res)=>{
  const r = await tools.update_address.execute(req.body || {});
  res.json(r);
});
app.post("/api/gov/income-certificate/apply", async (req,res)=>{
  const r = await tools.apply_income_certificate.execute(req.body || {});
  res.json(r);
});
app.post("/api/gov/schemes/eligibility", async (req,res)=>{
  const r = await tools.get_scheme_eligibility.execute(req.body || {});
  res.json(r);
});
app.post("/api/gov/documents/requirements", async (req,res)=>{
  const r = await tools.get_required_documents.execute(req.body || {});
  res.json(r);
});
app.get("/api/gov/application/:id", async (req,res)=>{
  const r = await tools.check_application_status.execute({ applicationId:req.params.id });
  res.json(r);
});

app.get("/api/applications", (req,res)=> res.json(getApplications()));
app.get("/api/services", (req,res)=> res.json(servicesRegistry));
app.get("/api/tools", (req,res)=> res.json(listTools()));
app.get("/api/schemes", (req,res)=> res.json(schemes));
app.get("/api/citizen", (req,res)=> res.json(citizen));

// ---- Admin observability (same agents/MCP/services; read-only views) ----
app.get("/api/admin/requests", (req,res)=> res.json(getRequests()));
app.get("/api/admin/requests/:id", (req,res)=>{
  const r = getRequestById(req.params.id);
  if (!r) return res.status(404).json({ success:false, error:{ code:"NOT_FOUND", message:"Request not found" } });
  res.json(r);
});
app.get("/api/admin/agents", (req,res)=>{
  res.json(computeAgentMetrics(getRequestsFull()));
});
app.get("/api/admin/tools", (req,res)=> res.json(computeToolMetrics(getRequestsFull(), listTools())));
app.get("/api/admin/dashboard", (req,res)=> res.json(dashboardStats(getRequestsFull())));
app.get("/api/admin/health", (req,res)=> res.json({ status:"Healthy", environment:"DEMO ENVIRONMENT", components: systemHealth(), timestamp:new Date().toISOString() }));
app.get("/api/admin/agent-catalog", (req,res)=> res.json(AGENT_CATALOG));
app.get("/api/admin/planner", (req, res) => {
  res.json({
    stats: getPlannerStats(),
    config: getLlmMetadata(),
  });
});


function getRequestsFull(){
  // full records for metrics: re-read via byId list
  const summaries = getRequests();
  return summaries.map((s)=> getRequestById(s.requestId)).filter(Boolean);
}

const PORT = process.env.PORT || 3001;
app.listen(PORT, ()=> console.log(`Backend running on http://localhost:${PORT}`));
