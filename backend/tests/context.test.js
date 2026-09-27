// Phase 6 Step 3 — Inter-agent context & result propagation tests.
import assert from "assert";
import {
  resolveDependencyResults,
  buildTaskContext,
  findDependencyValue,
  buildMissingResultError,
  runDependencyScheduler,
} from "../src/agents/orchestrator.js";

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

function task(id, deps = [], input = {}) {
  return { id, taskId: id, agent: "identity", action: `action_${id}`, tool: null, params: input, dependsOn: deps, status: "pending" };
}

async function run() {
  console.log("=================================================");
  console.log("  Samanvay AI — Phase 6 Step 3 Context Tests     ");
  console.log("=================================================\n");

  await checkAsync("TEST 1: linear T1 -> T2 -> T3 propagates results downstream", async () => {
    const store = {
      T1: { status: "completed", verified: true, citizenId: "CIT-001" },
      T2: { status: "completed", documents: { income: ["Aadhaar"] } },
    };
    const t2 = task("T2", ["T1"]);
    const t3 = task("T3", ["T2"]);
    assert.deepStrictEqual(resolveDependencyResults(t2, store), { T1: store.T1 });
    assert.deepStrictEqual(resolveDependencyResults(t3, store), { T2: store.T2 });
    // Consumers resolve provenance explicitly:
    assert.strictEqual(findDependencyValue(resolveDependencyResults(t2, store), (r) => r.citizenId).value, "CIT-001");
  });

  await checkAsync("TEST 2: T3 with deps [T1,T2] receives both results", async () => {
    const store = { T1: { status: "completed", a: 1 }, T2: { status: "completed", b: 2 } };
    const deps = resolveDependencyResults(task("T3", ["T1", "T2"]), store);
    assert.deepStrictEqual(Object.keys(deps).sort(), ["T1", "T2"]);
    assert.strictEqual(deps.T1.a, 1);
    assert.strictEqual(deps.T2.b, 2);
  });

  await checkAsync("TEST 3: only declared dependencies are passed (T2 excluded)", async () => {
    const store = { T1: { status: "completed" }, T2: { status: "completed" } };
    const deps = resolveDependencyResults(task("T3", ["T1"]), store);
    assert.deepStrictEqual(Object.keys(deps), ["T1"]);
    assert.ok(!("T2" in deps));
  });

  await checkAsync("TEST 4: original task input preserved alongside dependencyResults", async () => {
    const t = task("T3", ["T1"], { service: "income_certificate", applicationId: "SAM-X" });
    const store = { T1: { status: "completed", citizenId: "CIT-001" } };
    const ctx = buildTaskContext(t, store, { requestId: "R1", planId: "P1" });
    assert.strictEqual(ctx.input, t.params, "input must be the same reference, not a copy/overwrite");
    assert.deepStrictEqual(ctx.input, { service: "income_certificate", applicationId: "SAM-X" });
    assert.deepStrictEqual(ctx.dependencyResults, { T1: store.T1 });
    assert.ok(ctx.input !== ctx.dependencyResults);
    assert.deepStrictEqual(t.params, { service: "income_certificate", applicationId: "SAM-X" }, "task input must be unmutated");
    assert.deepStrictEqual(ctx.dependencyTaskIds, ["T1"]);
  });

  await checkAsync("TEST 5: missing dependency result throws ORCHESTRATION_DEPENDENCY_RESULT_MISSING", async () => {
    const t = task("T2", ["T1"]);
    let err = null;
    try {
      resolveDependencyResults(t, {}, { requestId: "REQ-M", planId: "PLAN-M" });
    } catch (e) {
      err = e;
    }
    assert.ok(err, "must throw");
    assert.strictEqual(err.code, "ORCHESTRATION_DEPENDENCY_RESULT_MISSING");
    assert.deepStrictEqual(err.details, { taskId: "T2", dependencyTaskId: "T1", requestId: "REQ-M", planId: "PLAN-M" });
    const direct = buildMissingResultError({ taskId: "T2", dependencyTaskId: "T1" });
    assert.strictEqual(direct.code, "ORCHESTRATION_DEPENDENCY_RESULT_MISSING");
  });

  await checkAsync("TEST 6: failed T1 still blocks T2 and its agent never runs", async () => {
    const ran = [];
    const blocked = [];
    const tasks = [task("T1"), task("T2", ["T1"])];
    const { statuses } = await runDependencyScheduler(tasks, {
      execute: async (t) => {
        ran.push(t.id);
        // T2 must never reach execution; resolve would also throw on gaps
        if (t.id === "T2") {
          const store = { T1: { status: "failed", error: "boom" } };
          resolveDependencyResults(t, store);
        }
        return "failed";
      },
      onBlocked: async (t) => blocked.push(t.id),
    });
    assert.deepStrictEqual(ran, ["T1"]);
    assert.strictEqual(statuses.T2, "blocked");
    assert.deepStrictEqual(blocked, ["T2"]);
  });

  await checkAsync("TEST 7: scheduler-level propagation — income consumes doc result only via declared dep", async () => {
    // Simulates orchestrator flow: T1 identity -> T2 docs -> T3 income.
    // T3 must read documents from T2's stored result, not global state.
    const store = {};
    const seen = {};
    const tasks = [task("T1"), task("T2", ["T1"]), task("T3", ["T2"]), task("T4", ["T1"])];
    await runDependencyScheduler(tasks, {
      execute: async (t) => {
        const deps = resolveDependencyResults(t, store, {});
        seen[t.id] = Object.keys(deps);
        if (t.id === "T1") store.T1 = { status: "completed", citizenId: "CIT-001" };
        if (t.id === "T2") store.T2 = { status: "completed", documents: { income: ["Aadhaar"] } };
        if (t.id === "T3") {
          const docs = findDependencyValue(deps, (r) => r?.documents?.income);
          assert.ok(docs && docs.key === "T2", "income must consume T2's checklist");
          assert.deepStrictEqual(docs.value, ["Aadhaar"]);
          store.T3 = { status: "completed", documentsSource: `dependency:${docs.key}` };
        }
        if (t.id === "T4") store.T4 = { status: "completed" };
        return "completed";
      },
      onBlocked: async () => {},
    });
    assert.deepStrictEqual(seen.T3, ["T2"], "T3 sees only its declared dep");
    assert.deepStrictEqual(seen.T4, ["T1"], "T4 sees only its declared dep");
    assert.strictEqual(store.T3.documentsSource, "dependency:T2");
  });

  console.log("\n=================================================");
  console.log(`  Test Results: ${passed} Passed, ${failed} Failed`);
  console.log("=================================================");
  if (failed > 0) process.exit(1);
}

run();
