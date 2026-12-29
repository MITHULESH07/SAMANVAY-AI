const BASE = (import.meta.env.VITE_API_URL || "").replace(/\/$/, "") + "/api";
const ACCESS_TOKEN_KEY = "samanvay_access_token";
const USER_KEY = "samanvay_user";

// Keep access token in memory + sessionStorage (never localStorage for better security hygiene).
// The refresh token is stored securely in an HttpOnly SameSite=Lax cookie managed by the server.
let memoryAccessToken = "";
let refreshInFlight = null;

export function getCitizenToken() {
  if (memoryAccessToken) return memoryAccessToken;
  try {
    const t = sessionStorage.getItem(ACCESS_TOKEN_KEY) || "";
    if (t) memoryAccessToken = t;
    return t;
  } catch {
    return "";
  }
}

export function getStoredCitizenUser() {
  try {
    const raw = sessionStorage.getItem(USER_KEY);
    return raw ? JSON.parse(raw) : null;
  } catch {
    return null;
  }
}

export function getUserRoles() {
  const user = getStoredCitizenUser();
  if (!user) return [];
  if (Array.isArray(user.roles)) return user.roles.map((r) => String(r).toUpperCase());
  if (user.role) return [String(user.role).toUpperCase()];
  return [];
}

export function hasRole(role) {
  return getUserRoles().includes(String(role).toUpperCase());
}

export function setCitizenSession(accessToken, user) {
  memoryAccessToken = accessToken || "";
  try {
    if (accessToken) sessionStorage.setItem(ACCESS_TOKEN_KEY, accessToken);
    else sessionStorage.removeItem(ACCESS_TOKEN_KEY);
    if (user) sessionStorage.setItem(USER_KEY, JSON.stringify(user));
    else sessionStorage.removeItem(USER_KEY);
  } catch { /* ignore storage restrictions */ }
}

export function clearCitizenSession() {
  setCitizenSession("", null);
  try {
    localStorage.removeItem("samanvay_citizen_profile");
    localStorage.removeItem("samanvay_citizen_snapshot");
    localStorage.removeItem("samanvay_query");
    localStorage.removeItem("samanvay_last_request");
  } catch { /* ignore */ }
}

function authHeaders(extra = {}) {
  const token = getCitizenToken();
  return token ? { ...extra, Authorization: `Bearer ${token}` } : { ...extra };
}

/**
 * Single-flight refresh using the server-managed HttpOnly refresh cookie.
 * Prevents concurrent duplicate refresh requests and infinite loops.
 */
export async function refreshAccessToken() {
  if (refreshInFlight) return refreshInFlight;

  refreshInFlight = (async () => {
    try {
      const r = await fetch(`${BASE}/auth/refresh`, {
        method: "POST",
        credentials: "include",
        headers: { "Content-Type": "application/json", "X-Requested-With": "fetch" },
      });
      if (!r.ok) {
        clearCitizenSession();
        return null;
      }
      const data = await r.json();
      const newToken = data?.accessToken || data?.token || "";
      if (!newToken) {
        clearCitizenSession();
        return null;
      }
      setCitizenSession(newToken, data?.user || getStoredCitizenUser());
      return newToken;
    } catch {
      return null;
    } finally {
      refreshInFlight = null;
    }
  })();

  return refreshInFlight;
}

/**
 * Wrapper around fetch that attaches Bearer JWT, sends cookies, and performs at most ONE
 * silent refresh retry on HTTP 401.
 */
export async function apiFetch(url, options = {}, { skipAuth = false, isRetry = false } = {}) {
  const headers = skipAuth ? { ...(options.headers || {}) } : authHeaders(options.headers || {});
  const res = await fetch(url, { ...options, headers, credentials: "include" });

  if (res.status === 401 && !skipAuth && !isRetry) {
    const renewed = await refreshAccessToken();
    if (renewed) {
      return apiFetch(url, options, { skipAuth: false, isRetry: true });
    }
  }
  return res;
}

async function handle(r) {
  let data = null;
  try {
    data = await r.json();
  } catch {
    throw new Error(`Request failed (HTTP ${r.status})`);
  }
  if (r.status === 401) {
    clearCitizenSession();
    const err = new Error(data?.error?.message || "Your session has expired. Please sign in again.");
    err.status = 401;
    throw err;
  }
  if (r.status === 403) {
    const err = new Error(data?.error?.message || "You do not have permission to perform this action.");
    err.status = 403;
    throw err;
  }
  if (!r.ok) {
    const err = new Error(data?.error?.message || data?.error || `Request failed (HTTP ${r.status})`);
    err.status = r.status;
    err.details = data?.error?.details;
    throw err;
  }
  return data;
}

// ---- Unified Authentication ----
export async function citizenLogin(identifier, password) {
  const r = await fetch(`${BASE}/auth/login`, {
    method: "POST",
    credentials: "include",
    headers: { "Content-Type": "application/json" },
    body: JSON.stringify({ identifier, email: identifier, password }),
  });
  const data = await handle(r);
  const accessToken = data?.accessToken || data?.token;
  if (accessToken) setCitizenSession(accessToken, data.user);
  return data;
}

export async function citizenRegister(payload) {
  const r = await fetch(`${BASE}/auth/register`, {
    method: "POST",
    credentials: "include",
    headers: { "Content-Type": "application/json" },
    body: JSON.stringify(payload),
  });
  const data = await handle(r);
  const accessToken = data?.accessToken || data?.token;
  if (accessToken) setCitizenSession(accessToken, data.user);
  return data;
}

export async function citizenLogout() {
  try {
    await fetch(`${BASE}/auth/logout`, {
      method: "POST",
      credentials: "include",
      headers: authHeaders({ "X-Requested-With": "fetch" }),
    });
  } catch { /* ignore */ }
  clearCitizenSession();
}

export async function citizenLogoutAll() {
  try {
    await apiFetch(`${BASE}/auth/logout-all`, { method: "POST" });
  } catch { /* ignore */ }
  clearCitizenSession();
}

export async function citizenCheckAuth() {
  let token = getCitizenToken();
  if (!token) {
    token = await refreshAccessToken();
    if (!token) return { authenticated: false };
  }
  try {
    const r = await apiFetch(`${BASE}/auth/me`);
    if (!r.ok) {
      clearCitizenSession();
      return { authenticated: false };
    }
    const data = await r.json();
    if (data?.user) setCitizenSession(getCitizenToken(), data.user);
    return { authenticated: true, user: data?.user };
  } catch {
    return { authenticated: false };
  }
}

export function getEventsUrl(requestId) {
  const token = getCitizenToken();
  const baseUrl = `${BASE}/orchestrate/${encodeURIComponent(requestId)}/events`;
  return token ? `${baseUrl}?token=${encodeURIComponent(token)}` : baseUrl;
}

export async function orchestrate(query, citizen = null) {
  let safeCitizen = null;
  if (citizen && typeof citizen === "object") {
    const { citizenId: _cid, id: _id, ...rest } = citizen;
    safeCitizen = rest;
  }
  const body = safeCitizen ? { query, citizen: safeCitizen } : { query };
  const r = await apiFetch(`${BASE}/orchestrate`, {
    method: "POST",
    headers: { "Content-Type": "application/json" },
    body: JSON.stringify(body),
  });
  return handle(r);
}

export async function getPlan(query) {
  const r = await apiFetch(`${BASE}/agents/plan`, {
    method: "POST",
    headers: { "Content-Type": "application/json" },
    body: JSON.stringify({ query }),
  });
  return handle(r);
}

export async function getApplications() {
  return handle(await apiFetch(`${BASE}/applications`));
}

export async function getServices() {
  return handle(await fetch(`${BASE}/services`));
}

export async function getTools() {
  return handle(await fetch(`${BASE}/tools`));
}

export async function getSchemes() {
  return handle(await fetch(`${BASE}/schemes`));
}

export async function checkApplicationStatus(id) {
  return handle(await apiFetch(`${BASE}/gov/application/${encodeURIComponent(id)}`));
}

export async function getApplicationDetail(id) {
  return handle(await apiFetch(`${BASE}/applications/${encodeURIComponent(id)}`));
}

// ---- Module 2: Normalized Citizen Profile, Multi-Service Requests & History ----
export async function getCitizenProfileApi() {
  return handle(await apiFetch(`${BASE}/citizen/profile`));
}

export async function updateCitizenProfileApi(payload) {
  return handle(await apiFetch(`${BASE}/citizen/profile`, {
    method: "PUT",
    headers: { "Content-Type": "application/json" },
    body: JSON.stringify(payload),
  }));
}

export async function getCitizenAddressesApi() {
  return handle(await apiFetch(`${BASE}/citizen/addresses`));
}

export async function createCitizenAddressApi(payload) {
  return handle(await apiFetch(`${BASE}/citizen/addresses`, {
    method: "POST",
    headers: { "Content-Type": "application/json" },
    body: JSON.stringify(payload),
  }));
}

export async function updateCitizenAddressApi(addressId, payload) {
  return handle(await apiFetch(`${BASE}/citizen/addresses/${encodeURIComponent(addressId)}`, {
    method: "PUT",
    headers: { "Content-Type": "application/json" },
    body: JSON.stringify(payload),
  }));
}

export async function deleteCitizenAddressApi(addressId) {
  return handle(await apiFetch(`${BASE}/citizen/addresses/${encodeURIComponent(addressId)}`, {
    method: "DELETE",
  }));
}

export async function respondToApplicationInfo(applicationId, response) {
  return handle(await apiFetch(`${BASE}/applications/${encodeURIComponent(applicationId)}/respond-info`, {
    method: "POST",
    headers: { "Content-Type": "application/json" },
    body: JSON.stringify({ response }),
  }));
}

// ---- Phase 7.1: Citizen Notifications (Polling; future SSE-ready DTOs) ----
export async function getNotifications({ page = 0, size = 10, unreadOnly = false, signal } = {}) {
  const qs = new URLSearchParams({
    page: String(page),
    size: String(size),
    unreadOnly: String(Boolean(unreadOnly)),
  }).toString();
  return handle(await apiFetch(`${BASE}/notifications?${qs}`, { signal }));
}

export async function markNotificationRead(notificationId, signal) {
  return handle(await apiFetch(`${BASE}/notifications/${encodeURIComponent(notificationId)}/read`, {
    method: "POST",
    signal,
  }));
}

// ---- Phase 7.3: AI Workspace to Structured Application Bridge ----
export async function getWorkflowReview(workflowId) {
  return handle(await apiFetch(`${BASE}/workflows/${encodeURIComponent(workflowId)}/review`));
}

export async function updateWorkflowSelection(workflowId, selectedServices) {
  return handle(await apiFetch(`${BASE}/workflows/${encodeURIComponent(workflowId)}/selection`, {
    method: "PUT",
    headers: { "Content-Type": "application/json" },
    body: JSON.stringify({ selectedServices }),
  }));
}

export async function confirmWorkflowPlan(workflowId, payload) {
  return handle(await apiFetch(`${BASE}/workflows/${encodeURIComponent(workflowId)}/confirm`, {
    method: "POST",
    headers: { "Content-Type": "application/json" },
    body: JSON.stringify(payload),
  }));
}

export async function getWorkflowApplications(workflowId) {
  return handle(await apiFetch(`${BASE}/workflows/${encodeURIComponent(workflowId)}/applications`));
}

// ---- Phase 7.2: Secure Document Vault (Citizen) ----
export async function getApplicationDocumentRequirements(applicationId) {
  return handle(await apiFetch(`${BASE}/applications/${encodeURIComponent(applicationId)}/documents/requirements`));
}

export async function getApplicationDocuments(applicationId) {
  return handle(await apiFetch(`${BASE}/applications/${encodeURIComponent(applicationId)}/documents`));
}

export async function uploadApplicationDocument(applicationId, file, requirementCode, documentType = "") {
  const form = new FormData();
  form.append("file", file);
  if (requirementCode) form.append("requirementCode", requirementCode);
  if (documentType) form.append("documentType", documentType);
  return handle(await apiFetch(`${BASE}/applications/${encodeURIComponent(applicationId)}/documents`, {
    method: "POST",
    body: form,
  }));
}

export async function replaceApplicationDocument(documentId, applicationId, file) {
  const form = new FormData();
  form.append("file", file);
  if (applicationId) form.append("applicationId", applicationId);
  return handle(await apiFetch(`${BASE}/documents/${encodeURIComponent(documentId)}/replace`, {
    method: "POST",
    body: form,
  }));
}

export async function deleteApplicationDocument(documentId, applicationId) {
  const qs = applicationId ? `?applicationId=${encodeURIComponent(applicationId)}` : "";
  return handle(await apiFetch(`${BASE}/documents/${encodeURIComponent(documentId)}${qs}`, {
    method: "DELETE",
  }));
}

export async function fetchCitizenDocumentBlob(documentId, download = false) {
  const r = await apiFetch(`${BASE}/documents/${encodeURIComponent(documentId)}/content?download=${download ? "true" : "false"}`);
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

export async function createServiceRequest(payload) {
  return handle(await apiFetch(`${BASE}/requests`, {
    method: "POST",
    headers: { "Content-Type": "application/json" },
    body: JSON.stringify(payload),
  }));
}

export async function getServiceRequests() {
  return handle(await apiFetch(`${BASE}/requests`));
}

export async function getServiceRequest(requestId) {
  return handle(await apiFetch(`${BASE}/requests/${encodeURIComponent(requestId)}`));
}

export async function getApplicationHistory(applicationId) {
  return handle(await apiFetch(`${BASE}/applications/${encodeURIComponent(applicationId)}/history`));
}

export async function getDocumentMetadataList() {
  return handle(await apiFetch(`${BASE}/documents`));
}

export async function getRequestConsents(requestId) {
  return handle(await apiFetch(`${BASE}/requests/${encodeURIComponent(requestId)}/consents`));
}

export async function grantRequestConsent(requestId, payload) {
  return handle(await apiFetch(`${BASE}/requests/${encodeURIComponent(requestId)}/consents`, {
    method: "POST",
    headers: { "Content-Type": "application/json" },
    body: JSON.stringify(payload),
  }));
}

// ---- Human-in-the-loop approval ----
export async function getOrchestrationRequest(requestId) {
  return handle(await apiFetch(`${BASE}/orchestrate/${encodeURIComponent(requestId)}`));
}

export async function approveApplication(requestId) {
  return handle(await apiFetch(`${BASE}/orchestrate/${encodeURIComponent(requestId)}/approve`, {
    method: "POST",
    headers: { "Content-Type": "application/json" },
  }));
}

export async function rejectApplication(requestId) {
  return handle(await apiFetch(`${BASE}/orchestrate/${encodeURIComponent(requestId)}/reject`, {
    method: "POST",
    headers: { "Content-Type": "application/json" },
  }));
}

export async function getMcpServers() {
  return handle(await apiFetch(`${BASE}/mcp/servers`));
}

// ---- User Profiles & Working States (DB-backed, ownership enforced server-side) ----
export async function getUserProfiles() {
  return handle(await apiFetch(`${BASE}/profiles`));
}

export async function getUserProfile(id) {
  return handle(await apiFetch(`${BASE}/profiles/${encodeURIComponent(id)}`));
}

export async function saveUserProfile(profile) {
  return handle(await apiFetch(`${BASE}/profiles`, {
    method: "POST",
    headers: { "Content-Type": "application/json" },
    body: JSON.stringify(profile),
  }));
}

export async function getUserStates(id) {
  return handle(await apiFetch(`${BASE}/profiles/${encodeURIComponent(id)}/states`));
}

export async function verifyDocument(formData) {
  return handle(await apiFetch(`${BASE}/documents/verify`, {
    method: "POST",
    body: formData,
  }));
}

export async function getDocumentTemplates() {
  return handle(await fetch(`${BASE}/documents/templates`));
}

// ---- RAG PDF Knowledge Pipeline ----
export async function uploadRagPdf(formData) {
  return handle(await apiFetch(`${BASE}/rag/documents/upload`, {
    method: "POST",
    body: formData,
  }));
}

export async function getRagDocuments() {
  return handle(await fetch(`${BASE}/rag/documents`));
}

export async function deleteRagDocument(id) {
  return handle(await apiFetch(`${BASE}/rag/documents/${encodeURIComponent(id)}`, {
    method: "DELETE",
  }));
}

export function getRagDocumentFileUrl(id) {
  return `${BASE}/rag/documents/${encodeURIComponent(id)}/file`;
}

export async function searchRagKnowledge(query, limit = 4) {
  const r = await fetch(`${BASE}/rag/search`, {
    method: "POST",
    headers: { "Content-Type": "application/json" },
    body: JSON.stringify({ query, options: { limit } }),
  });
  return handle(r);
}

// ---- Local Open-Source Voice ----
export async function transcribeVoice(audioBlob, filename = "recording.webm") {
  const formData = new FormData();
  formData.append("audio", audioBlob, filename);
  return handle(await apiFetch(`${BASE}/voice/transcribe`, {
    method: "POST",
    body: formData,
  }));
}

export async function synthesizeSpeech(text, rate = 175) {
  const r = await apiFetch(`${BASE}/voice/speak`, {
    method: "POST",
    headers: { "Content-Type": "application/json" },
    body: JSON.stringify({ text, rate }),
  });
  if (!r.ok) {
    let msg = `Speech synthesis failed (HTTP ${r.status})`;
    try {
      const data = await r.json();
      msg = data?.error?.message || data?.error || msg;
    } catch { /* ignore */ }
    throw new Error(msg);
  }
  return r.blob();
}
