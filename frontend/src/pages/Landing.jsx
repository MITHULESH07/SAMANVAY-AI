import { Link } from "react-router-dom"
import {
  MessagesSquare,
  ShieldCheck,
  ArrowRight,
  CheckCircle2,
  Cpu,
  Mic,
  BookOpen,
  UserCheck,
  Sparkles,
  Activity,
} from "lucide-react"
import Badge from "../components/ui/Badge"

const PLATFORM_PILLS = [
  { label: "Multi-Agent Orchestration", icon: Cpu },
  { label: "Local Voice AI (STT + TTS)", icon: Mic },
  { label: "PDF RAG + ChromaDB", icon: BookOpen },
  { label: "Human-in-the-Loop Approval", icon: UserCheck },
]

export default function Landing() {
  return (
    <div className="relative overflow-hidden">
      {/* Subtle hero backdrop */}
      <div className="absolute inset-0 bg-grid-pattern pointer-events-none" />
      <div className="absolute top-0 left-1/2 -translate-x-1/2 w-[780px] h-[420px] bg-gradient-to-b from-blue-500/10 via-indigo-500/5 to-transparent dark:from-blue-500/15 dark:via-violet-500/5 blur-3xl pointer-events-none" />

      <div className="relative max-w-6xl mx-auto px-4 sm:px-6 py-14 md:py-20">
        {/* Hero */}
        <div className="text-center max-w-3xl mx-auto animate-fade-in">
          <Badge tone="info" dot pulse className="px-3.5 py-1 tracking-[0.14em] uppercase">
            Samanvay AI • Spring Boot Microservices
          </Badge>
          <h1 className="mt-6 text-4xl sm:text-5xl md:text-6xl font-extrabold tracking-tight text-[#0f2140] dark:text-white leading-[1.08]">
            One intelligent gateway for{" "}
            <span className="text-transparent bg-clip-text bg-gradient-to-r from-blue-600 to-indigo-600 dark:from-blue-400 dark:to-violet-400">
              government services.
            </span>
          </h1>
          <p className="mt-5 text-base sm:text-lg text-slate-600 dark:text-slate-300 max-w-2xl mx-auto leading-relaxed">
            Describe what you need in plain language or by voice. Samanvay coordinates identity,
            documents, eligibility, and grounded policy guidance—with full human approval before submission.
          </p>

          <div className="mt-7 flex flex-wrap items-center justify-center gap-2">
            {PLATFORM_PILLS.map((pill) => (
              <span
                key={pill.label}
                className="inline-flex items-center gap-1.5 px-3 py-1.5 rounded-full text-xs font-medium bg-white/90 dark:bg-night-surface/90 border border-slate-200 dark:border-night-border text-slate-700 dark:text-slate-200 shadow-sm"
              >
                <pill.icon size={13} className="text-blue-600 dark:text-blue-400" />
                {pill.label}
              </span>
            ))}
          </div>
        </div>

        {/* Portal selector cards */}
        <div className="grid md:grid-cols-2 gap-6 mt-12 max-w-4xl mx-auto">
          <div className="group bg-white dark:bg-night-surface border border-slate-200/90 dark:border-night-border rounded-3xl p-7 sm:p-8 shadow-soft hover:shadow-glow transition-all duration-300 flex flex-col">
            <div className="flex items-center justify-between">
              <div className="w-12 h-12 rounded-2xl bg-gradient-to-br from-[#0f2140] to-blue-700 text-white flex items-center justify-center shadow-sm">
                <MessagesSquare size={22} />
              </div>
              <Badge tone="success" dot>Citizen Facing</Badge>
            </div>
            <h2 className="mt-5 text-2xl font-bold tracking-tight text-[#0f2140] dark:text-white">
              Citizen Portal
            </h2>
            <p className="mt-2 text-sm text-slate-600 dark:text-slate-300 leading-relaxed">
              A calm, conversational assistant that guides citizens through certificates, address updates, schemes, and document checks.
            </p>
            <ul className="mt-5 space-y-2.5 text-xs text-slate-600 dark:text-slate-300 flex-1">
              {[
                "Text & local Whisper voice requests with audio read-aloud",
                "Live step-by-step execution stream (SSE) & review-before-submit",
                "Drag-and-drop document verification & PDF knowledge search",
              ].map((item) => (
                <li key={item} className="flex items-start gap-2">
                  <CheckCircle2 size={15} className="text-emerald-500 shrink-0 mt-0.5" />
                  <span>{item}</span>
                </li>
              ))}
            </ul>
            <Link
              to="/citizen"
              className="mt-7 inline-flex items-center justify-center gap-2 bg-[#0f2140] dark:bg-blue-600 text-white px-5 py-3.5 rounded-xl text-sm font-semibold hover:bg-[#1a3a5c] dark:hover:bg-blue-500 transition-all shadow-sm group-hover:gap-3 focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-blue-500"
            >
              Enter Citizen Portal
              <ArrowRight size={16} />
            </Link>
          </div>

          <div className="group bg-white dark:bg-night-surface border border-slate-200/90 dark:border-night-border rounded-3xl p-7 sm:p-8 shadow-soft hover:shadow-md hover:border-violet-300 dark:hover:border-violet-700 transition-all duration-300 flex flex-col">
            <div className="flex items-center justify-between">
              <div className="w-12 h-12 rounded-2xl bg-gradient-to-br from-violet-700 to-indigo-600 text-white flex items-center justify-center shadow-sm">
                <ShieldCheck size={22} />
              </div>
              <Badge tone="admin" dot>Observability</Badge>
            </div>
            <h2 className="mt-5 text-2xl font-bold tracking-tight text-[#0f2140] dark:text-white">
              Admin Console
            </h2>
            <p className="mt-2 text-sm text-slate-600 dark:text-slate-300 leading-relaxed">
              Real-time observability over the orchestration engine, specialist agents, MCP tool calls, RAG vector store, and service health.
            </p>
            <ul className="mt-5 space-y-2.5 text-xs text-slate-600 dark:text-slate-300 flex-1">
              {[
                "Live request trace viewer with raw SSE technical event stream",
                "Agent, MCP Tool & simulated Government Connector telemetry",
                "Microservices health monitor & PDF RAG pipeline management",
              ].map((item) => (
                <li key={item} className="flex items-start gap-2">
                  <Activity size={15} className="text-violet-500 shrink-0 mt-0.5" />
                  <span>{item}</span>
                </li>
              ))}
            </ul>
            <Link
              to="/admin"
              className="mt-7 inline-flex items-center justify-center gap-2 bg-violet-700 dark:bg-violet-600 text-white px-5 py-3.5 rounded-xl text-sm font-semibold hover:bg-violet-800 dark:hover:bg-violet-500 transition-all shadow-sm group-hover:gap-3 focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-violet-500"
            >
              Open Admin Console
              <ArrowRight size={16} />
            </Link>
          </div>
        </div>

        {/* How it works strip */}
        <div className="mt-16 max-w-4xl mx-auto">
          <div className="text-center text-xs font-bold uppercase tracking-[0.18em] text-slate-400 dark:text-slate-500 mb-5">
            How Coordination Works
          </div>
          <div className="grid sm:grid-cols-3 gap-4">
            {[
              { step: "01", title: "Ask Naturally", desc: "Type or speak a multi-service goal in plain language." },
              { step: "02", title: "Agents Coordinate", desc: "Identity, docs, RAG, and eligibility run in sequence via MCP." },
              { step: "03", title: "Review & Approve", desc: "Verify prepared details once, approve, and track in real time." },
            ].map((s) => (
              <div
                key={s.step}
                className="bg-white/70 dark:bg-night-surface/70 border border-slate-200/70 dark:border-night-border rounded-2xl p-5"
              >
                <div className="inline-flex items-center gap-2 text-xs font-mono font-bold text-blue-600 dark:text-blue-400">
                  <Sparkles size={12} />
                  STEP {s.step}
                </div>
                <div className="font-bold text-sm mt-2 text-[#0f2140] dark:text-white">{s.title}</div>
                <p className="text-xs text-slate-500 dark:text-slate-400 mt-1 leading-relaxed">{s.desc}</p>
              </div>
            ))}
          </div>
        </div>
      </div>
    </div>
  )
}
