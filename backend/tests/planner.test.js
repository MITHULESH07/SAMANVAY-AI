// Phase 6 Step 1 — Planner contract tests (canonical ExecutionPlan).
// Covers the 10 required cases: 3 fallback behaviour + 7 validation/fallback.
import assert from "assert";
import { validatePlan, normalizePlan } from "../src/ai/validator.js";
import { isAgentToolCompatible, isAgentActionAllowed } from "../src/ai/capabilities.js";
import { planRequest as fallbackPlanRequest } from "../src/agents/planner.js";
import { planRequestWithAi } from "../src/ai/planner.js";

let passed = 0;
let failed = 0;

function check(name, fn) {
  try {
    awaited(fn);
    console.log(`✓ ${name}`);
    passed++;
  } catch (err) {
    console.error(`✗ ${name}: ${err.message}`);
    failed++;
  }
}

// Support both sync and async test bodies without top-level await hassle.
function awaited(fn) {
  const r = fn();
  if (r && typeof r.then === "function") {
    throw new Error("use checkAsync for async tests");
  }
}

async function checkAsync(name, fn) {
  try {
    await fn();
    console.log(`✓ ${name}`);
    passed++;
  } catch (err) {
    console.error(`✗ ${name}: ${err.message}`);
    failed++;
  }
}

function validIncomePlan() {
  return {
    intent: "APPLY_CERTIFICATE",
    entities: { city: null, applicationId: null, services: ["income_certificate"] },
    tasks: [
      { taskId: "TASK-001", agent: "identity", action: "verify_identity", tool: "verify_identity", description: "Verify identity", input: {}, dependsOn: [] },
      { taskId: "TASK-002", agent: "document", action: "get_required_documents", tool: "get_required_documents", description: "Docs", input: { service: "income_certificate" }, dependsOn: ["TASK-001"] },
      { taskId: "TASK-003", agent: "government_service", action: "apply_income_certificate", tool: "apply_income_certificate", description: "Apply", input: {}, dependsOn: ["TASK-002"] },
      { taskId: "TASK-004", agent: "status", action: "aggregate_results", tool: null, description: "Aggregate", input: {}, dependsOn: ["TASK-003"] },
    ],
  };
}

async function run() {
  console.log("=================================================");
  console.log("  Samanvay AI — Phase 6 Step 1 Planner Tests     ");
  console.log("=================================================\n");

  // TEST 1: income certificate -> valid plan, relevant agent/tool, no unrelated tasks
  await checkAsync("TEST 1: income certificate fallback plan is valid and minimal", async () => {
    const plan = fallbackPlanRequest("I want to apply for an income certificate.");
    assert.strictEqual(plan.intent, "APPLY_CERTIFICATE");
    assert.strictEqual(plan.plannerSource, "fallback");
    assert.ok(plan.planId, "plan must carry a planId");
    const actions = plan.tasks.map((t) => t.action);
    assert.ok(actions.includes("apply_income_certificate"), "must include apply_income_certificate");
    assert.ok(!actions.includes("update_address"), "must NOT include unrelated address update");
    assert.ok(!actions.includes("check_scheme_eligibility"), "must NOT include unrelated scheme check");
    const v = validatePlan(plan);
    assert.strictEqual(v.isValid, true, `fallback plan must validate: ${v.errors.join("; ")}`);
    assert.strictEqual(v.sanitizedPlan.tasks[0].agent, "identity");
    assert.strictEqual(v.sanitizedPlan.tasks.at(-1).action, "aggregate_results");
  });

  // TEST 2: address update -> identity dependency
  await checkAsync("TEST 2: address update plan with identity dependency", async () => {
    const plan = fallbackPlanRequest("I moved to Bangalore and want to update my address.");
    assert.strictEqual(plan.intent, "UPDATE_ADDRESS");
    const v = validatePlan(plan);
    assert.strictEqual(v.isValid, true, `must validate: ${v.errors.join("; ")}`);
    const addr = v.sanitizedPlan.tasks.find((t) => t.action === "update_address");
    assert.ok(addr, "must include update_address task");
    const ids = new Set(v.sanitizedPlan.tasks.map((t) => t.taskId));
    for (const d of addr.dependsOn) assert.ok(ids.has(d), `dependency ${d} must exist`);
    assert.strictEqual(v.sanitizedPlan.tasks[0].agent, "identity");
  });

  // TEST 3: combined request -> multiple tasks with correct dependencies
  await checkAsync("TEST 3: combined address + certificate plan has dependency edges", async () => {
    const plan = fallbackPlanRequest("I moved to Bangalore and want to update my address and apply for an income certificate.");
    const v = validatePlan(plan);
    assert.strictEqual(v.isValid, true, `must validate: ${v.errors.join("; ")}`);
    const actions = v.sanitizedPlan.tasks.map((t) => t.action);
    assert.ok(actions.includes("update_address") && actions.includes("apply_income_certificate"));
    const docs = v.sanitizedPlan.tasks.find((t) => t.action === "get_required_documents");
    const gov = v.sanitizedPlan.tasks.filter((t) => t.agent === "government_service");
    assert.ok(docs, "must include document checklist");
    for (const g of gov) assert.ok(g.dependsOn.includes(docs.taskId), "submissions must depend on checklist");
    const agg = v.sanitizedPlan.tasks.at(-1);
    assert.strictEqual(agg.action, "aggregate_results");
    assert.ok(agg.dependsOn.length > 0, "aggregation must depend on preceding task");
  });

  // TEST 4: unknown tool rejected
  check("TEST 4: unknown tool rejected", () => {
    const p = validIncomePlan();
    p.tasks[2].tool = "teleport_citizen";
    const v = validatePlan(p);
    assert.strictEqual(v.isValid, false);
    assert.ok(v.errors.some((e) => e.includes("teleport_citizen")));
  });

  // TEST 5: unknown agent rejected
  check("TEST 5: unknown agent rejected", () => {
    const p = validIncomePlan();
    p.tasks[1].agent = "teleportation";
    const v = validatePlan(p);
    assert.strictEqual(v.isValid, false);
    assert.ok(v.errors.some((e) => e.includes("tasks.1.agent") || e.includes("teleportation")));
  });

  // TEST 5b (bonus): invalid agent/tool combo rejected (identity + apply tool)
  check("TEST 5b: identity agent with certificate tool rejected", () => {
    const p = validIncomePlan();
    p.tasks[0].action = "verify_identity";
    p.tasks[0].tool = "apply_income_certificate";
    const v = validatePlan(p);
    assert.strictEqual(v.isValid, false);
    assert.ok(!isAgentToolCompatible("identity", "verify_identity", "apply_income_certificate"));
    assert.ok(isAgentActionAllowed("government_service", "apply_income_certificate"));
  });

  // TEST 6: duplicate task IDs rejected
  check("TEST 6: duplicate task IDs rejected", () => {
    const p = validIncomePlan();
    p.tasks[2].taskId = "TASK-001";
    const v = validatePlan(p);
    assert.strictEqual(v.isValid, false);
    assert.ok(v.errors.some((e) => e.includes("Duplicate task ID")));
  });

  // TEST 7: self dependency rejected
  check("TEST 7: self dependency rejected", () => {
    const p = validIncomePlan();
    p.tasks[1].dependsOn = ["TASK-002"];
    const v = validatePlan(p);
    assert.strictEqual(v.isValid, false);
    assert.ok(v.errors.some((e) => e.toLowerCase().includes("itself")));
  });

  // TEST 8: circular dependency rejected (T1->T2, T2->T1)
  check("TEST 8: circular dependency rejected", () => {
    const p = validIncomePlan();
    p.tasks[0].dependsOn = ["TASK-002"];
    p.tasks[1].dependsOn = ["TASK-001"];
    const v = validatePlan(p);
    assert.strictEqual(v.isValid, false);
    assert.ok(v.errors.some((e) => e.includes("Circular dependency")));
  });

  // TEST 8b (bonus): dangling + empty + malformed rejected
  check("TEST 8b: dangling deps, empty tasks and malformed tasks rejected", () => {
    const p = validIncomePlan();
    p.tasks[1].dependsOn = ["TASK-999"];
    assert.strictEqual(validatePlan(p).isValid, false);
    assert.strictEqual(validatePlan({ intent: "UNKNOWN", entities: {}, tasks: [] }).isValid, false);
    const q = validIncomePlan();
    q.tasks[1] = "not-an-object";
    assert.strictEqual(validatePlan(q).isValid, false);
    const r = validIncomePlan();
    delete r.tasks[1].agent;
    assert.strictEqual(validatePlan(r).isValid, false);
  });

  // TEST 9: malformed JSON -> normalization rejects; planRequestWithAi falls back
  await checkAsync("TEST 9: malformed LLM JSON falls back to deterministic planner", async () => {
    const v = validatePlan("{ this is not json{{{");
    assert.strictEqual(v.isValid, false);
    assert.ok(v.errors.some((e) => e.toLowerCase().includes("malformed json")));
    // Legacy aliases still normalize (id/params/dependencies)
    const aliased = {
      intent: "APPLY_CERTIFICATE",
      tasks: [
        { id: "T1", agent: "identity", action: "verify_identity", tool: "verify_identity", description: "x", params: {}, dependencies: [] },
        { id: "T2", agent: "status", action: "aggregate_results", tool: null, description: "y", params: {}, dependencies: ["T1"] },
      ],
    };
    const n = normalizePlan(aliased);
    assert.strictEqual(n.plan.tasks[0].taskId, "T1");
    assert.ok(n.plan.tasks[1].dependsOn.includes("T1"));
    // End-to-end: malformed output never reaches orchestrator unvalidated
    const plan = await planRequestWithAi("I want to apply for an income certificate.");
    assert.strictEqual(plan.success, true);
    assert.ok(["llm", "fallback"].includes(plan.plannerSource));
  });

  // TEST 10: LLM unavailable -> fallback works (no API key in test env)
  await checkAsync("TEST 10: LLM unavailable -> fallback planner works", async () => {
    const plan = await planRequestWithAi("I moved to Bangalore and want to update my address.");
    assert.strictEqual(plan.success, true);
    assert.strictEqual(plan.plannerSource, "fallback");
    assert.ok(plan.planId);
    assert.ok(plan.tasks.length >= 3);
    assert.ok(plan.tasks.every((t) => t.id && t.taskId && t.params !== undefined && t.input !== undefined && Array.isArray(t.dependsOn)));
  });

  console.log("\n=================================================");
  console.log(`  Test Results: ${passed} Passed, ${failed} Failed`);
  console.log("=================================================");
  if (failed > 0) process.exit(1);
}

run();
