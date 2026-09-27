// Human-in-the-loop approval for Income Certificate submission (SIH demo).
//
// Principle: "AI prepares. Citizen approves. Agent executes."
// The `apply_income_certificate` tool represents ACTUAL submission, so the
// initial orchestration only PREPARES the application and stops at
// READY_FOR_REVIEW. Only POST /api/orchestrate/:requestId/approve executes
// the existing MCP/tool flow (governmentServiceAgent -> registry ->
// RevenueConnector -> mock API, which still generates + stores the ID).
//
// No new database: uses the existing in-memory mockData stores.

import { governmentServiceAgent } from "./governmentServiceAgent.js";
import { getRequestById, addRequest, getApplicationById } from "../data/mockData.js";
import { eventBus } from "../events/eventBus.js";
import { nowIso } from "../utils/ids.js";

export const APPROVAL_STATES = {
  PREPARING: "PREPARING",
  READY_FOR_REVIEW: "READY_FOR_REVIEW",
  APPROVED: "APPROVED",
  SUBMITTING: "SUBMITTING",
  SUBMITTED: "SUBMITTED",
  FAILED: "FAILED",
};

// Only the income-certificate submission is gated. Everything else
// (identity, documents, eligibility, RAG, address update) runs as before.
export function shouldDeferTask(task) {
  return task?.agent === "government_service" && task?.action === "apply_income_certificate";
}

function pick(v, fallback = "") {
  return typeof v === "string" && v ? v : fallback;
}

// Snapshot of the prepared application shown on the Review screen.
// Contains NO application ID — none exists before approval.
export function buildPendingApplication({ activeCitizen = {}, requiredDocuments = {}, eligibleSchemes = [], query = "", city = "" } = {}) {
  const incomeDocs = Array.isArray(requiredDocuments.income) ? [...requiredDocuments.income] : [];
  return {
    type: "INCOME_CERTIFICATE",
    action: "apply_income_certificate",
    service: "Income Certificate",
    department: "Revenue Department",
    details: {
      name: pick(activeCitizen.name),
      dateOfBirth: pick(activeCitizen.dob),
      address: pick(activeCitizen.address),
      city: pick(activeCitizen.city, city),
      state: pick(activeCitizen.state),
      pinCode: pick(activeCitizen.pincode),
      mobile: pick(activeCitizen.mobile),
      citizenId: pick(activeCitizen.id),
    },
    requiredDocuments: incomeDocs,
    eligibility: {
      checked: true,
      eligible: eligibleSchemes.length > 0,
      matchedCount: eligibleSchemes.length,
    },
    query,
    preparedAt: nowIso(),
  };
}

// ---------------------------------------------------------------------------
// Detailed 12-stage application timeline (Income Certificate).
// ---------------------------------------------------------------------------

const STAGE_DESCRIPTIONS = {
  REQUEST_RECEIVED: "Your request was received and registered.",
  IDENTITY_VERIFIED: "Your identity information has been successfully verified.",
  DOCUMENTS_CHECKED: "The required documents for your application have been checked.",
  ELIGIBILITY_VERIFIED: "Your eligibility for this service has been verified.",
  APPLICATION_PREPARED: "Your application was prepared using your verified details.",
  USER_APPROVAL: "You reviewed and approved the application for submission.",
  APPLICATION_APPROVED: "Your approval was recorded. The application is ready to submit.",
  APPLICATION_SUBMITTED: "Your application has been submitted to the department.",
  DEPARTMENT_REVIEW: "Your application is currently under department review.",
  DOCUMENT_VERIFICATION: "Department officers will verify your documents at this stage.",
  PROCESSING: "Your certificate will be processed after document verification.",
  ISSUED: "Your income certificate will be issued for download.",
};

function stage(key, label, status, timestamp = null, extra = {}) {
  return {
    key,
    label,
    description: STAGE_DESCRIPTIONS[key] || "",
    status,
    ...(timestamp ? { timestamp } : {}),
    ...extra,
  };
}

// Timeline for a SUBMITTED application: stages 1-8 COMPLETED, Department
// Review CURRENT, the rest UPCOMING. Progress is derived, never hardcoded.
export function buildSubmittedTimeline({ preparedAt = null, approvedAt = null, submittedAt = null } = {}) {
  const now = nowIso();
  const t = {
    received: preparedAt || now,
    prepared: preparedAt || now,
    approved: approvedAt || now,
    submitted: submittedAt || now,
  };
  const list = [
    stage("REQUEST_RECEIVED", "Request Received", "COMPLETED", t.received),
    stage("IDENTITY_VERIFIED", "Identity Verified", "COMPLETED", t.received),
    stage("DOCUMENTS_CHECKED", "Documents Checked", "COMPLETED", t.received),
    stage("ELIGIBILITY_VERIFIED", "Eligibility Verified", "COMPLETED", t.received),
    stage("APPLICATION_PREPARED", "Application Prepared", "COMPLETED", t.prepared),
    stage("USER_APPROVAL", "Approved by You", "COMPLETED", t.approved),
    stage("APPLICATION_APPROVED", "Application Approved", "COMPLETED", t.approved),
    stage("APPLICATION_SUBMITTED", "Application Submitted", "COMPLETED", t.submitted),
    stage("DEPARTMENT_REVIEW", "Department Review", "CURRENT", t.submitted),
    stage("DOCUMENT_VERIFICATION", "Document Verification", "UPCOMING"),
    stage("PROCESSING", "Certificate Processing", "UPCOMING"),
    stage("ISSUED", "Certificate Issued", "UPCOMING"),
  ];
  return { timeline: list, progress: computeProgress(list) };
}

export function computeProgress(timeline = []) {
  if (!Array.isArray(timeline) || timeline.length === 0) return 0;
  const completed = timeline.filter((s) => s.status === "COMPLETED").length;
  return Math.round((completed / timeline.length) * 100);
}

function approvalError(code, message, statusCode = 400) {
  const err = new Error(message);
  err.code = code;
  err.statusCode = statusCode;
  return err;
}

// ---------------------------------------------------------------------------
// Approval execution: PREPARING -> READY_FOR_REVIEW -> APPROVED ->
// SUBMITTING -> SUBMITTED. Idempotent: a second call returns the already
// submitted application without creating another one.
// ---------------------------------------------------------------------------

export async function approveRequest(requestId) {
  const record = getRequestById(requestId);
  if (!record) {
    throw approvalError("REQUEST_NOT_FOUND", "Request not found.", 404);
  }

  // Idempotency: approval attempted twice returns the existing application.
  if (record.status === "SUBMITTED" && record.submittedApplication) {
    return { alreadySubmitted: true, application: record.submittedApplication };
  }
  if (record.status === "SUBMITTING" || record.status === "APPROVED") {
    // A submission is already in progress/finalized from a concurrent call.
    if (record.submittedApplication) {
      return { alreadySubmitted: true, application: record.submittedApplication };
    }
    throw approvalError("APPROVAL_IN_PROGRESS", "Submission is already in progress for this request.", 409);
  }
  if (record.status !== APPROVAL_STATES.READY_FOR_REVIEW || !record.pendingApplication) {
    throw approvalError(
      "INVALID_APPROVAL_STATE",
      `Request cannot be approved from status "${record.status}". Only requests awaiting review can be approved.`,
      409
    );
  }

  const pending = record.pendingApplication;
  const approvedAt = nowIso();

  record.status = APPROVAL_STATES.APPROVED;
  record.approvedAt = approvedAt;
  addRequest(record);
  eventBus.emitEvent(requestId, {
    type: "application_approved",
    requestId,
    applicationType: pending.type,
    status: APPROVAL_STATES.APPROVED,
    timestamp: approvedAt,
  });

  record.status = APPROVAL_STATES.SUBMITTING;
  addRequest(record);
  eventBus.emitEvent(requestId, {
    type: "application_submitting",
    requestId,
    applicationType: pending.type,
    status: APPROVAL_STATES.SUBMITTING,
    timestamp: nowIso(),
  });

  try {
    // Execute the EXISTING submission flow — same agent/tool/connector path.
    const r = await governmentServiceAgent.applyIncomeCertificate({
      citizenId: pending.details.citizenId,
      documents: pending.requiredDocuments,
      _context: {
        requestId,
        agent: governmentServiceAgent.name,
        taskId: "APPROVAL",
        action: "apply_income_certificate",
        tool: "apply_income_certificate",
      },
    });
    if (!r.success) {
      throw approvalError(r.error?.code || "SUBMISSION_FAILED", r.error?.message || "Application submission failed.", 500);
    }

    const submittedAt = nowIso();
    const stored = getApplicationById(r.toolResult.result.applicationId);
    const { timeline, progress } = buildSubmittedTimeline({
      preparedAt: pending.preparedAt,
      approvedAt,
      submittedAt,
    });

    // Enrich the stored mock application with citizen-friendly detail.
    // (Mutates the in-memory record; no new database.)
    if (stored) {
      Object.assign(stored, {
        type: pending.type,
        status: "Submitted",
        statusDetail: "Department Review",
        currentStage: "DEPARTMENT_REVIEW",
        progress,
        timeline,
        applicant: { ...pending.details },
        documents: pending.requiredDocuments.map((d) => ({ name: d, status: "Verified" })),
        eligibility: { ...pending.eligibility },
        approvedAt,
        submittedAt,
      });
    }

    const submittedApplication = {
      id: r.toolResult.result.applicationId,
      service: "Income Certificate",
      type: pending.type,
      status: "Submitted",
      statusDetail: "Department Review",
      currentStage: "DEPARTMENT_REVIEW",
      progress,
      timeline,
      applicant: { ...pending.details },
      documents: pending.requiredDocuments.map((d) => ({ name: d, status: "Verified" })),
      eligibility: { ...pending.eligibility },
      approvedAt,
      submittedAt,
    };

    record.status = APPROVAL_STATES.SUBMITTED;
    record.submittedApplication = submittedApplication;
    // Keep the legacy applications array consistent for admin views.
    if (Array.isArray(record.applications) && !record.applications.some((a) => a.id === submittedApplication.id)) {
      record.applications.push({ id: submittedApplication.id, service: "Income Certificate", status: "Submitted" });
    }
    addRequest(record);

    eventBus.emitEvent(requestId, {
      type: "application_submitted",
      requestId,
      applicationId: submittedApplication.id,
      applicationType: pending.type,
      status: APPROVAL_STATES.SUBMITTED,
      application: submittedApplication,
      timestamp: submittedAt,
    });

    return { alreadySubmitted: false, application: submittedApplication };
  } catch (err) {
    record.status = APPROVAL_STATES.FAILED;
    record.approvalError = err?.message || "Submission failed";
    addRequest(record);
    eventBus.emitEvent(requestId, {
      type: "application_submission_failed",
      requestId,
      applicationType: pending.type,
      status: APPROVAL_STATES.FAILED,
      error: err?.message || "Submission failed",
      timestamp: nowIso(),
    });
    if (err && err.statusCode) throw err;
    throw approvalError("SUBMISSION_FAILED", err?.message || "Application submission failed.", 500);
  }
}
