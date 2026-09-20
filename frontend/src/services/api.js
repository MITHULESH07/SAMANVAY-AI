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

export async function orchestrate(query){
  const r=await fetch(`${BASE}/orchestrate`,{method:"POST",headers:{"Content-Type":"application/json"},body:JSON.stringify({query})});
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

// ---- Admin observability (same backend, read-only) ----
export async function getAdminRequests(){ return handle(await fetch(`${BASE}/admin/requests`)); }
export async function getAdminRequest(id){ return handle(await fetch(`${BASE}/admin/requests/${encodeURIComponent(id)}`)); }
export async function getAdminAgents(){ return handle(await fetch(`${BASE}/admin/agents`)); }
export async function getAdminTools(){ return handle(await fetch(`${BASE}/admin/tools`)); }
export async function getAdminDashboard(){ return handle(await fetch(`${BASE}/admin/dashboard`)); }
export async function getAdminHealth(){ return handle(await fetch(`${BASE}/admin/health`)); }
export async function getAdminPlanner(){ return handle(await fetch(`${BASE}/admin/planner`)); }

