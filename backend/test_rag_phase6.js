// Automated Verification Test Suite for Phase 6 (OpenRAG + RAG Knowledge Layer)
import { planRequestWithAi } from "./src/ai/planner.js";
import { startOrchestration } from "./src/agents/orchestrator.js";
import { searchKnowledge, checkRagHealth, getRagTelemetry } from "./src/rag/ragService.js";
import { loadAllKnowledgeDocuments } from "./src/rag/ingestKnowledge.js";

async function runTests() {
  console.log("=================================================================");
  console.log("  SAMANVAY AI — PHASE 6 INTEGRATION & VERIFICATION TEST SUITE   ");
  console.log("=================================================================\n");

  let passed = 0;
  let failed = 0;

  function assert(name, condition, extra = "") {
    if (condition) {
      console.log(`✅ [PASS] ${name} ${extra}`);
      passed++;
    } else {
      console.error(`❌ [FAIL] ${name} ${extra}`);
      failed++;
    }
  }

  // Pre-test: Ingestion & Knowledge Base Check
  const docs = loadAllKnowledgeDocuments();
  assert("Knowledge Base Ingestion", docs.length === 12, `(${docs.length} documents parsed with frontmatter)`);

  // Test 1: Knowledge-Only Request
  console.log("\n--- Test 1: Knowledge-Only Request ---");
  const t1Plan = await planRequestWithAi("What documents do I need for an income certificate?");
  const t1HasRag = t1Plan.tasks.some((t) => t.agent === "rag" || t.agentLabel === "RAG Agent");
  assert("Test 1 Plan contains RAG Agent task", t1HasRag, `(Tasks: ${t1Plan.tasks.map(t => t.agent).join(", ")})`);

  const t1Orch = await startOrchestration("What documents do I need for an income certificate?");
  assert("Test 1 Orchestration completed", t1Orch.status === "COMPLETED");
  assert("Test 1 Knowledge response present & grounded", t1Orch.knowledge?.grounded === true);
  assert("Test 1 Sources returned", (t1Orch.knowledge?.sources || []).length > 0, `(Found ${t1Orch.knowledge?.sources?.length} sources)`);

  // Test 2: Scheme Knowledge Request
  console.log("\n--- Test 2: Scheme Knowledge Request ---");
  const t2Result = await searchKnowledge("What are the eligibility requirements for the education assistance scheme?");
  assert("Test 2 Scheme query retrieved", t2Result.grounded === true);
  assert("Test 2 Scheme source citation verified", t2Result.sources.some(s => s.title.includes("Education Assistance")), `(${t2Result.sources[0]?.title})`);

  // Test 3: Mixed Request (Service + Knowledge)
  console.log("\n--- Test 3: Mixed Request (Address Update + Knowledge) ---");
  const t3Orch = await startOrchestration("Update my address to Chennai and tell me what documents I need for an income certificate.");
  const t3HasAddress = t3Orch.applications.some(a => a.service.includes("Address"));
  const t3HasKnowledge = t3Orch.knowledge !== null && t3Orch.knowledge?.grounded === true;
  assert("Test 3 Address update application created", t3HasAddress, `(Apps: ${t3Orch.applications.map(a => a.service).join(", ")})`);
  assert("Test 3 Knowledge retrieval executed in same plan", t3HasKnowledge, `(Answer length: ${t3Orch.knowledge?.answer?.length})`);

  // Test 4: Service-Only Request (RAG must NOT be called)
  console.log("\n--- Test 4: Service-Only Request ---");
  const t4Orch = await startOrchestration("Update my address to Chennai.");
  assert("Test 4 Address application created", t4Orch.applications.length > 0);
  assert("Test 4 RAG was NOT called", t4Orch.knowledge === null || t4Orch.tasks.every(t => t.agent !== "RAG Agent" && t.agent !== "rag"));

  // Test 5: Unsupported Question (No Hallucination)
  console.log("\n--- Test 5: Unsupported Question Outside Knowledge Base ---");
  const t5Result = await searchKnowledge("How do I apply for a spaceship flight permit on Mars?");
  assert("Test 5 Not Grounded", t5Result.grounded === false);
  assert("Test 5 Safe fallback message", t5Result.answer.includes("No reliable information found"));

  // Test 6: Source Verification (No fake citations)
  console.log("\n--- Test 6: Source Verification ---");
  const t6Result = await searchKnowledge("What is the validity period of an income certificate?");
  assert("Test 6 Grounded answer", t6Result.grounded === true);
  const allSourcesValid = t6Result.sources.every(s => docs.some(d => d.relativePath === s.document));
  assert("Test 6 All sources map to actual files", allSourcesValid);

  // Test 7: OpenRAG Health & Fallback Telemetry
  console.log("\n--- Test 7: Health Check & Fallback Behavior ---");
  const health = await checkRagHealth();
  assert("Test 7 Health probe executed", health.status !== undefined, `(Status: ${health.status}, Latency: ${health.latencyMs}ms)`);
  const telemetry = getRagTelemetry();
  assert("Test 7 Telemetry active", telemetry.searchesCount > 0, `(Total searches: ${telemetry.searchesCount})`);

  // Test 8: Concurrent Requests Isolation
  console.log("\n--- Test 8: Concurrent Requests Isolation ---");
  const [reqA, reqB] = await Promise.all([
    startOrchestration("What documents do I need for an income certificate?"),
    startOrchestration("What are the guidelines for residence certificate?")
  ]);
  assert("Test 8 Request IDs distinct", reqA.requestId !== reqB.requestId, `(${reqA.requestId} vs ${reqB.requestId})`);
  assert("Test 8 Request A has income certificate knowledge", reqA.knowledge?.sources?.[0]?.title.includes("Income") || reqA.knowledge?.answer.includes("Income"));
  assert("Test 8 Request B has residence certificate knowledge", reqB.knowledge?.sources?.[0]?.title.includes("Residence") || reqB.knowledge?.answer.includes("Residence"));

  console.log("\n=================================================================");
  console.log(`  TEST RESULTS: ${passed} PASSED / ${failed} FAILED`);
  console.log("=================================================================\n");

  if (failed > 0) {
    process.exit(1);
  }
}

runTests().catch((e) => {
  console.error("Test runner threw error:", e);
  process.exit(1);
});
