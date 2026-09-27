// Phase 6 Step 4 — Failure handling & controlled retry tests.
// Deterministic: stub attempt functions / injected runAttempt, no randomness,
// no production API changes.
import assert from "assert";
import {
  executeWithRetry,
  executeSingleTask,
  runDependencyScheduler,
  normalizeTaskError,
  getRetryConfig,
  isActionAutoRetryable,
  DEFAULT_MAX_RETRIES,
} from "../src/agents/orchestrator.js";
import { eventBus } from "../src/events/eventBus.js";

let passed = 0;
let failed = 0;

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

const retryableErr = (code = "TOOL_TEMPORARILY_UNAVAILABLE") =>
  normalizeTaskError({ code, message: "temporary outage" }, "T");
const fatalErr = () => normalizeTaskError({ code: "INVALID_INPUT", message: "bad input" }, "T");

function scriptedAttempt(script) {
  let n = 0;
  const calls = [];
  return {
    calls,
    fn: async (attemptNo) => {
      n++;
      calls.push(attemptNo);
      const step = script[Math.min(n - 1, script.length - 1)];
      return step;
    },
  };
}

function mockExec(requestId, { runAttempt, maxAttempts = 3 } = {}) {
  return {
    requestId,
    query: "test",
    city: "Chennai",
    planId: "PLAN-TEST",
    log: () => {},
    pushToolCall: () => {},
    failed: [],
    retry: { maxAttempts },
    runAttempt,
    state: {
      applications: [],
      eligibleSchemes: [],
      requiredDocuments: { income: [], address: [] },
      knowledgeResponse: null,
      identityOk: false,
      taskResults: {},
      toolCalls: [],
    },
  };
}

async function run() {
  console.log("=================================================");
  console.log("  Samanvay AI — Phase 6 Step 4 Retry Tests       ");
  console.log("=================================================\n");

  await checkAsync("TEST 0: retry defaults + classification basics", async () => {
    assert.strictEqual(DEFAULT_MAX_RETRIES, 2);
    assert.deepStrictEqual(getRetryConfig(), { maxRetries: 2, maxAttempts: 3 });
    assert.deepStrictEqual(getRetryConfig({ maxRetries: 0 }), { maxRetries: 0, maxAttempts: 1 });
    assert.strictEqual(retryableErr().retryable, true);
    assert.strictEqual(fatalErr().retryable, false);
    assert.strictEqual(normalizeTaskError(new Error("boom"), "L").retryable, false, "unknown → non-retryable");
    assert.strictEqual(normalizeTaskError({ code: "TOOL_EXECUTION_FAILED" }, "L").retryable, false);
    assert.strictEqual(isActionAutoRetryable({ action: "verify_identity" }), true);
    assert.strictEqual(isActionAutoRetryable({ action: "update_address" }), false);
    assert.strictEqual(isActionAutoRetryable({ action: "apply_income_certificate" }), false);
  });

  await checkAsync("TEST 1: retryable failure succeeds on retry (attempts=2)", async () => {
    const s = scriptedAttempt([
      { status: "failed", error: retryableErr() },
      { status: "completed", extra: { ok: true } },
    ]);
    const r = await executeWithRetry({ task: { action: "verify_identity" }, maxAttempts: 3, attempt: s.fn });
    assert.strictEqual(r.status, "completed");
    assert.strictEqual(r.attempts, 2);
    assert.deepStrictEqual(s.calls, [1, 2]);
  });

  await checkAsync("TEST 2: retryable failure exhausts retries (attempts=3, failed)", async () => {
    const s = scriptedAttempt([{ status: "failed", error: retryableErr() }]);
    const r = await executeWithRetry({ task: { action: "verify_identity" }, maxAttempts: 3, attempt: s.fn });
    assert.strictEqual(r.status, "failed");
    assert.strictEqual(r.attempts, 3);
    assert.strictEqual(r.error.errorCode, "TOOL_TEMPORARILY_UNAVAILABLE");
  });

  await checkAsync("TEST 3: non-retryable failure attempts once", async () => {
    const s = scriptedAttempt([{ status: "failed", error: fatalErr() }]);
    const r = await executeWithRetry({ task: { action: "verify_identity" }, maxAttempts: 3, attempt: s.fn });
    assert.strictEqual(r.status, "failed");
    assert.strictEqual(r.attempts, 1);
  });

  await checkAsync("TEST 4: permanently failed T1 blocks T2 (executor never called)", async () => {
    const ran = [];
    const tasks = [
      { id: "T1", action: "a", dependsOn: [] },
      { id: "T2", action: "b", dependsOn: ["T1"] },
    ];
    const { statuses } = await runDependencyScheduler(tasks, {
      execute: async (t) => {
        ran.push(t.id);
        return "failed";
      },
      onBlocked: async () => {},
    });
    assert.deepStrictEqual(ran, ["T1"]);
    assert.strictEqual(statuses.T1, "failed");
    assert.strictEqual(statuses.T2, "blocked");
  });

  await checkAsync("TEST 5: independent branch continues after sibling failure", async () => {
    const tasks = [
      { id: "T1", action: "a", dependsOn: [] },
      { id: "T2", action: "b", dependsOn: ["T1"] },
      { id: "T3", action: "c", dependsOn: [] },
      { id: "T4", action: "d", dependsOn: ["T3"] },
    ];
    const { statuses } = await runDependencyScheduler(tasks, {
      execute: async (t) => (t.id === "T2" ? "failed" : "completed"),
      onBlocked: async () => {},
    });
    assert.strictEqual(statuses.T2, "failed");
    assert.strictEqual(statuses.T3, "completed");
    assert.strictEqual(statuses.T4, "completed");
  });

  await checkAsync("TEST 6: retry does not rerun the dependency (T1x1, T2x2)", async () => {
    const counts = {};
    const tasks = [
      { id: "T1", action: "verify_identity", dependsOn: [] },
      { id: "T2", action: "check_scheme_eligibility", dependsOn: ["T1"] },
    ];
    let t2First = true;
    const { statuses } = await runDependencyScheduler(tasks, {
      execute: async (t) => {
        counts[t.id] = (counts[t.id] || 0) + 1;
        if (t.id === "T2" && t2First) {
          t2First = false;
          const r = await executeWithRetry({
            task: t,
            maxAttempts: 3,
            attempt: async (n) => (n === 1 ? { status: "failed", error: retryableErr() } : { status: "completed" }),
          });
          // simulate the retry loop inside one scheduler execution
          counts[t.id] += r.attempts - 1;
          return r.status;
        }
        return "completed";
      },
      onBlocked: async () => {},
    });
    assert.strictEqual(counts.T1, 1, "dependency must run exactly once");
    assert.strictEqual(counts.T2, 2, "failed task retries within its own execution");
    assert.strictEqual(statuses.T2, "completed");
  });

  await checkAsync("TEST 7: agent_retrying emitted with taskId/attempt/maxAttempts/errorCode", async () => {
    const requestId = "RETRY-EVT-7";
    const seen = [];
    const unsub = eventBus.subscribe(requestId, (e) => seen.push(e));
    const s = scriptedAttempt([
      { status: "failed", error: retryableErr("SERVICE_UNAVAILABLE") },
      { status: "completed", extra: { verified: true } },
    ]);
    const exec = mockExec(requestId, { runAttempt: s.fn, maxAttempts: 3 });
    const task = { id: "T9", taskId: "T9", agent: "identity", action: "verify_identity", tool: "verify_identity", dependsOn: [], status: "pending" };
    const status = await executeSingleTask(task, exec);
    unsub();
    assert.strictEqual(status, "completed");
    const retryEv = seen.find((e) => e.type === "agent_retrying");
    assert.ok(retryEv, "agent_retrying must be emitted");
    assert.strictEqual(retryEv.taskId, "T9");
    assert.strictEqual(retryEv.attempt, 2);
    assert.strictEqual(retryEv.maxAttempts, 3);
    assert.strictEqual(retryEv.errorCode, "SERVICE_UNAVAILABLE");
    assert.ok(!JSON.stringify(retryEv).includes("CIT-"), "no sensitive payload in retry event");
  });

  await checkAsync("TEST 8: successful retry stores only the final result", async () => {
    const exec = mockExec("RETRY-RES-8", {
      maxAttempts: 3,
      runAttempt: scriptedAttempt([
        { status: "failed", error: retryableErr() },
        { status: "completed", extra: { verified: true, citizenId: "CIT-1" } },
      ]).fn,
    });
    const task = { id: "T2", taskId: "T2", agent: "identity", action: "verify_identity", tool: "verify_identity", dependsOn: [], status: "pending" };
    const status = await executeSingleTask(task, exec);
    assert.strictEqual(status, "completed");
    const res = exec.state.taskResults.T2;
    assert.strictEqual(res.status, "completed");
    assert.strictEqual(res.attempts, 2);
    assert.strictEqual(res.recovered, true);
    assert.strictEqual(res.verified, true);
    assert.ok(!res.error, "final result must not carry the intermediate failure");
    assert.deepStrictEqual(exec.failed, [], "failed list must not contain recovered task");
    assert.strictEqual(task.attempts, 2);
  });

  await checkAsync("TEST 9: side-effecting submit is not blindly retried", async () => {
    const s = scriptedAttempt([{ status: "failed", error: retryableErr() }]);
    const r = await executeWithRetry({
      task: { action: "apply_income_certificate" },
      maxAttempts: 3,
      attempt: s.fn,
    });
    assert.strictEqual(r.status, "failed");
    assert.strictEqual(r.attempts, 1, "submit must run exactly once even for retryable-coded errors");
    // And through the real single-task path:
    const exec = mockExec("RETRY-SFX-9", {
      maxAttempts: 3,
      runAttempt: scriptedAttempt([{ status: "failed", error: retryableErr() }]).fn,
    });
    const task = { id: "T5", taskId: "T5", agent: "government_service", action: "apply_income_certificate", tool: "apply_income_certificate", dependsOn: [], status: "pending" };
    const status = await executeSingleTask(task, exec);
    assert.strictEqual(status, "failed");
    assert.strictEqual(task.attempts, 1);
    assert.strictEqual(exec.state.taskResults.T5.errorCode, "TOOL_TEMPORARILY_UNAVAILABLE");
    assert.strictEqual(exec.state.taskResults.T5.attempts, 1);
  });

  console.log("\n=================================================");
  console.log(`  Test Results: ${passed} Passed, ${failed} Failed`);
  console.log("=================================================");
  if (failed > 0) process.exit(1);
}

run();
