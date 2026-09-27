// Phase 6 Step 2 — Dependency-aware orchestration tests.
// Unit-tests the exported scheduler (runDependencyScheduler) with stub
// executors, so ordering / blocking / deadlock behavior is verified without
// touching agents, MCP tools, or the network.
import assert from "assert";
import {
  runDependencyScheduler,
  getTaskKey,
  getTaskDeps,
} from "../src/agents/orchestrator.js";

let passed = 0;
let failed = 0;

function t(id, deps = []) {
  return { id, taskId: id, agent: "identity", action: `action_${id}`, tool: null, dependsOn: deps, status: "pending" };
}

function trackExecutor({ fail = new Set(), order = [] } = {}) {
  return async (task) => {
    order.push(getTaskKey(task));
    return fail.has(getTaskKey(task)) ? "failed" : "completed";
  };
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

async function run() {
  console.log("=================================================");
  console.log("  Samanvay AI — Phase 6 Step 2 Scheduler Tests   ");
  console.log("=================================================\n");

  await checkAsync("TEST 1: linear T1 -> T2 -> T3 completes in order", async () => {
    const order = [];
    const tasks = [t("T1"), t("T2", ["T1"]), t("T3", ["T2"])];
    const { statuses } = await runDependencyScheduler(tasks, { execute: trackExecutor({ order }) });
    assert.deepStrictEqual(order, ["T1", "T2", "T3"]);
    assert.deepStrictEqual(statuses, { T1: "completed", T2: "completed", T3: "completed" });
  });

  await checkAsync("TEST 2: diamond T1 -> {T2,T3} -> T4 respects levels", async () => {
    const order = [];
    const tasks = [t("T1"), t("T2", ["T1"]), t("T3", ["T1"]), t("T4", ["T2", "T3"])];
    const { statuses } = await runDependencyScheduler(tasks, { execute: trackExecutor({ order }) });
    assert.strictEqual(order[0], "T1");
    assert.strictEqual(order[order.length - 1], "T4");
    assert.ok(order.indexOf("T2") < order.indexOf("T4"));
    assert.ok(order.indexOf("T3") < order.indexOf("T4"));
    assert.ok(Object.values(statuses).every((s) => s === "completed"));
  });

  await checkAsync("TEST 3: shuffled array [T4,T2,T1,T3] still executes T1->T2->T3->T4", async () => {
    const order = [];
    const tasks = [t("T4", ["T3"]), t("T2", ["T1"]), t("T1"), t("T3", ["T2"])];
    const { order: execOrder } = await runDependencyScheduler(tasks, { execute: trackExecutor({ order }) });
    assert.deepStrictEqual(execOrder, ["T1", "T2", "T3", "T4"]);
    assert.deepStrictEqual(order, ["T1", "T2", "T3", "T4"]);
  });

  await checkAsync("TEST 4: failed T1 blocks dependent T2 (T2 never executes)", async () => {
    const order = [];
    const blocked = [];
    const tasks = [t("T1"), t("T2", ["T1"])];
    const { statuses } = await runDependencyScheduler(tasks, {
      execute: trackExecutor({ order, fail: new Set(["T1"]) }),
      onBlocked: async (task, reason) => blocked.push({ id: getTaskKey(task), reason }),
    });
    assert.deepStrictEqual(order, ["T1"], "T2 must not execute");
    assert.strictEqual(statuses.T1, "failed");
    assert.strictEqual(statuses.T2, "blocked");
    assert.strictEqual(blocked.length, 1);
    assert.ok(blocked[0].reason.includes("T1"), `reason must name T1, got: ${blocked[0].reason}`);
  });

  await checkAsync("TEST 5: independent branch survives sibling failure", async () => {
    const order = [];
    const tasks = [t("T1"), t("T2", ["T1"]), t("T3"), t("T4", ["T3"])];
    const { statuses } = await runDependencyScheduler(tasks, {
      execute: trackExecutor({ order, fail: new Set(["T1"]) }),
      onBlocked: async () => {},
    });
    assert.strictEqual(statuses.T2, "blocked");
    assert.strictEqual(statuses.T3, "completed");
    assert.strictEqual(statuses.T4, "completed");
    assert.ok(!order.includes("T2"), "blocked T2 must not execute");
    assert.ok(order.includes("T3") && order.includes("T4"));
  });

  await checkAsync("TEST 6: cyclic plan throws ORCHESTRATION_DEPENDENCY_DEADLOCK", async () => {
    const tasks = [t("T1", ["T2"]), t("T2", ["T1"])];
    let err = null;
    try {
      await runDependencyScheduler(tasks, { execute: trackExecutor(), requestId: "REQ-X", planId: "PLAN-X" });
    } catch (e) {
      err = e;
    }
    assert.ok(err, "must throw instead of hanging");
    assert.strictEqual(err.code, "ORCHESTRATION_DEPENDENCY_DEADLOCK");
    assert.deepStrictEqual(err.details.remainingTaskIds.sort(), ["T1", "T2"]);
    assert.strictEqual(err.details.requestId, "REQ-X");
    assert.strictEqual(err.details.planId, "PLAN-X");
    assert.ok(err.details.dependencyState.T1, "must include dependency state");
  });

  await checkAsync("TEST 6b: dangling dependency reference also deadlocks safely", async () => {
    const tasks = [t("T1"), t("T2", ["GHOST"])];
    let err = null;
    try {
      await runDependencyScheduler(tasks, { execute: trackExecutor() });
    } catch (e) {
      err = e;
    }
    assert.ok(err);
    assert.strictEqual(err.code, "ORCHESTRATION_DEPENDENCY_DEADLOCK");
    assert.ok(err.details.remainingTaskIds.includes("T2"));
  });

  await checkAsync("TEST 7: legacy `dependencies`/`taskId` alias shapes still schedule", async () => {
    const order = [];
    const tasks = [
      { taskId: "T1", agent: "identity", action: "a", dependencies: [] },
      { taskId: "T2", agent: "status", action: "b", dependencies: ["T1"] },
    ];
    assert.strictEqual(getTaskKey(tasks[0]), "T1");
    assert.deepStrictEqual(getTaskDeps(tasks[1]), ["T1"]);
    const { statuses } = await runDependencyScheduler(tasks, { execute: trackExecutor({ order }) });
    assert.deepStrictEqual(order, ["T1", "T2"]);
    assert.strictEqual(statuses.T2, "completed");
  });

  console.log("\n=================================================");
  console.log(`  Test Results: ${passed} Passed, ${failed} Failed`);
  console.log("=================================================");
  if (failed > 0) process.exit(1);
}

run();
