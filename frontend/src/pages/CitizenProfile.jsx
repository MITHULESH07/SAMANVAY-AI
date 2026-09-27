import { useState } from "react"
import { useNavigate } from "react-router-dom"
import { DEMO_PROFILE, saveCitizenProfile, formatDobForDisplay } from "../utils/citizenProfile"

// Reused for onboarding (mode="create") and My Profile (mode="edit").
export default function CitizenProfile({ mode = "create", initial = null, onSaved = null }){
  const nav = useNavigate();
  const [form, setForm] = useState(() => ({ ...DEMO_PROFILE, ...(initial || {}), citizenId: (initial?.citizenId) || DEMO_PROFILE.citizenId }));
  const [touched, setTouched] = useState(false);
  const [saved, setSaved] = useState(false);
  const [errors, setErrors] = useState({});

  const set = (k) => (e) => setForm((f) => ({ ...f, [k]: e.target.value }));

  const validate = () => {
    const e = {};
    if (!form.name.trim()) e.name = "Full name is required.";
    if (!form.dob) e.dob = "Date of birth is required.";
    if (!form.gender) e.gender = "Gender is required.";
    if (!/^[0-9+\-\s]{8,15}$/.test(form.mobile.trim())) e.mobile = "Enter a valid demo mobile number.";
    if (form.email && !/^[^\s@]+@[^\s@]+\.[^\s@]+$/.test(form.email.trim())) e.email = "Enter a valid email.";
    if (!form.address.trim()) e.address = "Address is required.";
    if (!form.city.trim()) e.city = "City is required.";
    if (!form.state.trim()) e.state = "State is required.";
    if (!/^[0-9]{6}$/.test(form.pinCode.trim())) e.pinCode = "PIN code must be 6 digits.";
    if (!form.citizenId.trim()) e.citizenId = "Demo Citizen ID is required.";
    return e;
  };

  const submit = () => {
    const e = validate();
    setErrors(e);
    setTouched(true);
    if (Object.keys(e).length > 0) return;
    const profile = {
      name: form.name.trim(),
      dob: form.dob,
      gender: form.gender,
      mobile: form.mobile.trim(),
      email: form.email.trim(),
      address: form.address.trim(),
      city: form.city.trim(),
      state: form.state.trim(),
      pinCode: form.pinCode.trim(),
      citizenId: form.citizenId.trim(),
    };
    saveCitizenProfile(profile);
    setSaved(true);
    if (onSaved) onSaved(profile);
    if (mode === "create") {
      nav("/citizen", { replace: true });
      window.location.reload();
    }
  };

  const fillDemo = () => {
    setForm({ ...DEMO_PROFILE });
    setErrors({});
  };

  const inputCls = "w-full border dark:border-night-border dark:bg-night-elevated dark:text-white rounded-xl p-2.5 text-sm focus:ring-2 focus:ring-blue-500 outline-none transition";
  const errCls = "text-xs text-red-600 dark:text-red-400 mt-1";

  const field = (label, node, err) => (
    <div>
      <label className="block text-xs font-semibold text-slate-600 dark:text-slate-300 mb-1">{label}</label>
      {node}
      {touched && err && <div className={errCls}>{err}</div>}
    </div>
  );

  return (
    <div className="max-w-2xl mx-auto px-6 py-10">
      <div className="text-center max-w-xl mx-auto">
        <div className="inline-block text-[11px] font-semibold tracking-[0.2em] text-blue-700 dark:text-blue-300 bg-blue-50 dark:bg-blue-950/40 border border-blue-200 dark:border-blue-800 px-3 py-1 rounded-full">DEMO PROFILE • SYNTHETIC DATA ONLY</div>
        <h1 className="mt-4 text-3xl font-extrabold tracking-tight text-[#0f2140] dark:text-white">{mode === "create" ? "Welcome to Samanvay AI" : "My Profile"}</h1>
        <p className="mt-2 text-sm text-slate-600 dark:text-slate-300">
          {mode === "create"
            ? "Create your citizen profile once. Samanvay can then reuse your details when applying for services."
            : "View or edit your saved demo details. Changes apply to future requests."}
        </p>
      </div>

      <div className="mt-6 bg-white dark:bg-night-surface border dark:border-night-border rounded-2xl p-6 shadow-md space-y-4">
        <div className="grid sm:grid-cols-2 gap-4">
          <div className="sm:col-span-2">{field("Full Name", <input value={form.name} onChange={set("name")} className={inputCls} placeholder="Mithulesh S" />, errors.name)}</div>
          <div>{field("Date of Birth", <input type="date" value={form.dob} onChange={set("dob")} className={inputCls} />, errors.dob)}</div>
          <div>{field("Gender", (
            <select value={form.gender} onChange={set("gender")} className={inputCls}>
              <option value="">Select</option>
              <option>Male</option>
              <option>Female</option>
              <option>Other</option>
            </select>
          ), errors.gender)}</div>
          <div>{field("Mobile Number", <input value={form.mobile} onChange={set("mobile")} className={inputCls} inputMode="tel" placeholder="9876543210" />, errors.mobile)}</div>
          <div>{field("Email", <input type="email" value={form.email} onChange={set("email")} className={inputCls} placeholder="demo@samanvay.ai" />, errors.email)}</div>
          <div className="sm:col-span-2">{field("Address", <input value={form.address} onChange={set("address")} className={inputCls} placeholder="Street / Area" />, errors.address)}</div>
          <div>{field("City", <input value={form.city} onChange={set("city")} className={inputCls} placeholder="Chennai" />, errors.city)}</div>
          <div>{field("State", <input value={form.state} onChange={set("state")} className={inputCls} placeholder="Tamil Nadu" />, errors.state)}</div>
          <div>{field("PIN Code", <input value={form.pinCode} onChange={set("pinCode")} className={inputCls} inputMode="numeric" placeholder="600001" />, errors.pinCode)}</div>
          <div>{field("Demo Citizen ID", <input value={form.citizenId} onChange={set("citizenId")} className={inputCls} placeholder="CIT-2026-001" />, errors.citizenId)}</div>
        </div>

        {mode === "create" && (
          <div className="text-xs text-slate-500 dark:text-slate-400 bg-slate-50 dark:bg-night-elevated border dark:border-night-border rounded-xl p-3">
            Demo profile for testing — Name: Mithulesh S · DOB: {formatDobForDisplay(DEMO_PROFILE.dob)} · Citizen ID: {DEMO_PROFILE.citizenId}. Do not enter a real Aadhaar number.
          </div>
        )}

        {saved && mode === "edit" && (
          <div className="text-sm text-emerald-700 dark:text-emerald-300 bg-emerald-50 dark:bg-emerald-900/30 border border-emerald-200 dark:border-emerald-800 rounded-xl p-3">Profile updated successfully.</div>
        )}

        <div className="flex flex-wrap gap-2 pt-1">
          <button onClick={submit} className="flex-1 min-w-[200px] bg-[#0f2140] dark:bg-night-primary text-white py-3 rounded-xl text-sm font-semibold hover:bg-[#1a3a5c] active:scale-[0.99] transition">
            {mode === "create" ? "Continue to Samanvay AI" : "Save Changes"}
          </button>
          {mode === "create" && (
            <button onClick={fillDemo} className="px-4 py-3 rounded-xl text-sm font-semibold border dark:border-night-border hover:bg-slate-50 dark:hover:bg-night-elevated transition">Use demo data</button>
          )}
        </div>
      </div>
    </div>
  )
}
