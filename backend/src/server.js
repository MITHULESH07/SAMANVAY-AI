import "dotenv/config";
import fs from "node:fs";
import path from "node:path";
import { fileURLToPath } from "node:url";
import express from "express";
import cors from "cors";
import { startOrchestration, orchestrate } from "./agents/orchestrator.js";
import { approveRequest } from "./agents/approval.js";
import { planRequestWithAi, planTasks } from "./ai/planner.js";
import { citizen, getApplications, getApplicationById, schemes, servicesRegistry, getRequests, getRequestById } from "./data/mockData.js";
import { tools, listTools } from "./mcp/registry.js";
import { AGENT_CATALOG, computeAgentMetrics, computeToolMetrics, dashboardStats, systemHealth } from "./admin/catalog.js";
import { eventBus } from "./events/eventBus.js";
import { genRequestId } from "./utils/ids.js";
import { getPlannerStats } from "./ai/evaluation.js";
import { getLlmMetadata } from "./ai/llm.js";


import multer from "multer";
import { documentAgent } from "./agents/documentAgent.js";
import { SYNTHETIC_TEMPLATES } from "./documents/syntheticFixtures.js";
import { checkVoiceHealth, transcribeAudio, synthesizeSpeech } from "./voice/voiceService.js";

const app = express();
app.use(cors());
app.use(express.json());

const upload = multer({
  storage: multer.memoryStorage(),
  limits: { fileSize: 10 * 1024 * 1024 }, // 10MB
});

app.get("/api/health", (req,res)=>res.json({ ok:true, mode:"Demo - Simulated Government Services" }));

app.post("/api/orchestrate", async (req, res) => {
  try {
    const { query, citizen: citizenOverride } = req.body || {};
    if (!query || typeof query !== "string") {
      return res.status(400).json({ success: false, error: { code: "INVALID_INPUT", message: "query (string) required" } });
    }
    const requestId = genRequestId();

    // Start orchestration asynchronously in the background.
    // Optional demo citizen profile is passed through; absence preserves legacy behavior.
    startOrchestration(query, requestId, citizenOverride).catch((err) => {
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

// ---- Human-in-the-loop approval (SIH demo) ----
// GET current orchestration/approval state (used by the Review screen).
app.get("/api/orchestrate/:requestId", (req, res) => {
  const record = getRequestById(req.params.requestId);
  if (!record) {
    return res.status(404).json({ success: false, error: { code: "NOT_FOUND", message: "Request not found" } });
  }
  res.json({ success: true, ...record });
});

// POST explicit citizen approval. Executes the existing
// apply_income_certificate MCP/tool flow exactly once (idempotent).
app.post("/api/orchestrate/:requestId/approve", async (req, res) => {
  try {
    const { application, alreadySubmitted } = await approveRequest(req.params.requestId);
    res.json({ success: true, alreadySubmitted: Boolean(alreadySubmitted), application });
  } catch (err) {
    const statusCode = err?.statusCode || 500;
    res.status(statusCode).json({
      success: false,
      error: { code: err?.code || "APPROVAL_FAILED", message: err?.message || "Approval failed" },
    });
  }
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
// Detailed application with timeline/progress when available (HITL flow).
app.get("/api/applications/:id", (req,res)=>{
  const app = getApplicationById(req.params.id);
  if (!app) return res.status(404).json({ success:false, error:{ code:"NOT_FOUND", message:"Application not found" } });
  res.json(app);
});
app.get("/api/services", (req,res)=> res.json(servicesRegistry));
app.get("/api/tools", (req,res)=> res.json(listTools()));
app.get("/api/schemes", (req,res)=> res.json(schemes));
app.get("/api/citizen", (req,res)=> res.json(citizen));

// ---- Document Agent / Verification endpoints (Phase 7) ----
app.post("/api/documents/verify", upload.single("document"), async (req, res) => {
  try {
    const file = req.file;
    const { requestId, documentType } = req.body || {};

    if (!file) {
      return res.status(400).json({
        success: false,
        error: { code: "EMPTY_FILE", message: "No document file uploaded. Please provide a valid file." },
      });
    }

    const result = await documentAgent.verifyDocument({
      file,
      documentTypeHint: documentType,
      requestId,
      citizenProfile: citizen,
    });

    res.json(result);
  } catch (err) {
    res.status(500).json({
      success: false,
      error: { code: "DOCUMENT_VERIFICATION_FAILED", message: err?.message || "Document verification failed" },
    });
  }
});

app.get("/api/documents/templates", (req, res) => {
  res.json({
    templates: SYNTHETIC_TEMPLATES,
  });
});

// ---- RAG / Knowledge Base endpoints ----
app.post("/api/rag/search", async (req, res) => {
  try {
    const { query, options } = req.body || {};
    if (!query) return res.status(400).json({ success: false, error: "query required" });
    const { searchKnowledge } = await import("./rag/ragService.js");
    const result = await searchKnowledge(query, options || {});
    res.json({ success: true, ...result });
  } catch (err) {
    res.status(500).json({ success: false, error: err.message });
  }
});

// ---- Local Open-Source Voice (Whisper STT + Offline TTS) ----
app.get("/api/voice/health", async (req, res) => {
  const status = await checkVoiceHealth();
  res.json(status);
});

app.post("/api/voice/transcribe", upload.single("audio"), async (req, res) => {
  try {
    if (!req.file || !req.file.buffer?.length) {
      return res.status(400).json({ success: false, error: "Audio file is required" });
    }
    const result = await transcribeAudio(
      req.file.buffer,
      req.file.originalname || "recording.webm",
      req.file.mimetype || "audio/webm"
    );
    res.json({ success: true, ...result });
  } catch (err) {
    res.status(500).json({ success: false, error: err?.message || "Voice transcription failed" });
  }
});

app.post("/api/voice/speak", async (req, res) => {
  try {
    const { text, rate } = req.body || {};
    if (!text || typeof text !== "string" || !text.trim()) {
      return res.status(400).json({ success: false, error: "text (string) required" });
    }
    const wavBuffer = await synthesizeSpeech(text.trim(), typeof rate === "number" ? rate : 175);
    res.setHeader("Content-Type", "audio/wav");
    res.setHeader("Cache-Control", "no-store");
    res.send(wavBuffer);
  } catch (err) {
    res.status(500).json({ success: false, error: err?.message || "Voice synthesis failed" });
  }
});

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
app.get("/api/admin/health", async (req,res)=> {
  const components = await systemHealth();
  res.json({
    status: components.some(c => c.status === "Offline") ? "Degraded" : "Healthy",
    environment: "DEMO ENVIRONMENT",
    components,
    timestamp: new Date().toISOString()
  });
});
app.get("/api/admin/agent-catalog", (req,res)=> res.json(AGENT_CATALOG));
app.get("/api/admin/planner", (req, res) => {
  res.json({
    stats: getPlannerStats(),
    config: getLlmMetadata(),
  });
});
app.get("/api/admin/rag", async (req, res) => {
  const { getRagTelemetry, checkRagHealth } = await import("./rag/ragService.js");
  const telemetry = getRagTelemetry();
  const health = await checkRagHealth();
  res.json({
    telemetry,
    health,
  });
});


function getRequestsFull(){
  // full records for metrics: re-read via byId list
  const summaries = getRequests();
  return summaries.map((s)=> getRequestById(s.requestId)).filter(Boolean);
}

const __serverDir = path.dirname(fileURLToPath(import.meta.url));
const frontendDistDir = path.resolve(__serverDir, "../../frontend/dist");
if (fs.existsSync(frontendDistDir)) {
  app.use(express.static(frontendDistDir));
  app.get("*", (req, res, next) => {
    if (req.path.startsWith("/api")) return next();
    res.sendFile(path.join(frontendDistDir, "index.html"));
  });
}

const PORT = process.env.PORT || 3001;
app.listen(PORT, ()=> console.log(`Backend running on http://localhost:${PORT}`));
