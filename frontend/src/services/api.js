const BASE = (import.meta.env.VITE_API_URL || "").replace(/\/$/, "") + "/api";

async function handle(r) {
  let data = null;
  try { data = await r.json(); } catch { throw new Error(`Request failed (HTTP ${r.status})`); }
  if (!r.ok) throw new Error(data?.error?.message || data?.error || `Request failed (HTTP ${r.status})`);
  return data;
}

export function getEventsUrl(requestId) {
  return `${BASE}/orchestrate/${encodeURIComponent(requestId)}/events`;
}

export async function orchestrate(query, citizen = null){
  const body = citizen ? { query, citizen } : { query };
  const r=await fetch(`${BASE}/orchestrate`,{method:"POST",headers:{"Content-Type":"application/json"},body:JSON.stringify(body)});
  return handle(r);
}

export async function getPlan(query){
  const r=await fetch(`${BASE}/agents/plan`,{method:"POST",headers:{"Content-Type":"application/json"},body:JSON.stringify({query})});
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
  const r = await fetch(`${BASE}/orchestrate/${encodeURIComponent(requestId)}`);
  return handle(r);
}
export async function approveApplication(requestId){
  const r = await fetch(`${BASE}/orchestrate/${encodeURIComponent(requestId)}/approve`, { method: "POST", headers: { "Content-Type": "application/json" } });
  return handle(r);
}

// ---- Admin observability (same backend, read-only) ----
export async function getAdminRequests(){ return handle(await fetch(`${BASE}/admin/requests`)); }
export async function getAdminRequest(id){ return handle(await fetch(`${BASE}/admin/requests/${encodeURIComponent(id)}`)); }
export async function getAdminAgents(){ return handle(await fetch(`${BASE}/admin/agents`)); }
export async function getAdminTools(){ return handle(await fetch(`${BASE}/admin/tools`)); }
export async function getAdminDashboard(){ return handle(await fetch(`${BASE}/admin/dashboard`)); }
export async function getAdminHealth(){ return handle(await fetch(`${BASE}/admin/health`)); }
export async function getAdminPlanner(){ return handle(await fetch(`${BASE}/admin/planner`)); }
export async function getAdminRag(){ return handle(await fetch(`${BASE}/admin/rag`)); }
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


