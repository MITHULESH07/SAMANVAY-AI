const BASE = (import.meta.env.VITE_API_URL || "").replace(/\/$/, "") + "/api";
const CITIZEN_TOKEN_KEY = "samanvay_citizen_token";
const CITIZEN_USER_KEY = "samanvay_citizen_user";

export function getCitizenToken() {
  try { return localStorage.getItem(CITIZEN_TOKEN_KEY) || ""; } catch { return ""; }
}

export function getStoredCitizenUser() {
  try {
    const raw = localStorage.getItem(CITIZEN_USER_KEY);
    return raw ? JSON.parse(raw) : null;
  } catch { return null; }
}

export function setCitizenSession(token, user) {
  try {
    if (token) localStorage.setItem(CITIZEN_TOKEN_KEY, token);
    else localStorage.removeItem(CITIZEN_TOKEN_KEY);
    if (user) localStorage.setItem(CITIZEN_USER_KEY, JSON.stringify(user));
    else localStorage.removeItem(CITIZEN_USER_KEY);
  } catch { /* ignore */ }
}

export function clearCitizenSession() {
  setCitizenSession("", null);
}

function authHeaders(extra = {}) {
  const token = getCitizenToken();
  return token ? { ...extra, Authorization: `Bearer ${token}` } : { ...extra };
}

async function handle(r) {
  let data = null;
  try { data = await r.json(); } catch { throw new Error(`Request failed (HTTP ${r.status})`); }
  if (r.status === 401) {
    clearCitizenSession();
    const err = new Error(data?.error?.message || "Please sign in to continue.");
    err.status = 401;
    throw err;
  }
  if (!r.ok) throw new Error(data?.error?.message || data?.error || `Request failed (HTTP ${r.status})`);
  return data;
}

// ---- Citizen JWT Authentication ----
export async function citizenLogin(email, password) {
  const r = await fetch(`${BASE}/auth/login`, {
    method: "POST",
    headers: { "Content-Type": "application/json" },
    body: JSON.stringify({ email, password }),
  });
  const data = await handle(r);
  if (data?.token) setCitizenSession(data.token, data.user);
  return data;
}

export async function citizenRegister(payload) {
  const r = await fetch(`${BASE}/auth/register`, {
    method: "POST",
    headers: { "Content-Type": "application/json" },
    body: JSON.stringify(payload),
  });
  const data = await handle(r);
  if (data?.token) setCitizenSession(data.token, data.user);
  return data;
}

export async function citizenLogout() {
  try {
    await fetch(`${BASE}/auth/logout`, { method: "POST", headers: authHeaders() });
  } catch { /* ignore */ }
  clearCitizenSession();
}

export async function citizenCheckAuth() {
  const token = getCitizenToken();
  if (!token) return { authenticated: false };
  try {
    const r = await fetch(`${BASE}/auth/me`, { headers: authHeaders() });
    if (!r.ok) {
      clearCitizenSession();
      return { authenticated: false };
    }
    const data = await r.json();
    if (data?.user) setCitizenSession(token, data.user);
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

export async function orchestrate(query, citizen = null){
  const body = citizen ? { query, citizen } : { query };
  const r = await fetch(`${BASE}/orchestrate`, { method: "POST", headers: authHeaders({ "Content-Type": "application/json" }), body: JSON.stringify(body) });
  return handle(r);
}

export async function getPlan(query){
  const r = await fetch(`${BASE}/agents/plan`, { method: "POST", headers: authHeaders({ "Content-Type": "application/json" }), body: JSON.stringify({ query }) });
  return handle(r);
}
export async function getApplications(){ return handle(await fetch(`${BASE}/applications`)); }
export async function getServices(){ return handle(await fetch(`${BASE}/services`)); }
export async function getTools(){ return handle(await fetch(`${BASE}/tools`)); }
export async function getSchemes(){ return handle(await fetch(`${BASE}/schemes`)); }
export async function checkApplicationStatus(id){ return handle(await fetch(`${BASE}/gov/application/${encodeURIComponent(id)}`)); }
export async function getApplicationDetail(id){ return handle(await fetch(`${BASE}/applications/${encodeURIComponent(id)}`)); }

// ---- Human-in-the-loop approval (SIH demo) ----
export async function getOrchestrationRequest(requestId){
  const r = await fetch(`${BASE}/orchestrate/${encodeURIComponent(requestId)}`, { headers: authHeaders() });
  return handle(r);
}
export async function approveApplication(requestId){
  const r = await fetch(`${BASE}/orchestrate/${encodeURIComponent(requestId)}/approve`, { method: "POST", headers: authHeaders({ "Content-Type": "application/json" }) });
  return handle(r);
}
export async function rejectApplication(requestId){
  const r = await fetch(`${BASE}/orchestrate/${encodeURIComponent(requestId)}/reject`, { method: "POST", headers: authHeaders({ "Content-Type": "application/json" }) });
  return handle(r);
}
export async function getMcpServers(){
  return handle(await fetch(`${BASE}/mcp/servers`, { headers: authHeaders() }));
}

// ---- User Profiles & Working States (DB-backed) ----
export async function getUserProfiles(){ return handle(await fetch(`${BASE}/profiles`, { headers: authHeaders() })); }
export async function getUserProfile(id){ return handle(await fetch(`${BASE}/profiles/${encodeURIComponent(id)}`, { headers: authHeaders() })); }
export async function saveUserProfile(profile){
  const r = await fetch(`${BASE}/profiles`, { method: "POST", headers: authHeaders({ "Content-Type": "application/json" }), body: JSON.stringify(profile) });
  return handle(r);
}
export async function getUserStates(id){ return handle(await fetch(`${BASE}/profiles/${encodeURIComponent(id)}/states`, { headers: authHeaders() })); }
export async function verifyDocument(formData) {
  const r = await fetch(`${BASE}/documents/verify`, {
    method: "POST",
    body: formData, // multipart/form-data boundary automatically set by browser
  });
  return handle(r);
}

export async function getDocumentTemplates() {
  return handle(await fetch(`${BASE}/documents/templates`));
}

// ---- RAG PDF Knowledge Pipeline ----
export async function uploadRagPdf(formData) {
  const r = await fetch(`${BASE}/rag/documents/upload`, {
    method: "POST",
    body: formData,
  });
  return handle(r);
}

export async function getRagDocuments() {
  return handle(await fetch(`${BASE}/rag/documents`));
}

export async function deleteRagDocument(id) {
  const r = await fetch(`${BASE}/rag/documents/${encodeURIComponent(id)}`, {
    method: "DELETE",
  });
  return handle(r);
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

// ---- Local Open-Source Voice (Whisper STT + Offline TTS) ----
export async function transcribeVoice(audioBlob, filename = "recording.webm") {
  const formData = new FormData();
  formData.append("audio", audioBlob, filename);
  const r = await fetch(`${BASE}/voice/transcribe`, {
    method: "POST",
    body: formData,
  });
  return handle(r);
}

export async function synthesizeSpeech(text, rate = 175) {
  const r = await fetch(`${BASE}/voice/speak`, {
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


