import { apiFetch, clearCitizenSession, getCitizenToken, setCitizenSession } from "./api";

const API_ROOT = (import.meta.env.VITE_API_URL || "").replace(/\/$/, "") + "/api";
const ADMIN_BASE = (import.meta.env.VITE_ADMIN_API_URL || import.meta.env.VITE_API_URL || "").replace(/\/$/, "") + "/api/admin";

export function getAdminToken() {
  return getCitizenToken();
}

export function setAdminToken(token, user = null) {
  setCitizenSession(token, user);
}

export function clearAdminToken() {
  clearCitizenSession();
}

async function adminFetch(path, options = {}, base = ADMIN_BASE) {
  const r = await apiFetch(`${base}${path}`, options);
  let data = null;
  try {
    data = await r.json();
  } catch {
    throw new Error(`Admin request failed (HTTP ${r.status})`);
  }
  if (r.status === 401) {
    clearAdminToken();
    const err = new Error(data?.error?.message || "Admin authentication required");
    err.status = 401;
    throw err;
  }
  if (r.status === 403) {
    const err = new Error(data?.error?.message || "Insufficient privileges for this admin resource");
    err.status = 403;
    throw err;
  }
  if (!r.ok) {
    throw new Error(data?.error?.message || data?.error || `Admin request failed (HTTP ${r.status})`);
  }
  return data;
}

// ---- Unified Admin/Operator Authentication ----
export async function adminLogin(password, identifier) {
  const r = await fetch(`${ADMIN_BASE}/auth/login`, {
    method: "POST",
    credentials: "include",
    headers: { "Content-Type": "application/json" },
    body: JSON.stringify({ email: identifier, username: identifier, password }),
  });
  const data = await r.json();
  if (!r.ok) {
    const err = new Error(data?.error?.message || "Invalid credentials");
    err.status = r.status;
    throw err;
  }
  const token = data?.accessToken || data?.token;
  if (token) setAdminToken(token, data?.user || null);
  return data;
}

export async function adminLogout() {
  try {
    await fetch(`${API_ROOT}/auth/logout`, {
      method: "POST",
      credentials: "include",
    });
  } catch { /* ignore */ }
  clearAdminToken();
}

export async function adminCheckAuth() {
  try {
    const data = await adminFetch("/auth/me");
    return {
      authenticated: true,
      roles: data?.roles || [],
      role: data?.role || "",
      email: data?.email || "",
      username: data?.username || "",
    };
  } catch (err) {
    return { authenticated: false, status: err.status || 401 };
  }
}

// ---- Protected Admin Observability API ----
export async function getAdminRequests() { return adminFetch("/requests"); }
export async function getAdminRequest(id) { return adminFetch(`/requests/${encodeURIComponent(id)}`); }
export async function getAdminAgents() { return adminFetch("/agents"); }
export async function getAdminTools() { return adminFetch("/tools"); }
export async function getAdminDashboard() { return adminFetch("/dashboard"); }
export async function getAdminHealth() { return adminFetch("/health"); }
export async function getAdminPlanner() { return adminFetch("/planner"); }
export async function getAdminRag() { return adminFetch("/rag"); }
export async function getAdminProfiles() { return adminFetch("/profiles"); }
export async function getAdminStates() { return adminFetch("/states"); }
export async function getAdminDbStats() { return adminFetch("/db-stats"); }

// ---- Admin User, Role & Audit Management (orchestrator-service /api/auth/admin/**) ----
export async function getAdminUsers() { return adminFetch("/auth/admin/users", {}, API_ROOT); }
export async function updateAdminUserRoles(userId, roles) {
  return adminFetch(`/auth/admin/users/${encodeURIComponent(userId)}/roles`, {
    method: "PUT",
    headers: { "Content-Type": "application/json" },
    body: JSON.stringify({ roles }),
  }, API_ROOT);
}
export async function updateAdminUserStatus(userId, status) {
  return adminFetch(`/auth/admin/users/${encodeURIComponent(userId)}/status`, {
    method: "PUT",
    headers: { "Content-Type": "application/json" },
    body: JSON.stringify({ status }),
  }, API_ROOT);
}
export async function getAdminAuditLogs(limit = 100) {
  return adminFetch(`/auth/admin/audit-logs?limit=${encodeURIComponent(limit)}`, {}, API_ROOT);
}

// ---- Admin Operator Service Assignments (orchestrator-service /api/admin/**) ----
export async function getAdminOperators() {
  return adminFetch("/admin/operators", {}, API_ROOT);
}
export async function getAdminAssignments(params = {}) {
  const qs = new URLSearchParams(params).toString();
  return adminFetch(`/admin/assignments${qs ? `?${qs}` : ""}`, {}, API_ROOT);
}
export async function createAdminAssignment(payload) {
  return adminFetch("/admin/assignments", {
    method: "POST",
    headers: { "Content-Type": "application/json" },
    body: JSON.stringify(payload),
  }, API_ROOT);
}
export async function updateAdminAssignment(assignmentId, payload) {
  return adminFetch(`/admin/assignments/${encodeURIComponent(assignmentId)}`, {
    method: "PUT",
    headers: { "Content-Type": "application/json" },
    body: JSON.stringify(payload),
  }, API_ROOT);
}
export async function deactivateAdminAssignment(assignmentId) {
  return adminFetch(`/admin/assignments/${encodeURIComponent(assignmentId)}`, {
    method: "DELETE",
  }, API_ROOT);
}

// ---- Service-Specific Operator Queue & Manual Verification ----
export async function getOperatorServices() {
  return adminFetch("/operator/services", {}, API_ROOT);
}
export async function getOperatorApplications(params = {}) {
  const clean = Object.fromEntries(Object.entries(params).filter(([, v]) => v != null && String(v).trim() !== ""));
  const qs = new URLSearchParams(clean).toString();
  return adminFetch(`/operator/applications${qs ? `?${qs}` : ""}`, {}, API_ROOT);
}
export async function getOperatorApplicationDetail(applicationId) {
  return adminFetch(`/operator/applications/${encodeURIComponent(applicationId)}`, {}, API_ROOT);
}
export async function operatorPrepareApplication(applicationId, payload = {}) {
  return adminFetch(`/operator/applications/${encodeURIComponent(applicationId)}/prepare`, {
    method: "POST",
    headers: { "Content-Type": "application/json" },
    body: JSON.stringify(payload),
  }, API_ROOT);
}
export async function operatorRecordSubmission(applicationId, payload = {}) {
  return adminFetch(`/operator/applications/${encodeURIComponent(applicationId)}/record-submission`, {
    method: "POST",
    headers: { "Content-Type": "application/json" },
    body: JSON.stringify(payload),
  }, API_ROOT);
}
export async function adminReassignApplication(applicationId, payload = {}) {
  return adminFetch(`/admin/applications/${encodeURIComponent(applicationId)}/reassign`, {
    method: "POST",
    headers: { "Content-Type": "application/json" },
    body: JSON.stringify(payload),
  }, API_ROOT);
}
export async function operatorStartVerification(applicationId, payload = {}) {
  return adminFetch(`/operator/applications/${encodeURIComponent(applicationId)}/start-verification`, {
    method: "POST",
    headers: { "Content-Type": "application/json" },
    body: JSON.stringify(payload),
  }, API_ROOT);
}
export async function operatorRequestInfo(applicationId, payload = {}) {
  return adminFetch(`/operator/applications/${encodeURIComponent(applicationId)}/request-info`, {
    method: "POST",
    headers: { "Content-Type": "application/json" },
    body: JSON.stringify(payload),
  }, API_ROOT);
}
export async function operatorApproveApplication(applicationId, payload = {}) {
  return adminFetch(`/operator/applications/${encodeURIComponent(applicationId)}/approve`, {
    method: "POST",
    headers: { "Content-Type": "application/json" },
    body: JSON.stringify(payload),
  }, API_ROOT);
}
export async function operatorRejectApplication(applicationId, payload = {}) {
  return adminFetch(`/operator/applications/${encodeURIComponent(applicationId)}/reject`, {
    method: "POST",
    headers: { "Content-Type": "application/json" },
    body: JSON.stringify(payload),
  }, API_ROOT);
}

// ---- Phase 7.2: Secure Document Vault (Operator) ----
export async function getOperatorApplicationDocuments(applicationId) {
  return adminFetch(`/operator/applications/${encodeURIComponent(applicationId)}/documents`, {}, API_ROOT);
}

export async function operatorVerifyDocument(documentId, payload = {}) {
  return adminFetch(`/operator/documents/${encodeURIComponent(documentId)}/verify`, {
    method: "POST",
    headers: { "Content-Type": "application/json" },
    body: JSON.stringify(payload),
  }, API_ROOT);
}

export async function operatorRejectDocument(documentId, payload = {}) {
  return adminFetch(`/operator/documents/${encodeURIComponent(documentId)}/reject`, {
    method: "POST",
    headers: { "Content-Type": "application/json" },
    body: JSON.stringify(payload),
  }, API_ROOT);
}

export async function fetchOperatorDocumentBlob(documentId, applicationId, download = false) {
  const qs = new URLSearchParams({
    applicationId: applicationId || "",
    download: download ? "true" : "false",
  }).toString();
  const r = await apiFetch(`${API_ROOT}/operator/documents/${encodeURIComponent(documentId)}/content?${qs}`);
  if (!r.ok) {
    let msg = `Unable to fetch document (HTTP ${r.status})`;
    try {
      const data = await r.json();
      msg = data?.error?.message || msg;
    } catch { /* ignore */ }
    throw new Error(msg);
  }
  return r.blob();
}

// ---- Phase 7.4: Admin Reassignment & SLA Analytics ----
export async function getEligibleOperators(applicationId) {
  return adminFetch(`/admin/applications/${encodeURIComponent(applicationId)}/eligible-operators`, {}, API_ROOT);
}

export async function getReassignmentHistory(applicationId) {
  return adminFetch(`/admin/applications/${encodeURIComponent(applicationId)}/reassignment-history`, {}, API_ROOT);
}

export async function getAdminSlaAnalytics(params = {}) {
  const clean = Object.fromEntries(Object.entries(params).filter(([, v]) => v != null && String(v).trim() !== ""));
  const qs = new URLSearchParams(clean).toString();
  return adminFetch(`/admin/analytics/sla${qs ? `?${qs}` : ""}`, {}, API_ROOT);
}

export async function getAdminSlaPolicies() {
  return adminFetch("/admin/sla/policies", {}, API_ROOT);
}

export async function upsertAdminSlaPolicy(payload) {
  return adminFetch("/admin/sla/policies", {
    method: "PUT",
    headers: { "Content-Type": "application/json" },
    body: JSON.stringify(payload),
  }, API_ROOT);
}
