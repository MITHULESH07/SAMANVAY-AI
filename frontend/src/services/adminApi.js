const ADMIN_BASE = (import.meta.env.VITE_ADMIN_API_URL || import.meta.env.VITE_API_URL || "").replace(/\/$/, "") + "/api/admin";
const TOKEN_KEY = "samanvay_admin_token";

export function getAdminToken() {
  try {
    return sessionStorage.getItem(TOKEN_KEY) || "";
  } catch {
    return "";
  }
}

export function setAdminToken(token) {
  try {
    if (token) sessionStorage.setItem(TOKEN_KEY, token);
    else sessionStorage.removeItem(TOKEN_KEY);
  } catch { /* ignore */ }
}

export function clearAdminToken() {
  setAdminToken("");
}

async function adminFetch(path, options = {}) {
  const token = getAdminToken();
  const headers = { ...(options.headers || {}) };
  if (token) headers.Authorization = `Bearer ${token}`;

  const r = await fetch(`${ADMIN_BASE}${path}`, { ...options, headers });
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
  if (!r.ok) {
    throw new Error(data?.error?.message || data?.error || `Admin request failed (HTTP ${r.status})`);
  }
  return data;
}

// ---- Admin Authentication ----
export async function adminLogin(password, username = "admin") {
  const data = await adminFetch("/auth/login", {
    method: "POST",
    headers: { "Content-Type": "application/json" },
    body: JSON.stringify({ username, password }),
  });
  if (data?.token) setAdminToken(data.token);
  return data;
}

export async function adminLogout() {
  try {
    await adminFetch("/auth/logout", { method: "POST" });
  } catch { /* ignore */ }
  clearAdminToken();
}

export async function adminCheckAuth() {
  const token = getAdminToken();
  if (!token) return { authenticated: false };
  try {
    return await adminFetch("/auth/me");
  } catch {
    return { authenticated: false };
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
