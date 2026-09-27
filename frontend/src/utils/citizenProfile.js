// Demo-only citizen profile helpers. No auth, no real credentials.
// Stored in browser localStorage under `samanvay_citizen_profile`.

export const PROFILE_KEY = "samanvay_citizen_profile";

export const DEMO_PROFILE = {
  name: "Mithulesh S",
  dob: "2006-08-15",
  gender: "Male",
  mobile: "9876543210",
  email: "demo@samanvay.ai",
  address: "Indiranagar",
  city: "Chennai",
  state: "Tamil Nadu",
  pinCode: "600001",
  citizenId: "CIT-2026-001",
};

export function getCitizenProfile(){
  try {
    const raw = localStorage.getItem(PROFILE_KEY);
    if (!raw) return null;
    const p = JSON.parse(raw);
    if (!p || typeof p !== "object" || !p.name || !p.citizenId) return null;
    return p;
  } catch { return null; }
}

export function saveCitizenProfile(profile){
  localStorage.setItem(PROFILE_KEY, JSON.stringify(profile));
}

export function clearCitizenProfile(){
  try { localStorage.removeItem(PROFILE_KEY); } catch { /* noop */ }
}

export function firstNameOf(profile){
  const n = (profile?.name || "").trim().split(/\s+/)[0];
  return n || "Citizen";
}

// Payload sent alongside the existing { query } body. Backend ignores it
// when absent, so requests without a profile keep working.
export function toCitizenPayload(p){
  if (!p) return null;
  return {
    citizenId: p.citizenId || "",
    name: p.name || "",
    dateOfBirth: p.dob || "",
    gender: p.gender || "",
    mobile: p.mobile || "",
    email: p.email || "",
    address: p.address || "",
    city: p.city || "",
    state: p.state || "",
    pinCode: p.pinCode || "",
  };
}

export function formatDobForDisplay(iso){
  if (!iso) return "";
  const m = /^(\d{4})-(\d{2})-(\d{2})$/.exec(iso);
  if (m) return `${m[3]}/${m[2]}/${m[1]}`;
  return iso;
}
