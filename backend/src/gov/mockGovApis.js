// Mock Government APIs — synthetic simulations only.
// Each function simulates an external department system with latency.
// Swap these with real authorized adapters later; agents/tools must not change.

import { simLatency, genAppId } from "../utils/ids.js";
import {
  citizen,
  schemes,
  documentsMap,
  addApplication,
  getApplicationById,
} from "../data/mockData.js";

export async function mockVerifyIdentity({ citizenId, citizenProfile }) {
  await simLatency(150, 350);
  if (!citizenId) {
    return { success: false, error: { code: "INVALID_INPUT", message: "citizenId required" } };
  }
  if (citizenId === citizen.id) {
    return {
      success: true,
      verified: true,
      citizen,
      message: "Identity verified (simulated)",
    };
  }
  // Demo mode: accept a supplied synthetic citizen profile (e.g. CIT-2026-001
  // from the citizen onboarding). Requests without a profile still use the
  // default mock citizen above, so legacy behavior is preserved.
  if (typeof citizenId === "string" && citizenProfile && typeof citizenProfile === "object" && citizenProfile.id === citizenId) {
    return {
      success: true,
      verified: true,
      citizen: { ...citizenProfile, verified: true },
      message: "Identity verified (simulated)",
    };
  }
  if (typeof citizenId === "string" && /^CIT-[A-Za-z0-9-]+$/.test(citizenId)) {
    return {
      success: true,
      verified: true,
      citizen: { id: citizenId, verified: true },
      message: "Identity verified (simulated)",
    };
  }
  return { success: false, error: { code: "IDENTITY_NOT_FOUND", message: "Citizen not found (simulated)" } };
}

export async function mockGetRequiredDocuments({ service }) {
  await simLatency(120, 300);
  const docs = documentsMap[service];
  if (!docs) {
    return {
      success: true,
      service,
      documents: ["Identity Proof", "Address Proof"],
      note: "Generic checklist (simulated)",
    };
  }
  return { success: true, service, documents: docs };
}

export async function mockUpdateAddress({ citizenId, newAddress }) {
  await simLatency(250, 500);
  if (!citizenId || !newAddress?.city) {
    return { success: false, error: { code: "INVALID_INPUT", message: "citizenId and newAddress.city required" } };
  }
  const applicationId = genAppId("SAM-ADR");
  addApplication({
    id: applicationId,
    service: "Address Update",
    dept: "Address Services",
    status: "Submitted",
    updated: "Just now",
    createdAt: new Date().toISOString(),
    timeline: ["Request Created", "Documents Verified", "Application Submitted"],
  });
  return {
    success: true,
    service: "address_update",
    applicationId,
    status: "SUBMITTED",
    message: `Address update submitted for ${newAddress.city} (simulated)`,
  };
}

export async function mockApplyIncomeCertificate({ citizenId, documents }) {
  await simLatency(280, 550);
  if (!citizenId) {
    return { success: false, error: { code: "INVALID_INPUT", message: "citizenId required" } };
  }
  // Deterministic demo: never hard-fail; report partial if docs missing
  const required = documentsMap.income_certificate || [];
  const provided = Array.isArray(documents) ? documents : [];
  const partial = provided.length < required.length;
  const applicationId = genAppId("SAM-INC");
  addApplication({
    id: applicationId,
    service: "Income Certificate",
    dept: "Revenue Services",
    status: "Submitted",
    updated: "Just now",
    createdAt: new Date().toISOString(),
    timeline: ["Request Created", "Documents Verified", "Application Submitted"],
  });
  return {
    success: true,
    service: "income_certificate",
    applicationId,
    status: "SUBMITTED",
    partial,
    message: "Income certificate application submitted (simulated)",
  };
}

export async function mockGetSchemeEligibility({ citizenId }) {
  await simLatency(200, 450);
  if (!citizenId) {
    return { success: false, error: { code: "INVALID_INPUT", message: "citizenId required" } };
  }
  const eligible = schemes.filter((s) => s.match);
  return { success: true, eligible, total: eligible.length };
}

export async function mockGetApplicationStatus({ applicationId }) {
  await simLatency(120, 300);
  if (!applicationId) {
    return { success: false, error: { code: "INVALID_INPUT", message: "applicationId required" } };
  }
  const app = getApplicationById(applicationId);
  if (!app) {
    return { success: false, error: { code: "NOT_FOUND", message: `Application ${applicationId} not found (simulated)` } };
  }
  // Deterministic progression derived from id hash — consistent across calls
  let hash = 0;
  for (const c of applicationId) hash = (hash * 31 + c.charCodeAt(0)) % 997;
  const ageMin = app.createdAt ? (Date.now() - new Date(app.createdAt).getTime()) / 60000 : 5;
  let status = app.status;
  // Seeded apps keep meaningful statuses; newly created progress by hash+age
  if (status === "Submitted") {
    if (ageMin > 0.5 && hash % 3 === 0) status = "Under Review";
    if (ageMin > 2 && hash % 3 === 1) status = "Under Review";
  } else if (status === "Under Review" && ageMin > 3 && hash % 4 === 0) {
    status = "Approved";
  }
  return {
    success: true,
    applicationId,
    service: app.service,
    status: status.toUpperCase().replace(/ /g, "_"),
    displayStatus: status,
    updated: app.updated,
    timeline: app.timeline,
  };
}
