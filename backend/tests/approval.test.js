// Human-in-the-loop approval tests (SIH demo).
// Verifies: orchestration defers apply_income_certificate, no application ID
// before approval, approval submits exactly once, invalid states rejected,
// timeline/progress correctness. No network: uses the fallback planner and
// in-memory mock stores only.
import assert from "assert";
import { planRequest } from "../src/agents/planner.js";
import {
  executeSingleTask,
  getTaskKey,
} from "../src/agents/orchestrator.js";
import {
  shouldDeferTask,
  buildPendingApplication,
  buildSubmittedTimeline,
  computeProgress,
  approveRequest,
  APPROVAL_STATES,
} from "../src/agents/approval.js";
import {
  addRequest,
  getRequestById,
  getApplications,
  getApplicationById,
} from "../src/data/mockData.js";

let passed = 0;
let failed = 0;

async function checkAsync(name, fn) {
  try {
    await fn();
    console.log(`PASS ${name}`);
    passed++;
  } catch (err) {
    console.error(`FAIL ${name}: ${err.message}`);
    failed++;
  }
}

function makeExec(overrides = {}) {
  const state = {
    applications: [],
    eligibleSchemes: [],
    requiredDocuments: { income: ["Identity Proof (Aadhaar - masked)"], address: [] },
    knowledgeResponse: null,
    identityOk: true,
    taskResults: {},
    toolCalls: [],
    pendingIncome: null,
    ...(overrides.state || {}),
  };
  return {
    requestId: overrides.requestId || "REQ-TEST-APPROVAL",
    query: "I want to apply for an income certificate.",
    city: "Chennai",
    planId: "PLAN-TEST",
    log: () => {},
    pushToolCall: () => {},
    failed: [],
    state,
    activeCitizen: {
      id: "CIT-2026-001",
      name: "Mithulesh S",
      dob: "2006-08-15",
      city: "Chennai",
      state: "Tamil Nadu",
      pincode: "600001",
      mobile: "9876543210",
      verified: true,
    },
    ...(overrides.exec || {}),
  };
}

function incomeTask() {
  return {
    id: "TASK-003",
    taskId: "TASK-003",
    agent: "government_service",
    action: "apply_income_certificate",
    tool: "apply_income_certificate",
    params: {},
    input: {},
    dependsOn: ["TASK-002"],
    dependencies: ["TASK-002"],
    status: "pending",
  };
}

async function run() {
  console.log("=================================================");
  console.log("  Samanvay AI - Human-in-the-Loop Approval Tests ");
  console.log("=================================================\n");

  await checkAsync("TEST 1: fallback planner emits apply_income_certificate for income query", async () => {
    const plan = planRequest("I want to apply for an income certificate.");
    const t = plan.tasks.find((x) => x.action === "apply_income_certificate");
    assert.ok(t, "plan must contain apply_income_certificate task");
    assert.ok(shouldDeferTask(t), "income submission task must be deferred");
  });

  await checkAsync("TEST 2: non-submission tasks are NOT deferred", async () => {
    assert.strictEqual(shouldDeferTask({ agent: "identity", action: "verify_identity" }), false);
    assert.strictEqual(shouldDeferTask({ agent: "government_service", action: "update_address" }), false);
    assert.strictEqual(shouldDeferTask({ agent: "eligibility", action: "check_scheme_eligibility" }), false);
    assert.strictEqual(shouldDeferTask(null), false);
  });

  await checkAsync("TEST 3: executeSingleTask defers income submission (no tool call, no application)", async () => {
    const exec = makeExec();
    exec.state.taskResults["TASK-002"] = {
      status: "completed",
      documents: { income: ["Identity Proof (Aadhaar - masked)"], address: [] },
    };
    const appsBefore = getApplications().length;
    const task = incomeTask();
    const outcome = await executeSingleTask(task, exec);
    assert.strictEqual(outcome, "completed", "deferred task must resolve completed so dependents are not blocked");
    assert.strictEqual(task.deferred, true);
    assert.ok(exec.state.pendingIncome, "pendingIncome must be recorded");
    assert.deepStrictEqual(exec.state.pendingIncome.documents, ["Identity Proof (Aadhaar - masked)"]);
    assert.strictEqual(exec.state.applications.length, 0, "no application may be created before approval");
    assert.strictEqual(getApplications().length, appsBefore, "mock store must gain no applications");
    assert.strictEqual(exec.state.taskResults[getTaskKey(task)].deferred, true);
    assert.ok(!("applicationId" in exec.state.taskResults[getTaskKey(task)]), "no application ID before approval");
  });

  await checkAsync("TEST 4: pending application carries details but NO application ID", async () => {
    const exec = makeExec();
    const pending = buildPendingApplication({
      activeCitizen: exec.activeCitizen,
      requiredDocuments: exec.state.requiredDocuments,
      eligibleSchemes: [],
      query: exec.query,
      city: exec.city,
    });
    assert.strictEqual(pending.type, "INCOME_CERTIFICATE");
    assert.strictEqual(pending.details.name, "Mithulesh S");
    assert.strictEqual(pending.details.citizenId, "CIT-2026-001");
    assert.ok(Array.isArray(pending.requiredDocuments) && pending.requiredDocuments.length > 0);
    assert.ok(pending.eligibility.checked);
    assert.ok(!("applicationId" in pending) && !("id" in pending), "pending application must not contain an ID");
  });

  await checkAsync("TEST 5: approval executes submission and creates exactly one application", async () => {
    const requestId = "REQ-TEST-APPROVE-1";
    const exec = makeExec({ requestId });
    const pending = buildPendingApplication({
      activeCitizen: exec.activeCitizen,
      requiredDocuments: exec.state.requiredDocuments,
      eligibleSchemes: [{ id: "SCH-01" }],
      query: exec.query,
      city: exec.city,
    });
    addRequest({ requestId, status: APPROVAL_STATES.READY_FOR_REVIEW, request: { text: exec.query }, applications: [], pendingApplication: pending, timestamp: new Date().toISOString() });
    const appsBefore = getApplications().length;
    const { alreadySubmitted, application } = await approveRequest(requestId);
    assert.strictEqual(alreadySubmitted, false);
    assert.ok(application.id, "application ID generated on approval");
    assert.ok(/^SAM-INC-/i.test(application.id), `ID must be income-cert format, got ${application.id}`);
    assert.strictEqual(application.status, "Submitted");
    assert.strictEqual(getRequestById(requestId).status, "SUBMITTED");
    assert.strictEqual(getApplications().length, appsBefore + 1, "exactly one application created");
    assert.ok(getApplicationById(application.id), "stored application retrievable");
  });

  await checkAsync("TEST 6: duplicate approval does NOT create another application", async () => {
    const requestId = "REQ-TEST-APPROVE-1";
    const appsBefore = getApplications().length;
    const first = getRequestById(requestId).submittedApplication;
    const res = await approveRequest(requestId);
    assert.strictEqual(res.alreadySubmitted, true);
    assert.strictEqual(res.application.id, first.id, "same application returned");
    assert.strictEqual(getApplications().length, appsBefore, "no new application on re-approval");
  });

  await checkAsync("TEST 7: invalid approval states are rejected", async () => {
    let err = null;
    try { await approveRequest("REQ-DOES-NOT-EXIST"); } catch (e) { err = e; }
    assert.ok(err && err.code === "REQUEST_NOT_FOUND");
    addRequest({ requestId: "REQ-TEST-BAD-STATE", status: "COMPLETED", request: { text: "hi" }, applications: [], timestamp: new Date().toISOString() });
    err = null;
    try { await approveRequest("REQ-TEST-BAD-STATE"); } catch (e) { err = e; }
    assert.ok(err && err.code === "INVALID_APPROVAL_STATE");
  });

  await checkAsync("TEST 8: submission failure is handled with FAILED state", async () => {
    const requestId = "REQ-TEST-APPROVE-FAIL";
    // Empty citizenId forces the mock submission to fail validation.
    const pending = buildPendingApplication({
      activeCitizen: { ...makeExec().activeCitizen, id: "" },
      requiredDocuments: { income: [], address: [] },
      eligibleSchemes: [],
      query: "income certificate",
      city: "Chennai",
    });
    addRequest({ requestId, status: APPROVAL_STATES.READY_FOR_REVIEW, request: { text: "x" }, applications: [], pendingApplication: pending, timestamp: new Date().toISOString() });
    let err = null;
    try { await approveRequest(requestId); } catch (e) { err = e; }
    assert.ok(err, "must throw on submission failure");
    assert.strictEqual(getRequestById(requestId).status, "FAILED");
  });

  await checkAsync("TEST 9: timeline has 12 stages with correct states", async () => {
    const { timeline } = buildSubmittedTimeline({});
    assert.strictEqual(timeline.length, 12);
    const completed = timeline.filter((s) => s.status === "COMPLETED");
    const current = timeline.filter((s) => s.status === "CURRENT");
    const upcoming = timeline.filter((s) => s.status === "UPCOMING");
    assert.strictEqual(completed.length, 8);
    assert.strictEqual(current.length, 1);
    assert.strictEqual(current[0].key, "DEPARTMENT_REVIEW");
    assert.strictEqual(upcoming.length, 3);
    assert.ok(upcoming.every((s) => !s.timestamp), "upcoming stages must not look completed (no timestamps)");
    assert.ok(timeline.every((s) => s.label && s.description), "each stage needs label + description");
  });

  await checkAsync("TEST 10: progress percentage matches completed stages", async () => {
    const { timeline, progress } = buildSubmittedTimeline({});
    assert.strictEqual(progress, computeProgress(timeline));
    assert.strictEqual(progress, Math.round((8 / 12) * 100));
    assert.strictEqual(computeProgress([]), 0);
  });

  await checkAsync("TEST 11: stored application reflects timeline + progress", async () => {
    const stored = getApplicationById(getRequestById("REQ-TEST-APPROVE-1").submittedApplication.id);
    assert.ok(Array.isArray(stored.timeline) && stored.timeline.length === 12);
    assert.strictEqual(stored.progress, computeProgress(stored.timeline));
    assert.strictEqual(stored.currentStage, "DEPARTMENT_REVIEW");
    assert.ok(stored.applicant && stored.applicant.name === "Mithulesh S");
  });

  console.log("\n=================================================");
  console.log(`  Test Results: ${passed} Passed, ${failed} Failed`);
  console.log("=================================================");
  if (failed > 0) process.exit(1);
}

run();
