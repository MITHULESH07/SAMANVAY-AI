import { useRef, useState } from "react"
import { useNavigate, Link } from "react-router-dom"
import {
  FileCheck,
  MapPin,
  BadgeCheck,
  ClipboardList,
  ArrowRight,
  UserCheck,
  Mic,
  Square,
  Loader2,
  Sparkles,
  CornerDownLeft,
  BookOpen,
  AlertCircle,
} from "lucide-react"
import CitizenProfile from "./CitizenProfile"
import { getCitizenProfile, toCitizenPayload, firstNameOf } from "../utils/citizenProfile"
import { transcribeVoice } from "../services/api"
import Button from "../components/ui/Button"
import Badge from "../components/ui/Badge"
import { cn } from "../utils/cn"

const QUICK_PROMPTS = [
  {
    label: "Income Certificate",
    prompt: "I want to apply for an income certificate and know which documents are required.",
  },
  {
    label: "Address Update",
    prompt: "I moved to Chennai and want to update my address across my government records.",
  },
  {
    label: "Scheme Eligibility",
    prompt: "Check which government welfare schemes I am eligible for based on my profile.",
  },
  {
    label: "Full Relocation Flow",
    prompt:
      "I moved to Chennai, want to update my address, apply for an income certificate, and check which schemes I am eligible for.",
  },
]

const CAPABILITIES = [
  {
    title: "Certificates",
    icon: FileCheck,
    desc: "Prepare and submit income and revenue certificates with zero re-typing.",
    prompt: "I want to apply for an income certificate.",
    tone: "text-blue-600 dark:text-blue-400 bg-blue-50 dark:bg-blue-950/50",
  },
  {
    title: "Address & Identity",
    icon: MapPin,
    desc: "Coordinate address updates and verify your citizen details automatically.",
    prompt: "I moved to Chennai and want to update my address.",
    tone: "text-indigo-600 dark:text-indigo-400 bg-indigo-50 dark:bg-indigo-950/50",
  },
  {
    title: "Government Schemes",
    icon: BadgeCheck,
    desc: "Discover welfare schemes matched directly to your citizen profile.",
    prompt: "Which government schemes am I eligible for?",
    tone: "text-emerald-600 dark:text-emerald-400 bg-emerald-50 dark:bg-emerald-950/50",
  },
  {
    title: "Applications",
    icon: ClipboardList,
    desc: "Track live timelines, verification checks, and submission receipts.",
    to: "/citizen/applications",
    tone: "text-amber-600 dark:text-amber-400 bg-amber-50 dark:bg-amber-950/50",
  },
]

export default function Home() {
  const [profile] = useState(() => getCitizenProfile())
  const [query, setQuery] = useState("")
  const [recording, setRecording] = useState(false)
  const [transcribing, setTranscribing] = useState(false)
  const [voiceError, setVoiceError] = useState(null)
  const [autoSubmitVoice, setAutoSubmitVoice] = useState(false)
  const mediaRecorderRef = useRef(null)
  const textareaRef = useRef(null)
  const chunksRef = useRef([])
  const nav = useNavigate()

  if (!profile) return <CitizenProfile mode="create" />

  const placeholder =
    "Example: I moved to Chennai, want to update my address, apply for an income certificate, and check which schemes I am eligible for."

  const submitQuery = (text) => {
    const q =
      (text ?? query).trim() ||
      "I moved to Chennai and want to update my address, apply for an income certificate and check what schemes I am eligible for."
    localStorage.setItem("samanvay_query", q)
    const snap = toCitizenPayload(getCitizenProfile())
    if (snap) localStorage.setItem("samanvay_citizen_snapshot", JSON.stringify(snap))
    nav("/citizen/workspace")
  }

  const handleKeyDown = (e) => {
    if ((e.ctrlKey || e.metaKey) && e.key === "Enter") {
      e.preventDefault()
      submitQuery(query)
    }
  }

  const fillAndFocus = (text) => {
    setQuery(text)
    textareaRef.current?.focus()
  }

  const toggleVoiceRecording = async () => {
    setVoiceError(null)
    if (recording && mediaRecorderRef.current) {
      mediaRecorderRef.current.stop()
      setRecording(false)
      return
    }

    if (!navigator.mediaDevices?.getUserMedia || typeof MediaRecorder === "undefined") {
      setVoiceError("Voice recording is not supported in this browser.")
      return
    }

    try {
      const stream = await navigator.mediaDevices.getUserMedia({ audio: true })
      const mimeType = MediaRecorder.isTypeSupported("audio/webm;codecs=opus")
        ? "audio/webm;codecs=opus"
        : MediaRecorder.isTypeSupported("audio/webm")
        ? "audio/webm"
        : ""
      const recorder = mimeType ? new MediaRecorder(stream, { mimeType }) : new MediaRecorder(stream)
      chunksRef.current = []

      recorder.ondataavailable = (e) => {
        if (e.data && e.data.size > 0) chunksRef.current.push(e.data)
      }

      recorder.onstop = async () => {
        stream.getTracks().forEach((t) => t.stop())
        const blob = new Blob(chunksRef.current, { type: recorder.mimeType || "audio/webm" })
        if (!blob.size) return

        setTranscribing(true)
        try {
          const res = await transcribeVoice(blob, "recording.webm")
          const spoken = (res?.text || "").trim()
          if (!spoken) {
            setVoiceError("No speech detected. Please try speaking again.")
            return
          }
          setQuery((prev) => (prev.trim() ? `${prev.trim()} ${spoken}` : spoken))
          if (autoSubmitVoice) {
            submitQuery(spoken)
          }
        } catch (err) {
          setVoiceError(err?.message || "Voice transcription failed. Is the local voice server running?")
        } finally {
          setTranscribing(false)
        }
      }

      mediaRecorderRef.current = recorder
      recorder.start()
      setRecording(true)
    } catch (err) {
      setVoiceError(err?.message || "Microphone permission denied.")
    }
  }

  return (
    <div className="relative overflow-hidden">
      <div className="absolute inset-0 bg-grid-pattern pointer-events-none opacity-60" />
      <div className="absolute top-0 left-1/2 -translate-x-1/2 w-[720px] h-[360px] bg-gradient-to-b from-blue-500/10 to-transparent blur-3xl pointer-events-none" />

      <div className="relative max-w-6xl mx-auto px-4 sm:px-6 py-10 md:py-12">
        {/* Hero Greeting */}
        <div className="text-center mb-8 max-w-3xl mx-auto animate-fade-in">
          <Badge tone="info" className="px-3 py-1 tracking-[0.12em] uppercase">
            <Sparkles size={12} />
            Welcome back, {firstNameOf(profile)}
          </Badge>
          <h1 className="mt-4 text-3xl sm:text-4xl md:text-5xl font-extrabold tracking-tight text-[#0f2140] dark:text-white leading-[1.1]">
            Government services,
            <br />
            <span className="text-transparent bg-clip-text bg-gradient-to-r from-blue-600 to-indigo-600 dark:from-blue-400 dark:to-violet-400">
              coordinated for you.
            </span>
          </h1>
          <p className="text-sm sm:text-base text-slate-600 dark:text-slate-300 mt-3 leading-relaxed max-w-xl mx-auto">
            Tell us what you need by text or voice. Samanvay handles planning, verification, and policy lookup in one flow.
          </p>
        </div>

        {/* Main Interactive Composer */}
        <div className="bg-white dark:bg-night-surface rounded-3xl border border-slate-200/90 dark:border-night-border shadow-soft p-5 sm:p-7 max-w-3xl mx-auto animate-fade-in">
          {/* Active Profile Bar */}
          <div className="flex items-center justify-between gap-3 bg-emerald-50/70 dark:bg-emerald-950/30 border border-emerald-200/80 dark:border-emerald-800/70 rounded-2xl px-3.5 py-2.5 text-xs">
            <div className="flex items-center gap-2 min-w-0 text-emerald-800 dark:text-emerald-300">
              <UserCheck size={15} className="shrink-0" />
              <span className="truncate font-medium">
                Active profile: <strong className="font-semibold">{profile.name}</strong> ·{" "}
                <span className="font-mono">{profile.citizenId}</span> · {profile.city}, {profile.state}
              </span>
            </div>
            <Link
              to="/citizen/profile"
              className="font-semibold text-emerald-700 dark:text-emerald-300 hover:underline shrink-0"
            >
              Edit
            </Link>
          </div>

          {/* Composer Header + Voice Controls */}
          <div className="flex items-center justify-between gap-3 mt-5 flex-wrap">
            <label htmlFor="citizen-query-input" className="font-bold text-base sm:text-lg text-[#0f2140] dark:text-white">
              How can we help you today?
            </label>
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
                aria-label={recording ? "Stop voice recording" : "Start voice recording"}
                className={cn(
                  "inline-flex items-center gap-2 px-3.5 py-1.5 rounded-full text-xs font-semibold transition-all focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-blue-500",
                  recording
                    ? "bg-rose-600 text-white shadow-sm hover:bg-rose-700"
                    : transcribing
                    ? "bg-slate-200 dark:bg-night-elevated text-slate-500 cursor-wait"
                    : "bg-blue-50 dark:bg-blue-950/60 text-blue-700 dark:text-blue-300 border border-blue-200 dark:border-blue-800 hover:bg-blue-100 dark:hover:bg-blue-900/50"
                )}
              >
                {recording ? (
                  <>
                    <span className="flex items-center gap-0.5 h-3" aria-hidden="true">
                      <span className="w-0.5 h-3 bg-white rounded-full animate-waveform" />
                      <span className="w-0.5 h-3 bg-white rounded-full animate-waveform [animation-delay:0.15s]" />
                      <span className="w-0.5 h-3 bg-white rounded-full animate-waveform [animation-delay:0.3s]" />
                    </span>
                    <Square size={11} />
                    <span>Stop Listening</span>
                  </>
                ) : transcribing ? (
                  <>
                    <Loader2 size={13} className="animate-spin" />
                    <span>Transcribing...</span>
                  </>
                ) : (
                  <>
                    <Mic size={13} />
                    <span>Voice Input</span>
                  </>
                )}
              </button>
            </div>
          </div>

          {/* Textarea */}
          <div className="mt-3 relative">
            <textarea
              id="citizen-query-input"
              ref={textareaRef}
              value={query}
              onChange={(e) => setQuery(e.target.value)}
              onKeyDown={handleKeyDown}
              rows={4}
              placeholder={placeholder}
              className="w-full border border-slate-200 dark:border-night-border bg-slate-50/50 dark:bg-night-elevated dark:text-white rounded-2xl p-4 text-sm leading-relaxed focus:bg-white dark:focus:bg-night-elevated focus:border-blue-500 focus:ring-4 focus:ring-blue-500/10 outline-none transition placeholder:text-slate-400 resize-y"
            />
            <div className="flex items-center justify-between text-[11px] text-slate-400 dark:text-slate-500 mt-1.5 px-1">
              <span>Tip: You can combine multiple requests in one sentence</span>
              <span className="hidden sm:inline-flex items-center gap-1 font-mono">
                <CornerDownLeft size={11} /> Ctrl + Enter
              </span>
            </div>
          </div>

          {voiceError && (
            <div
              role="alert"
              className="mt-3 flex items-center gap-2 text-xs text-rose-700 dark:text-rose-300 bg-rose-50 dark:bg-rose-950/30 border border-rose-200 dark:border-rose-900/70 rounded-xl px-3 py-2"
            >
              <AlertCircle size={14} className="shrink-0" />
              <span>{voiceError}</span>
            </div>
          )}

          {/* Quick-fill Prompts */}
          <div className="flex flex-wrap gap-2 mt-4">
            {QUICK_PROMPTS.map((item) => (
              <button
                key={item.label}
                type="button"
                onClick={() => fillAndFocus(item.prompt)}
                className="text-xs font-medium bg-slate-100 dark:bg-night-elevated hover:bg-blue-50 dark:hover:bg-blue-950/50 hover:text-blue-700 dark:hover:text-blue-300 hover:border-blue-200 dark:hover:border-blue-800 border border-transparent px-3.5 py-1.5 rounded-full text-slate-700 dark:text-slate-200 transition-all focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-blue-500"
              >
                {item.label}
              </button>
            ))}
          </div>

          {/* Submit CTA */}
          <div className="mt-5 flex flex-col sm:flex-row gap-2.5">
            <Button size="lg" onClick={() => submitQuery(query)} className="flex-1">
              <Sparkles size={16} />
              Coordinate Request
              <ArrowRight size={16} />
            </Button>
            <Link
              to="/citizen/knowledge"
              className="inline-flex items-center justify-center gap-2 px-4 py-3.5 rounded-xl text-sm font-semibold border border-slate-200 dark:border-night-border text-slate-700 dark:text-slate-200 hover:bg-slate-50 dark:hover:bg-night-elevated transition-colors"
            >
              <BookOpen size={16} />
              Ask PDF Docs
            </Link>
          </div>
        </div>

        {/* Interactive Capability Cards */}
        <div className="mt-12">
          <div className="flex items-center justify-between mb-4">
            <h2 className="text-lg font-bold tracking-tight text-[#0f2140] dark:text-white">
              Quick Services
            </h2>
            <span className="text-xs text-slate-500 dark:text-slate-400">
              Click a card to start or navigate
            </span>
          </div>
          <div className="grid sm:grid-cols-2 lg:grid-cols-4 gap-4">
            {CAPABILITIES.map((c) => {
              const inner = (
                <div className="h-full bg-white dark:bg-night-surface border border-slate-200/80 dark:border-night-border rounded-2xl p-5 shadow-soft hover:shadow-md hover:border-blue-300 dark:hover:border-blue-700 hover:-translate-y-0.5 transition-all duration-200 text-left flex flex-col">
                  <div className={cn("w-10 h-10 rounded-xl flex items-center justify-center", c.tone)}>
                    <c.icon size={20} />
                  </div>
                  <div className="font-bold text-sm mt-3.5 text-[#0f2140] dark:text-white flex items-center justify-between">
                    <span>{c.title}</span>
                    <ArrowRight size={14} className="text-slate-300 dark:text-slate-600" />
                  </div>
                  <p className="text-xs text-slate-500 dark:text-slate-400 mt-1.5 leading-relaxed flex-1">
                    {c.desc}
                  </p>
                </div>
              )
              if (c.to) {
                return (
                  <Link key={c.title} to={c.to} className="focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-blue-500 rounded-2xl">
                    {inner}
                  </Link>
                )
              }
              return (
                <button
                  key={c.title}
                  type="button"
                  onClick={() => fillAndFocus(c.prompt)}
                  className="focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-blue-500 rounded-2xl"
                >
                  {inner}
                </button>
              )
            })}
          </div>
        </div>
      </div>
    </div>
  )
}
