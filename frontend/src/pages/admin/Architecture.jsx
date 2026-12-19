import { ArrowDown, Cpu, Database, FileCheck, Layers, Mic, Server, ShieldCheck, Sparkles } from "lucide-react"
import Badge from "../../components/ui/Badge"
import SectionHeader from "../../components/ui/SectionHeader"

function ArchNode({ icon: Icon, title, subtitle, port, tone = "slate" }) {
  const styles = {
    navy: "bg-[#0f2140] dark:bg-blue-600 text-white border-[#0f2140] dark:border-blue-500",
    violet: "bg-violet-50 dark:bg-violet-950/50 text-violet-900 dark:text-violet-200 border-violet-300 dark:border-violet-800",
    blue: "bg-blue-50 dark:bg-blue-950/40 text-blue-900 dark:text-blue-200 border-blue-200 dark:border-blue-800",
    emerald: "bg-emerald-50 dark:bg-emerald-950/40 text-emerald-900 dark:text-emerald-200 border-emerald-200 dark:border-emerald-800",
    teal: "bg-teal-50 dark:bg-teal-950/40 text-teal-900 dark:text-teal-200 border-teal-200 dark:border-teal-800",
    amber: "bg-amber-50 dark:bg-amber-950/40 text-amber-900 dark:text-amber-200 border-amber-200 dark:border-amber-800",
    slate: "bg-slate-50 dark:bg-night-elevated text-slate-800 dark:text-slate-100 border-slate-200 dark:border-night-border",
  }
  return (
    <div className={`border rounded-2xl px-4 py-3.5 text-left shadow-sm ${styles[tone] || styles.slate}`}>
      <div className="flex items-center justify-between gap-2">
        <div className="flex items-center gap-2 font-bold text-sm">
          {Icon && <Icon size={16} className="shrink-0" />}
          <span>{title}</span>
        </div>
        {port && (
          <span className="font-mono text-[10px] font-bold px-2 py-0.5 rounded-full bg-black/10 dark:bg-white/10">
            :{port}
          </span>
        )}
      </div>
      {subtitle && <div className="text-xs opacity-80 mt-1 leading-relaxed">{subtitle}</div>}
    </div>
  )
}

export default function AdminArchitecture() {
  return (
    <div className="max-w-6xl mx-auto px-4 sm:px-6 py-8 space-y-6">
      <SectionHeader
        eyebrow="Platform Blueprint"
        title="Spring Boot Microservices Architecture"
        description="Unified API Gateway routing requests across specialized Java Spring Boot services and local Python AI sidecars."
        actions={<Badge tone="info">Multi-Service Topology</Badge>}
      />

      <div className="bg-white dark:bg-night-surface border border-slate-200/80 dark:border-night-border rounded-3xl p-6 sm:p-8 shadow-soft space-y-5">
        {/* Top layers */}
        <div className="max-w-xl mx-auto space-y-2 text-center">
          <ArchNode
            icon={Sparkles}
            title="React + Vite + Tailwind Frontend"
            subtitle="Citizen Portal & Admin Console · Live SSE Streams · Voice UI"
            port="5173"
            tone="blue"
          />
          <div className="flex justify-center text-slate-300 dark:text-slate-600"><ArrowDown size={18} /></div>
          <ArchNode
            icon={Server}
            title="Spring Cloud API Gateway"
            subtitle="Single CORS-enabled entry point routing /api/** to internal services"
            port="3001"
            tone="navy"
          />
          <div className="flex justify-center text-slate-300 dark:text-slate-600"><ArrowDown size={18} /></div>
        </div>

        {/* Core microservices grid */}
        <div className="grid sm:grid-cols-2 lg:grid-cols-3 gap-4">
          <ArchNode
            icon={Cpu}
            title="Orchestrator Service"
            subtitle="AI Planner, Plan Validator, Human-in-the-Loop Approval & SSE Event Bus"
            port="8081"
            tone="violet"
          />
          <ArchNode
            icon={Layers}
            title="Gov Connector Service"
            subtitle="MCP Tool Registry + Identity, Revenue, Address & Welfare Mock APIs"
            port="8082"
            tone="amber"
          />
          <ArchNode
            icon={FileCheck}
            title="Document Service"
            subtitle="PDFBox parsing, synthetic fixture templates & verification checks"
            port="8083"
            tone="emerald"
          />
          <ArchNode
            icon={Database}
            title="RAG Service"
            subtitle="PDF upload, chunking, grounded search & citation builder"
            port="8084"
            tone="teal"
          />
          <ArchNode
            icon={Mic}
            title="Voice Service"
            subtitle="Proxies speech-to-text & offline text-to-speech synthesis"
            port="8085"
            tone="blue"
          />
          <ArchNode
            icon={ShieldCheck}
            title="Admin Service"
            subtitle="Aggregates agent metrics, tool stats, dashboard KPIs & health checks"
            port="8086"
            tone="violet"
          />
        </div>

        {/* Sidecars */}
        <div className="pt-4 border-t border-slate-100 dark:border-night-border">
          <div className="text-[11px] font-bold uppercase tracking-[0.16em] text-slate-400 dark:text-slate-500 text-center mb-4">
            Local AI Sidecars (Python)
          </div>
          <div className="grid sm:grid-cols-2 gap-4 max-w-2xl mx-auto">
            <ArchNode
              icon={Mic}
              title="Local Voice Server"
              subtitle="Whisper STT + Offline TTS engine (voice_server.py)"
              port="8001"
              tone="slate"
            />
            <ArchNode
              icon={Database}
              title="ChromaDB Vector Sidecar"
              subtitle="Local embedding & vector similarity store (chroma_server.py)"
              port="8002"
              tone="teal"
            />
          </div>
        </div>
      </div>

      <p className="text-center text-xs text-slate-400 dark:text-slate-500">
        All services start together via <code className="font-mono">start-all.ps1</code> or <code className="font-mono">start-samanvay.bat</code>
      </p>
    </div>
  )
}
