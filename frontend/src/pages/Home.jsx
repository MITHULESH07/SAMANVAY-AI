import { useRef, useState } from "react"
import { useNavigate, Link } from "react-router-dom"
import { Search, FileCheck, MapPin, BadgeCheck, ClipboardList, ArrowRight, UserCheck, Mic, Square, Loader2 } from "lucide-react"
import CitizenProfile from "./CitizenProfile"
import { getCitizenProfile, toCitizenPayload } from "../utils/citizenProfile"
import { transcribeVoice } from "../services/api"

export default function Home(){
  const [profile] = useState(() => getCitizenProfile());
  const [query,setQuery]=useState("");
  const [recording, setRecording] = useState(false);
  const [transcribing, setTranscribing] = useState(false);
  const [voiceError, setVoiceError] = useState(null);
  const [autoSubmitVoice, setAutoSubmitVoice] = useState(false);
  const mediaRecorderRef = useRef(null);
  const chunksRef = useRef([]);
  const nav=useNavigate();

  // First visit: onboarding before the request interface.
  if (!profile) return <CitizenProfile mode="create" />;

  const placeholder = "Example: I moved to Chennai, want to update my address, apply for an income certificate, and check which schemes I am eligible for.";
  const submitQuery = (text) => {
    const q = (text ?? query).trim() || "I moved to Chennai and want to update my address, apply for an income certificate and check what schemes I am eligible for.";
    localStorage.setItem("samanvay_query", q);
    // Snapshot profile at submit time; Workspace sends it with the request.
    const snap = toCitizenPayload(getCitizenProfile());
    if (snap) localStorage.setItem("samanvay_citizen_snapshot", JSON.stringify(snap));
    nav("/citizen/workspace");
  };
  const run = () => submitQuery(query);

  const toggleVoiceRecording = async () => {
    setVoiceError(null);
    if (recording && mediaRecorderRef.current) {
      mediaRecorderRef.current.stop();
      setRecording(false);
      return;
    }

    if (!navigator.mediaDevices?.getUserMedia || typeof MediaRecorder === "undefined") {
      setVoiceError("Voice recording is not supported in this browser.");
      return;
    }

    try {
      const stream = await navigator.mediaDevices.getUserMedia({ audio: true });
      const mimeType = MediaRecorder.isTypeSupported("audio/webm;codecs=opus")
        ? "audio/webm;codecs=opus"
        : MediaRecorder.isTypeSupported("audio/webm")
        ? "audio/webm"
        : "";
      const recorder = mimeType ? new MediaRecorder(stream, { mimeType }) : new MediaRecorder(stream);
      chunksRef.current = [];

      recorder.ondataavailable = (e) => {
        if (e.data && e.data.size > 0) chunksRef.current.push(e.data);
      };

      recorder.onstop = async () => {
        stream.getTracks().forEach((t) => t.stop());
        const blob = new Blob(chunksRef.current, { type: recorder.mimeType || "audio/webm" });
        if (!blob.size) return;

        setTranscribing(true);
        try {
          const res = await transcribeVoice(blob, "recording.webm");
          const spoken = (res?.text || "").trim();
          if (!spoken) {
            setVoiceError("No speech detected. Please try speaking again.");
            return;
          }
          setQuery((prev) => (prev.trim() ? `${prev.trim()} ${spoken}` : spoken));
          if (autoSubmitVoice) {
            submitQuery(spoken);
          }
        } catch (err) {
          setVoiceError(err?.message || "Voice transcription failed.");
        } finally {
          setTranscribing(false);
        }
      };

      mediaRecorderRef.current = recorder;
      recorder.start();
      setRecording(true);
    } catch (err) {
      setVoiceError(err?.message || "Microphone permission denied.");
    }
  };
  const examples=[
    "Apply for an Income Certificate",
    "Update my Address",
    "Check Scheme Eligibility",
    "What documents do I need?",
  ];
  return (
    <div className="max-w-6xl mx-auto px-6 py-10">
      {/* Hero */}
      <div className="text-center mb-8 max-w-3xl mx-auto">
        <div className="inline-block text-[11px] font-semibold tracking-[0.2em] text-blue-700 dark:text-blue-300 bg-blue-50 dark:bg-blue-950/40 border border-blue-200 dark:border-blue-800 px-3 py-1 rounded-full">SAMANVAY AI</div>
        <h1 className="mt-4 text-4xl md:text-5xl font-extrabold tracking-tight text-[#0f2140] dark:text-white">Government services,<br/>coordinated for you.</h1>
        <p className="text-base text-slate-600 dark:text-slate-300 mt-4 leading-relaxed">Tell us what you need in your own words. Samanvay coordinates the required services and guides you through the process.</p>
      </div>

      {/* Main request card */}
      <div className="bg-white dark:bg-night-surface rounded-2xl border dark:border-night-border shadow-md p-6 md:p-8 max-w-3xl mx-auto">
        <div className="flex items-center gap-2 text-xs font-semibold text-emerald-700 dark:text-emerald-300 bg-emerald-50 dark:bg-emerald-900/30 border border-emerald-200 dark:border-emerald-800 rounded-xl px-3 py-2">
          <UserCheck size={14} className="shrink-0" />
          <span>Using your saved citizen profile — {profile.name} · {profile.citizenId} · {profile.city}, {profile.state}</span>
          <Link to="/citizen/profile" className="ml-auto underline whitespace-nowrap">Edit</Link>
        </div>
        <div className="flex items-center justify-between gap-3 mt-4">
          <label className="block font-bold text-lg text-[#0f2140] dark:text-white">How can we help you today?</label>
          <div className="flex items-center gap-3">
            <label className="hidden sm:flex items-center gap-1.5 text-xs text-slate-500 dark:text-slate-400 cursor-pointer select-none">
              <input
                type="checkbox"
                checked={autoSubmitVoice}
                onChange={(e) => setAutoSubmitVoice(e.target.checked)}
                className="rounded border-slate-300 text-blue-600 focus:ring-blue-500"
              />
              Auto-send voice
            </label>
            <button
              type="button"
              onClick={toggleVoiceRecording}
              disabled={transcribing}
              className={`inline-flex items-center gap-1.5 px-3 py-1.5 rounded-full text-xs font-semibold transition ${
                recording
                  ? "bg-red-600 text-white animate-pulse hover:bg-red-700"
                  : transcribing
                  ? "bg-slate-200 dark:bg-night-elevated text-slate-500 cursor-wait"
                  : "bg-blue-50 dark:bg-blue-950/50 text-blue-700 dark:text-blue-300 border border-blue-200 dark:border-blue-800 hover:bg-blue-100"
              }`}
              title={recording ? "Stop recording" : "Speak your request"}
            >
              {recording ? <Square size={12} /> : transcribing ? <Loader2 size={13} className="animate-spin" /> : <Mic size={13} />}
              {recording ? "Stop" : transcribing ? "Transcribing..." : "Voice Input"}
            </button>
          </div>
        </div>
        <div className="mt-3">
          <textarea value={query} onChange={e=>setQuery(e.target.value)} rows={4} className="w-full border dark:border-night-border dark:bg-night-elevated dark:text-white rounded-xl p-4 text-sm leading-relaxed focus:ring-2 focus:ring-blue-500 outline-none transition placeholder:text-slate-400" placeholder={placeholder} />
        </div>
        {voiceError && (
          <p className="mt-2 text-xs text-red-600 dark:text-red-400">{voiceError}</p>
        )}
        <div className="flex flex-wrap gap-2 mt-4">
          {examples.map(e=> <button key={e} onClick={()=>setQuery(e)} className="text-xs font-medium bg-slate-100 dark:bg-night-elevated hover:bg-blue-50 dark:hover:bg-night-border hover:border-blue-200 border border-transparent px-3.5 py-2 rounded-full text-slate-700 dark:text-slate-200 transition">{e}</button>)}
        </div>
        <button onClick={run} className="mt-5 w-full bg-[#0f2140] dark:bg-night-primary text-white py-3.5 rounded-xl font-semibold flex items-center justify-center gap-2 hover:bg-[#1a3a5c] active:scale-[0.99] transition"><Search size={16}/> Continue <ArrowRight size={15}/></button>
        <p className="text-[11px] text-center text-slate-500 dark:text-slate-400 mt-3">Request → Workspace → Live execution → Application → My Applications</p>
      </div>

      {/* Capability cards */}
      <div className="text-center mt-14 mb-6">
        <h2 className="text-2xl font-bold text-[#0f2140] dark:text-white">Everything in one place</h2>
      </div>
      <div className="grid sm:grid-cols-2 md:grid-cols-4 gap-4">
        {[
          {title:"Certificates", icon:FileCheck, desc:"Apply and manage government certificates."},
          {title:"Address & Identity", icon:MapPin, desc:"Update citizen details through coordinated services."},
          {title:"Government Schemes", icon:BadgeCheck, desc:"Discover schemes based on your information."},
          {title:"Applications", icon:ClipboardList, desc:"Track submitted applications in one place."},
        ].map(c=>(
          <div key={c.title} className="bg-white dark:bg-night-surface border dark:border-night-border rounded-2xl p-5 shadow-sm hover:shadow-md hover:-translate-y-0.5 transition">
            <div className="w-10 h-10 rounded-xl bg-blue-50 dark:bg-blue-950/40 flex items-center justify-center"><c.icon className="text-blue-700 dark:text-blue-400" size={20}/></div>
            <div className="font-bold text-sm mt-3 text-[#0f2140] dark:text-white">{c.title}</div>
            <div className="text-xs text-slate-500 dark:text-slate-400 mt-1 leading-relaxed">{c.desc}</div>
          </div>
        ))}
      </div>

      {/* How it works */}
      <div className="text-center mt-14 mb-6">
        <h2 className="text-2xl font-bold text-[#0f2140] dark:text-white">How Samanvay works</h2>
      </div>
      <div className="grid md:grid-cols-3 gap-4 max-w-4xl mx-auto">
        {[
          {n:"1", t:"Tell us what you need", d:"Describe your requirement in plain language."},
          {n:"2", t:"We coordinate the required services", d:"Departments and paperwork are handled for you."},
          {n:"3", t:"Track the outcome in one place", d:"Follow applications and results from one dashboard."},
        ].map(s=>(
          <div key={s.n} className="bg-white dark:bg-night-surface border dark:border-night-border rounded-2xl p-5 shadow-sm text-center">
            <div className="w-9 h-9 mx-auto rounded-full bg-[#0f2140] dark:bg-night-primary text-white font-bold text-sm flex items-center justify-center">{s.n}</div>
            <div className="font-bold text-sm mt-3 dark:text-white">{s.t}</div>
            <div className="text-xs text-slate-500 dark:text-slate-400 mt-1">{s.d}</div>
          </div>
        ))}
      </div>

      <p className="text-center text-xs text-slate-400 dark:text-slate-500 mt-10">Demo environment · Simulated government services · Synthetic data</p>
    </div>
  )
}
