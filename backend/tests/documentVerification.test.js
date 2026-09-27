// Standalone Automated Test Suite for Phase 7 Document Agent Verification & Canonical Contract
import assert from "assert";
import { parseDocument } from "../src/documents/documentProcessor.js";
import { classifyDocument } from "../src/documents/documentClassifier.js";
import { extractFields } from "../src/documents/fieldExtractor.js";
import { runVerificationEngine } from "../src/documents/verificationEngine.js";
import { documentAgent } from "../src/agents/documentAgent.js";
import { SYNTHETIC_TEMPLATES, SYNTHETIC_CITIZEN } from "../src/documents/syntheticFixtures.js";
import { verificationResultSchema } from "../src/documents/schemas.js";
import { buildVerificationResult } from "../src/documents/verificationResult.js";
import { isDocumentValid, requiresManualReview, canProceedWithService } from "../src/documents/verificationPolicy.js";
import { eventBus } from "../src/events/eventBus.js";

async function runTests() {
  console.log("=================================================");
  console.log("  Running Samanvay AI — Document Contract Tests  ");
  console.log("=================================================\n");

  let passed = 0;
  let failed = 0;

  function makeMockFile(content, name = "test.txt", mime = "text/plain") {
    return {
      originalname: name,
      mimetype: mime,
      size: Buffer.byteLength(content),
      buffer: Buffer.from(content, "utf8"),
    };
  }

  // Test 1: Valid Income Certificate & Canonical Schema Validation
  try {
    const file = makeMockFile(SYNTHETIC_TEMPLATES.INCOME_CERTIFICATE_VALID, "income_certificate.txt");
    const result = await documentAgent.verifyDocument({
      file,
      requestId: "TEST-REQ-001",
      citizenProfile: SYNTHETIC_CITIZEN,
    });

    assert.strictEqual(result.success, true);
    assert.ok(result.verificationResult, "Response must include verificationResult");

    const vResult = result.verificationResult;
    assert.strictEqual(vResult.status, "VALID");
    assert.strictEqual(vResult.simulated, true);
    assert.ok(vResult.processingConfidence >= 0 && vResult.processingConfidence <= 1);
    assert.strictEqual(vResult.document.documentType, "INCOME_CERTIFICATE");
    assert.strictEqual(vResult.document.fileName, "income_certificate.txt");
    assert.strictEqual(vResult.checks.requiredFields, "PASS");
    assert.strictEqual(vResult.checks.citizenIdMatch, "PASS");
    assert.strictEqual(vResult.checks.nameMatch, "PASS");
    assert.strictEqual(vResult.checks.validityPeriod, "PASS");

    // Must parse successfully against Zod contract
    verificationResultSchema.parse(vResult);

    console.log("✓ Test 1 Passed: Valid Income Certificate -> VALID & Canonical Contract Validated");
    passed++;
  } catch (err) {
    console.error("✗ Test 1 Failed:", err.message);
    failed++;
  }

  // Test 2: Missing Required Field
  try {
    const file = makeMockFile(SYNTHETIC_TEMPLATES.INCOME_CERTIFICATE_MISSING_FIELD, "income_missing.txt");
    const result = await documentAgent.verifyDocument({
      file,
      requestId: "TEST-REQ-002",
      citizenProfile: SYNTHETIC_CITIZEN,
    });

    const vResult = result.verificationResult;
    assert.strictEqual(vResult.status, "INVALID");
    assert.ok(Array.isArray(vResult.errors), "errors must be an array");
    assert.ok(vResult.errors.length > 0, "errors must have at least one message");
    assert.strictEqual(vResult.checks.requiredFields, "FAIL");

    verificationResultSchema.parse(vResult);

    console.log("✓ Test 2 Passed: Missing Required Field -> INVALID");
    passed++;
  } catch (err) {
    console.error("✗ Test 2 Failed:", err.message);
    failed++;
  }

  // Test 3: Citizen ID / Name Mismatch
  try {
    const file = makeMockFile(SYNTHETIC_TEMPLATES.INCOME_CERTIFICATE_CITIZEN_MISMATCH, "income_mismatch.txt");
    const result = await documentAgent.verifyDocument({
      file,
      requestId: "TEST-REQ-003",
      citizenProfile: SYNTHETIC_CITIZEN,
    });

    const vResult = result.verificationResult;
    assert.strictEqual(vResult.status, "INVALID");
    assert.strictEqual(vResult.checks.citizenIdMatch, "FAIL");
    assert.strictEqual(vResult.checks.nameMatch, "FAIL");

    verificationResultSchema.parse(vResult);

    console.log("✓ Test 3 Passed: Citizen Profile Mismatch -> INVALID");
    passed++;
  } catch (err) {
    console.error("✗ Test 3 Failed:", err.message);
    failed++;
  }

  // Test 4: Expired Document
  try {
    const file = makeMockFile(SYNTHETIC_TEMPLATES.INCOME_CERTIFICATE_EXPIRED, "income_expired.txt");
    const result = await documentAgent.verifyDocument({
      file,
      requestId: "TEST-REQ-004",
      citizenProfile: SYNTHETIC_CITIZEN,
    });

    const vResult = result.verificationResult;
    assert.strictEqual(vResult.status, "INVALID");
    assert.strictEqual(vResult.checks.validityPeriod, "FAIL");

    verificationResultSchema.parse(vResult);

    console.log("✓ Test 4 Passed: Expired Document -> INVALID (validityPeriod: FAIL)");
    passed++;
  } catch (err) {
    console.error("✗ Test 4 Failed:", err.message);
    failed++;
  }

  // Test 5: REVIEW_REQUIRED status handling
  try {
    const customReviewResult = buildVerificationResult({
      verificationId: "VER-2026-TEST-REV",
      requestId: "REQ-2026-TEST-REV",
      file: { originalname: "address.txt", mimetype: "text/plain" },
      documentType: "ADDRESS_PROOF",
      fields: { consumerName: "Aarav Sharma", citizenId: "CIT-2026-8841", address: "Mumbai, Maharashtra" },
      verification: {
        status: "REVIEW_REQUIRED",
        confidence: 0.85,
        checks: [
          { name: "address_consistency", status: "WARNING" },
        ],
        warnings: ["Address differs from registered state"],
      },
    });

    assert.strictEqual(customReviewResult.status, "REVIEW_REQUIRED");
    assert.strictEqual(customReviewResult.checks.addressConsistency, "WARNING");
    verificationResultSchema.parse(customReviewResult);

    console.log("✓ Test 5 Passed: REVIEW_REQUIRED status conforms to canonical contract");
    passed++;
  } catch (err) {
    console.error("✗ Test 5 Failed:", err.message);
    failed++;
  }

  // Test 6: Strict Zod Contract Rejection on Malformed Data
  try {
    let threw = false;
    try {
      verificationResultSchema.parse({
        verificationId: "VER-123",
        // missing requestId, document, checks etc.
        status: "NOT_A_VALID_STATUS",
      });
    } catch {
      threw = true;
    }
    assert.strictEqual(threw, true, "Zod schema must reject malformed verification results");
    console.log("✓ Test 6 Passed: verificationResultSchema rejects invalid schema payloads");
    passed++;
  } catch (err) {
    console.error("✗ Test 6 Failed:", err.message);
    failed++;
  }

  // Test 7: Verification Policy Consumer Helper Functions
  try {
    const validResult = { status: "VALID" };
    const invalidResult = { status: "INVALID" };
    const reviewResult = { status: "REVIEW_REQUIRED" };

    assert.strictEqual(isDocumentValid(validResult), true);
    assert.strictEqual(isDocumentValid(invalidResult), false);
    assert.strictEqual(isDocumentValid(reviewResult), false);

    assert.strictEqual(requiresManualReview(reviewResult), true);
    assert.strictEqual(requiresManualReview(validResult), false);

    assert.strictEqual(canProceedWithService(validResult), true);
    assert.strictEqual(canProceedWithService(invalidResult), false);
    assert.strictEqual(canProceedWithService(reviewResult), false);

    console.log("✓ Test 7 Passed: Verification Policy Functions (isDocumentValid, requiresManualReview, canProceedWithService)");
    passed++;
  } catch (err) {
    console.error("✗ Test 7 Failed:", err.message);
    failed++;
  }

  // Test 8: SSE Event Emission & Compact Machine-Readable Payload
  try {
    const sseEvents = [];
    const testReqId = "TEST-SSE-ORDER-008";
    const unsubscribe = eventBus.subscribe(testReqId, (ev) => {
      sseEvents.push(ev);
    });

    const file = makeMockFile(SYNTHETIC_TEMPLATES.INCOME_CERTIFICATE_VALID, "income.txt");
    await documentAgent.verifyDocument({
      file,
      requestId: testReqId,
      citizenProfile: SYNTHETIC_CITIZEN,
    });

    unsubscribe();

    const compEvent = sseEvents.find((e) => e.type === "document_verification_completed");
    assert.ok(compEvent, "Must emit document_verification_completed");
    assert.ok(compEvent.data, "Must have data payload in SSE event");
    assert.strictEqual(compEvent.data.status, "VALID");
    assert.strictEqual(compEvent.data.documentType, "INCOME_CERTIFICATE");
    assert.ok(compEvent.data.processingConfidence >= 0 && compEvent.data.processingConfidence <= 1);
    assert.ok(compEvent.data.verificationId, "Must contain verificationId");

    console.log("✓ Test 8 Passed: SSE Completion Event has compact machine-readable payload");
    passed++;
  } catch (err) {
    console.error("✗ Test 8 Failed:", err.message);
    failed++;
  }

  // Test 9: Concurrent Verification Requests Isolation
  try {
    const reqId1 = "TEST-CONCURRENT-001";
    const reqId2 = "TEST-CONCURRENT-002";

    const p1 = documentAgent.verifyDocument({
      file: makeMockFile(SYNTHETIC_TEMPLATES.INCOME_CERTIFICATE_VALID, "doc1.txt"),
      requestId: reqId1,
      citizenProfile: SYNTHETIC_CITIZEN,
    });

    const p2 = documentAgent.verifyDocument({
      file: makeMockFile(SYNTHETIC_TEMPLATES.INCOME_CERTIFICATE_CITIZEN_MISMATCH, "doc2.txt"),
      requestId: reqId2,
      citizenProfile: SYNTHETIC_CITIZEN,
    });

    const [r1, r2] = await Promise.all([p1, p2]);

    assert.strictEqual(r1.verificationResult.status, "VALID");
    assert.strictEqual(r2.verificationResult.status, "INVALID");
    assert.strictEqual(r1.verificationResult.requestId, reqId1);
    assert.strictEqual(r2.verificationResult.requestId, reqId2);

    console.log("✓ Test 9 Passed: Concurrent Verification Requests Isolated Correctly");
    passed++;
  } catch (err) {
    console.error("✗ Test 9 Failed:", err.message);
    failed++;
  }

  console.log("\n=================================================");
  console.log(`  Test Results: ${passed} Passed, ${failed} Failed`);
  console.log("=================================================");

  if (failed > 0) {
    process.exit(1);
  }
}

runTests();
