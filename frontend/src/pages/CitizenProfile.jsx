import { useEffect, useState } from "react"
import { useNavigate } from "react-router-dom"
import { CheckCircle2, Sparkles, User, MapPin, ShieldCheck, AlertCircle } from "lucide-react"
import { DEMO_PROFILE, saveCitizenProfile, formatDobForDisplay } from "../utils/citizenProfile"
import { getStoredCitizenUser, getCitizenProfileApi, updateCitizenProfileApi, getCitizenAddressesApi, createCitizenAddressApi, updateCitizenAddressApi } from "../services/api"
import Button from "../components/ui/Button"
import Badge from "../components/ui/Badge"
import { cn } from "../utils/cn"

function initialsOf(name) {
  return (name || "C")
    .trim()
    .split(/\s+/)
    .slice(0, 2)
    .map((p) => p[0]?.toUpperCase() || "")
    .join("") || "C"
}

export default function CitizenProfile({ mode = "create", initial = null, onSaved = null }) {
  const nav = useNavigate()
  const authUser = getStoredCitizenUser()
  const [form, setForm] = useState(() => ({
    name: initial?.name || authUser?.fullName || authUser?.name || "",
    dob: initial?.dob || "",
    gender: initial?.gender || "",
    mobile: initial?.mobile || authUser?.phone || "",
    email: initial?.email || authUser?.email || "",
    address: initial?.address || "",
    city: initial?.city || "",
    state: initial?.state || "",
    pinCode: initial?.pinCode || "",
    citizenId: initial?.citizenId || authUser?.citizenId || authUser?.id || "",
  }))
  const [touched, setTouched] = useState(false)
  const [saved, setSaved] = useState(false)
  const [saving, setSaving] = useState(false)
  const [saveError, setSaveError] = useState(null)
  const [errors, setErrors] = useState({})
  const [primaryAddressId, setPrimaryAddressId] = useState(null)

  useEffect(() => {
    let active = true
    Promise.all([
      getCitizenProfileApi().catch(() => null),
      getCitizenAddressesApi().catch(() => null),
    ]).then(([profRes, addrRes]) => {
      if (!active) return
      const p = profRes?.profile
      const addrs = Array.isArray(addrRes?.addresses) ? addrRes.addresses : []
      const primary = addrs.find((a) => a.isPrimary) || addrs[0] || null
      if (primary?.id) setPrimaryAddressId(primary.id)
      setForm((f) => ({
        ...f,
        name: f.name || p?.fullName || "",
        dob: f.dob || p?.dateOfBirth || "",
        mobile: f.mobile || p?.phone || "",
        email: p?.email || f.email || "",
        citizenId: f.citizenId || p?.userId || "",
        address: primary?.addressLine || f.address || "",
        city: primary?.city || f.city || "",
        state: primary?.state || f.state || "",
        pinCode: primary?.postalCode || f.pinCode || "",
      }))
    })
    return () => { active = false }
  }, [])

  const set = (k) => (e) => {
    setSaved(false)
    setForm((f) => ({ ...f, [k]: e.target.value }))
  }

  const validate = () => {
    const e = {}
    if (!form.name.trim()) e.name = "Full name is required."
    if (!form.dob) e.dob = "Date of birth is required."
    if (!form.gender) e.gender = "Gender is required."
    if (!/^[0-9+\-\s]{8,15}$/.test(form.mobile.trim())) e.mobile = "Enter a valid demo mobile number."
    if (form.email && !/^[^\s@]+@[^\s@]+\.[^\s@]+$/.test(form.email.trim())) e.email = "Enter a valid email."
    if (!form.address.trim()) e.address = "Address is required."
    if (!form.city.trim()) e.city = "City is required."
    if (!form.state.trim()) e.state = "State is required."
    if (!/^[0-9]{6}$/.test(form.pinCode.trim())) e.pinCode = "PIN code must be 6 digits."
    if (!form.citizenId.trim()) e.citizenId = "Demo Citizen ID is required."
    return e
  }

  const submit = async (ev) => {
    ev.preventDefault()
    setSaveError(null)
    const e = validate()
    setErrors(e)
    setTouched(true)
    if (Object.keys(e).length > 0) return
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
    }
    setSaving(true)
    try {
      await updateCitizenProfileApi({
        fullName: profile.name,
        dateOfBirth: profile.dob,
        phone: profile.mobile,
      })
      const addrPayload = {
        addressLine: profile.address,
        city: profile.city,
        state: profile.state,
        postalCode: profile.pinCode,
        addressType: "CURRENT",
        isPrimary: true,
      }
      if (primaryAddressId) {
        await updateCitizenAddressApi(primaryAddressId, addrPayload)
      } else {
        const created = await createCitizenAddressApi(addrPayload)
        if (created?.address?.id) setPrimaryAddressId(created.address.id)
      }
      saveCitizenProfile(profile)
      setSaved(true)
      if (onSaved) onSaved(profile)
      if (mode === "create") {
        nav("/citizen", { replace: true })
        window.location.reload()
      }
    } catch (err) {
      setSaveError(err.message || "Failed to save profile. Please try again.")
    } finally {
      setSaving(false)
    }
  }

  const fillDemo = () => {
    setForm({ ...DEMO_PROFILE })
    setErrors({})
    setSaved(false)
  }

  const inputCls = (hasErr) =>
    cn(
      "w-full border rounded-xl px-3.5 py-2.5 text-sm bg-slate-50/50 dark:bg-night-elevated dark:text-white focus:bg-white dark:focus:bg-night-elevated outline-none transition-all focus:ring-4",
      hasErr
        ? "border-rose-400 dark:border-rose-700 focus:border-rose-500 focus:ring-rose-500/10"
        : "border-slate-200 dark:border-night-border focus:border-blue-500 focus:ring-blue-500/10"
    )

  const field = (id, label, node, err) => (
    <div>
      <label htmlFor={id} className="block text-xs font-semibold text-slate-600 dark:text-slate-300 mb-1.5">
        {label}
      </label>
      {node}
      {touched && err && (
        <div className="flex items-center gap-1 text-xs text-rose-600 dark:text-rose-400 mt-1">
          <AlertCircle size={12} className="shrink-0" />
          <span>{err}</span>
        </div>
      )}
    </div>
  )

  return (
    <div className="max-w-3xl mx-auto px-4 sm:px-6 py-10 animate-fade-in">
      <div className="text-center max-w-xl mx-auto">
        <Badge tone="info" className="tracking-[0.14em] uppercase">
          Demo Profile • Synthetic Data Only
        </Badge>
        <h1 className="mt-4 text-3xl font-extrabold tracking-tight text-[#0f2140] dark:text-white">
          {mode === "create" ? "Set up your Citizen Profile" : "My Citizen Profile"}
        </h1>
        <p className="mt-2 text-sm text-slate-600 dark:text-slate-300 leading-relaxed">
          {mode === "create"
            ? "Create your profile once. Samanvay reuses these details automatically across government services."
            : "Update your saved details. Changes apply automatically to future requests."}
        </p>
      </div>

      <form
        onSubmit={submit}
        noValidate
        className="mt-7 bg-white dark:bg-night-surface border border-slate-200/90 dark:border-night-border rounded-3xl p-6 sm:p-8 shadow-soft space-y-6"
      >
        {/* Profile Preview Header */}
        <div className="flex items-center gap-4 pb-5 border-b border-slate-100 dark:border-night-border">
          <div className="w-14 h-14 rounded-2xl bg-gradient-to-br from-[#0f2140] to-blue-600 text-white font-bold text-lg flex items-center justify-center shadow-sm shrink-0">
            {initialsOf(form.name)}
          </div>
          <div className="min-w-0">
            <div className="font-bold text-base text-[#0f2140] dark:text-white truncate">
              {form.name || "Your Name"}
            </div>
            <div className="text-xs text-slate-500 dark:text-slate-400 font-mono truncate">
              {form.citizenId || "CIT-2026-001"} · {form.city || "City"}, {form.state || "State"}
            </div>
          </div>
        </div>

        {/* Section 1: Personal */}
        <div className="space-y-4">
          <div className="flex items-center gap-2 text-xs font-bold uppercase tracking-wider text-slate-500 dark:text-slate-400">
            <User size={14} className="text-blue-600 dark:text-blue-400" />
            Personal Information
          </div>
          <div className="grid sm:grid-cols-2 gap-4">
            <div className="sm:col-span-2">
              {field(
                "pf-name",
                "Full Name",
                <input id="pf-name" value={form.name} onChange={set("name")} className={inputCls(touched && errors.name)} placeholder="Mithulesh S" />,
                errors.name
              )}
            </div>
            {field(
              "pf-dob",
              "Date of Birth",
              <input id="pf-dob" type="date" value={form.dob} onChange={set("dob")} className={inputCls(touched && errors.dob)} />,
              errors.dob
            )}
            {field(
              "pf-gender",
              "Gender",
              <select id="pf-gender" value={form.gender} onChange={set("gender")} className={inputCls(touched && errors.gender)}>
                <option value="">Select</option>
                <option>Male</option>
                <option>Female</option>
                <option>Other</option>
              </select>,
              errors.gender
            )}
            {field(
              "pf-mobile",
              "Mobile Number",
              <input id="pf-mobile" value={form.mobile} onChange={set("mobile")} className={inputCls(touched && errors.mobile)} inputMode="tel" placeholder="9876543210" />,
              errors.mobile
            )}
            {field(
              "pf-email",
              "Email Address",
              <input id="pf-email" type="email" value={form.email} onChange={set("email")} className={inputCls(touched && errors.email)} placeholder="demo@samanvay.ai" />,
              errors.email
            )}
          </div>
        </div>

        {/* Section 2: Address */}
        <div className="space-y-4 pt-2 border-t border-slate-100 dark:border-night-border">
          <div className="flex items-center gap-2 text-xs font-bold uppercase tracking-wider text-slate-500 dark:text-slate-400">
            <MapPin size={14} className="text-indigo-600 dark:text-indigo-400" />
            Residential Address
          </div>
          <div className="grid sm:grid-cols-2 gap-4">
            <div className="sm:col-span-2">
              {field(
                "pf-address",
                "Street / Area",
                <input id="pf-address" value={form.address} onChange={set("address")} className={inputCls(touched && errors.address)} placeholder="Indiranagar" />,
                errors.address
              )}
            </div>
            {field(
              "pf-city",
              "City",
              <input id="pf-city" value={form.city} onChange={set("city")} className={inputCls(touched && errors.city)} placeholder="Chennai" />,
              errors.city
            )}
            {field(
              "pf-state",
              "State",
              <input id="pf-state" value={form.state} onChange={set("state")} className={inputCls(touched && errors.state)} placeholder="Tamil Nadu" />,
              errors.state
            )}
            {field(
              "pf-pin",
              "PIN Code",
              <input id="pf-pin" value={form.pinCode} onChange={set("pinCode")} className={inputCls(touched && errors.pinCode)} inputMode="numeric" placeholder="600001" />,
              errors.pinCode
            )}
            {field(
              "pf-cid",
              "Demo Citizen ID",
              <input id="pf-cid" value={form.citizenId} onChange={set("citizenId")} className={cn(inputCls(touched && errors.citizenId), "font-mono")} placeholder="CIT-2026-001" />,
              errors.citizenId
            )}
          </div>
        </div>

        {mode === "create" && (
          <div className="flex items-start gap-2.5 text-xs text-slate-600 dark:text-slate-300 bg-slate-50 dark:bg-night-elevated border border-slate-200/80 dark:border-night-border rounded-2xl p-3.5">
            <ShieldCheck size={16} className="text-blue-600 dark:text-blue-400 shrink-0 mt-0.5" />
            <span>
              Demo profile for testing — Name: {DEMO_PROFILE.name} · DOB:{" "}
              {formatDobForDisplay(DEMO_PROFILE.dob)} · Citizen ID: {DEMO_PROFILE.citizenId}. Never enter a real Aadhaar number.
            </span>
          </div>
        )}

        {saveError && (
          <div
            role="alert"
            className="flex items-center gap-2 text-sm font-medium text-rose-700 dark:text-rose-300 bg-rose-50 dark:bg-rose-950/40 border border-rose-200 dark:border-rose-800 rounded-2xl px-4 py-3"
          >
            <AlertCircle size={17} className="shrink-0" />
            {saveError}
          </div>
        )}

        {saved && mode === "edit" && (
          <div
            role="status"
            aria-live="polite"
            className="flex items-center gap-2 text-sm font-medium text-emerald-700 dark:text-emerald-300 bg-emerald-50 dark:bg-emerald-950/40 border border-emerald-200 dark:border-emerald-800 rounded-2xl px-4 py-3"
          >
            <CheckCircle2 size={17} className="shrink-0" />
            Profile updated successfully. Future requests will use these details.
          </div>
        )}

        <div className="flex flex-wrap gap-2.5 pt-1">
          <Button type="submit" size="lg" disabled={saving} className="flex-1 min-w-[200px]">
            {mode === "create" ? (
              <>
                <Sparkles size={16} />
                {saving ? "Saving..." : "Continue to Samanvay AI"}
              </>
            ) : (
              saving ? "Saving..." : "Save Changes"
            )}
          </Button>
          {mode === "create" && (
            <Button type="button" variant="secondary" size="lg" onClick={fillDemo}>
              Reset Demo Data
            </Button>
          )}
        </div>
      </form>
    </div>
  )
}
