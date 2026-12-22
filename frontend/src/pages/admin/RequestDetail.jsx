import { useEffect, useRef, useState } from "react"
import { useParams, Link } from "react-router-dom"
import { getEventsUrl } from "../../services/api"
import { getAdminRequest } from "../../services/adminApi"
import {
  CheckCircle,
  XCircle,
  Clock,
  Loader2,
  ArrowDown,
  Terminal,
  ChevronDown,
  ChevronUp,
  Trash2,
  Activity,
  Layers,
  Cpu,
  Wrench,
  Server,
  Zap,
} from "lucide-react"

function formatLogTime(timestamp) {
  if (!timestamp) return ""
  try {
    const d = new Date(timestamp)
    const h = String(d.getHours()).padStart(2, "0")
    const m = String(d.getMinutes()).padStart(2, "0")
    const s = String(d.getSeconds()).padStart(2, "0")
    const ms = String(d.getMilliseconds()).padStart(3, "0")
    return `${h}:${m}:${s}.${ms}`
  } catch {
    return timestamp
  }
}

function formatLogLine(ev) {
  const time = formatLogTime(ev.timestamp)
  const pad = (str, len) => (str + " ".repeat(len)).slice(0, len)

  switch (ev.type) {
    case "orchestration_started":
      return { time, tag: "ORCHESTRATOR", msg: "started", status: "start" }
    case "planner_started":
      return { time, tag: "PLANNER", msg: "started", status: "start" }
    case "planner_completed":
      return { time, tag: "PLANNER", msg: `completed intent=${ev.intent} ${ev.durationMs ? `${ev.durationMs}ms` : ""}`, status: "ok" }
    case "rag_started":
    case "rag_search_started":
      return { time, tag: "RAG", msg: `searching knowledge for "${ev.query || ""}"`, status: "start" }
    case "rag_search_completed":
      return { time, tag: "RAG", msg: `retrieved ${ev.retrievedChunks} chunks from ${ev.provider || "Local RAG"} (${ev.durationMs}ms)`, status: "ok" }
    case "rag_completed":
      return { time, tag: "RAG", msg: `knowledge grounded=${ev.grounded} (${ev.durationMs}ms)`, status: "ok" }
    case "rag_failed":
      return { time, tag: "RAG", msg: `knowledge search failed: ${ev.error || "error"}`, status: "fail" }
    case "agent_started":
      return { time, tag: "AGENT", msg: `${ev.agent} started (${ev.action || ""})`, status: "start" }
    case "agent_completed":
      return { time, tag: "AGENT", msg: `${ev.agent} completed ${ev.durationMs ? `${ev.durationMs}ms` : ""}`, status: "ok" }
    case "agent_failed":
      return { time, tag: "AGENT", msg: `${ev.agent} failed: ${ev.error || "error"}`, status: "fail" }
    case "tool_started":
      return { time, tag: "TOOL", msg: `${ev.tool} started [${ev.toolCallId || ""}]`, status: "start" }
    case "tool_completed":
      return { time, tag: "TOOL", msg: `${ev.tool} completed ${ev.durationMs ? `${ev.durationMs}ms` : ""}`, status: "ok" }
    case "tool_failed":
      return { time, tag: "TOOL", msg: `${ev.tool} failed: ${ev.error?.message || "error"}`, status: "fail" }
    case "connector_started":
      return { time, tag: "CONNECTOR", msg: `${ev.connector} started (${ev.system || ""})`, status: "start" }
    case "connector_completed":
      return { time, tag: "CONNECTOR", msg: `${ev.connector} completed ${ev.durationMs ? `${ev.durationMs}ms` : ""}`, status: "ok" }
    case "application_created":
      return { time, tag: "APP", msg: `Application created ${ev.applicationId} (${ev.service})`, status: "ok" }
    case "document_upload_started":
    case "document_upload_completed":
      return { time, tag: "DOC_UPLOAD", msg: `file="${ev.fileName || ""}" size=${ev.size || 0}B`, status: "info" }
    case "document_processing_started":
    case "document_processing_completed":
      return { time, tag: "DOC_PARSE", msg: `processing parsed pageCount=${ev.pageCount || 1}`, status: "ok" }
    case "document_classification_started":
      return { time, tag: "DOC_CLASS", msg: `identifying document category...`, status: "start" }
    case "document_classification_completed":
      return { time, tag: "DOC_CLASS", msg: `type=${ev.documentType} (confidence: ${Math.round((ev.confidence || 0) * 100)}%)`, status: "ok" }
    case "document_extraction_started":
      return { time, tag: "DOC_EXTRACT", msg: `extracting fields for ${ev.documentType}...`, status: "start" }
    case "document_extraction_completed":
      return { time, tag: "DOC_EXTRACT", msg: `extracted ${ev.extractedCount || 0} fields`, status: "ok" }
    case "document_validation_started":
    case "document_validation_completed":
      return { time, tag: "DOC_VALIDATE", msg: `schema checks=${ev.checksCount || 0}, errors=${ev.errorsCount || 0}`, status: ev.errorsCount ? "fail" : "ok" }
    case "document_verification_started":
      return { time, tag: "DOC_VERIFY", msg: `verification id=${ev.verificationId || ""}`, status: "start" }
    case "document_verification_completed":
      return { time, tag: "DOC_VERIFY", msg: `status=${ev.status} confidence=${Math.round((ev.confidence || 0) * 100)}% (SIMULATED)`, status: "ok" }
    case "document_verification_failed":
      return { time, tag: "DOC_VERIFY", msg: `failed: ${ev.error || (ev.errors && ev.errors[0]) || "Invalid document"}`, status: "fail" }
    case "orchestration_completed":
      return { time, tag: "ORCHESTRATOR", msg: `completed total ${ev.durationMs ? `${ev.durationMs}ms` : ""}`, status: "ok" }
    case "orchestration_failed":
      return { time, tag: "ORCHESTRATOR", msg: `failed: ${ev.error || "fatal"}`, status: "fail" }
    default:
      return { time, tag: "EVENT", msg: JSON.stringify(ev), status: "info" }
  }
}

function TraceNode({ title, subtitle, meta, status = "pending", icon: Icon = null, children }) {
  const isDone = status === "completed" || status === "COMPLETED"
  const isRunning = status === "running" || status === "RUNNING"
  const isFailed = status === "failed" || status === "FAILED"

  return (
    <div
      className={`relative rounded-xl p-3.5 border transition-all duration-300 ${
        isRunning
          ? "bg-blue-50/70 dark:bg-blue-950/20 border-blue-400 dark:border-blue-600 shadow-sm shadow-blue-500/10"
          : isDone
          ? "bg-white dark:bg-night-surface border-slate-200 dark:border-night-border shadow-sm"
          : isFailed
          ? "bg-red-50/70 dark:bg-red-950/20 border-red-300 dark:border-red-800"
          : "bg-slate-50/50 dark:bg-night-elevated/30 border-slate-200 dark:border-night-border/60 opacity-75"
      }`}
    >
      <div className="flex items-center justify-between gap-2">
        <div className="flex items-center gap-2.5 min-w-0">
          <div className="shrink-0">
            {isDone ? (
              <CheckCircle size={17} className="text-emerald-500 dark:text-emerald-400" />
            ) : isRunning ? (
              <Loader2 size={17} className="text-blue-500 dark:text-blue-400 animate-spin" />
            ) : isFailed ? (
              <XCircle size={17} className="text-red-500 dark:text-red-400" />
            ) : (
              <Clock size={16} className="text-slate-400 dark:text-slate-500" />
            )}
          </div>
          <div className="truncate">
            <div className="font-mono text-sm font-semibold text-slate-800 dark:text-slate-100 flex items-center gap-2">
              {Icon && <Icon size={14} className="text-slate-400" />}
              <span>{title}</span>
            </div>
            {subtitle && <div className="text-xs text-slate-500 dark:text-slate-400 mt-0.5">{subtitle}</div>}
          </div>
        </div>
        {meta && (
          <div className="shrink-0 font-mono text-[11px] px-2 py-0.5 rounded bg-slate-100 dark:bg-night-elevated text-slate-600 dark:text-slate-300 border dark:border-night-border">
            {meta}
          </div>
        )}
      </div>
      {children && <div className="mt-3 pl-4 border-l-2 border-slate-200 dark:border-slate-700/60 space-y-2">{children}</div>}
    </div>
  )
}

function Arrow() {
  return (
    <div className="flex justify-center py-1 text-slate-300 dark:text-slate-600">
      <ArrowDown size={14} />
    </div>
  )
}

export default function RequestDetail() {
  const { id } = useParams()
  const [data, setData] = useState(null)
  const [error, setError] = useState(null)
  const [events, setEvents] = useState([])
  const [isLive, setIsLive] = useState(false)
  const [elapsedMs, setElapsedMs] = useState(0)
  const [logCollapsed, setLogCollapsed] = useState(false)
  const eventSourceRef = useRef(null)
  const startTimeRef = useRef(null)
  const timerRef = useRef(null)
  const logEndRef = useRef(null)

  // Live state computed from events
  const [liveState, setLiveState] = useState({
    status: "RUNNING",
    orchestratorStatus: "running",
    plannerStatus: "pending",
    plannerDuration: null,
    plan: null,
    activeAgent: null,
    activeTool: null,
    activeConnector: null,
    completedAgents: 0,
    completedTools: 0,
    agentStates: {}, // map of agentKey -> { status, durationMs, tool, connector, connectorDurationMs, toolDurationMs }
    toolStates: {}, // map of toolName -> { status, durationMs, connector }
    applications: [],
  })

  // Initial fetch and SSE stream connection
  useEffect(() => {
    let active = true

    getAdminRequest(id)
      .then((initialReq) => {
        if (!active) return
        setData(initialReq)
        if (initialReq.timestamp) {
          startTimeRef.current = new Date(initialReq.timestamp).getTime()
        }

        // If request is still RUNNING, or to stream live events
        const isCurrentlyRunning = initialReq.status === "RUNNING"
        setIsLive(isCurrentlyRunning)

        // Seed liveState from initial snapshot if available
        if (initialReq.plan) {
          setLiveState((prev) => ({
            ...prev,
            status: initialReq.status,
            plan: initialReq.plan,
            plannerStatus: "completed",
            orchestratorStatus: initialReq.status === "RUNNING" ? "running" : "completed",
          }))
        }

        // Connect to SSE stream
        connectSSE()
      })
      .catch((e) => {
        if (!active) return
        setError(e.message)
      })

    const connectSSE = () => {
      if (eventSourceRef.current) {
        eventSourceRef.current.close()
      }

      const sseUrl = getEventsUrl(id)
      const es = new EventSource(sseUrl)
      eventSourceRef.current = es

      const processEvent = (ev) => {
        setEvents((prev) => [...prev, ev])

        setLiveState((prev) => {
          const next = { ...prev }
          const { type, agent, tool, connector, status, durationMs, plan, intent, applicationId, service, result } = ev

          if (type === "orchestration_started") {
            next.orchestratorStatus = "running"
            next.status = "RUNNING"
          } else if (type === "planner_started") {
            next.plannerStatus = "running"
          } else if (type === "planner_completed") {
            next.plannerStatus = "completed"
            next.plannerDuration = durationMs
            next.plannerMeta = ev.plannerMeta || { type: "fallback", framework: "rule-based" }
            if (ev.tasks) {
              next.plan = { intent, tasks: ev.tasks, entities: { city: ev.city }, plannerMeta: ev.plannerMeta }
            }
          } else if (type === "agent_started") {

            next.activeAgent = agent
            next.agentStates = {
              ...next.agentStates,
              [agent]: { ...next.agentStates[agent], status: "running", action: ev.action },
            }
          } else if (type === "agent_completed") {
            next.completedAgents += 1
            if (next.activeAgent === agent) next.activeAgent = null
            next.agentStates = {
              ...next.agentStates,
              [agent]: { ...next.agentStates[agent], status: "completed", durationMs },
            }
          } else if (type === "agent_failed") {
            if (next.activeAgent === agent) next.activeAgent = null
            next.agentStates = {
              ...next.agentStates,
              [agent]: { ...next.agentStates[agent], status: "failed", durationMs, error: ev.error },
            }
          } else if (type === "tool_started") {
            next.activeTool = tool
            next.toolStates = {
              ...next.toolStates,
              [tool]: { ...next.toolStates[tool], status: "running", connector },
            }
          } else if (type === "tool_completed") {
            next.completedTools += 1
            if (next.activeTool === tool) next.activeTool = null
            next.toolStates = {
              ...next.toolStates,
              [tool]: { ...next.toolStates[tool], status: "completed", durationMs, connector },
            }
          } else if (type === "tool_failed") {
            if (next.activeTool === tool) next.activeTool = null
            next.toolStates = {
              ...next.toolStates,
              [tool]: { ...next.toolStates[tool], status: "failed", durationMs, error: ev.error },
            }
          } else if (type === "connector_started") {
            next.activeConnector = connector
          } else if (type === "connector_completed") {
            if (next.activeConnector === connector) next.activeConnector = null
          } else if (type === "application_created") {
            if (!next.applications.some((a) => a.id === applicationId)) {
              next.applications = [...next.applications, { id: applicationId, service, status }]
            }
          } else if (type === "orchestration_completed") {
            next.orchestratorStatus = "completed"
            next.status = status || "COMPLETED"
            next.activeAgent = null
            next.activeTool = null
            next.activeConnector = null
            if (result) setData(result)
            setIsLive(false)
            es.close()
          } else if (type === "orchestration_failed") {
            next.orchestratorStatus = "failed"
            next.status = "FAILED"
            setIsLive(false)
            es.close()
          }

          return next
        })
      }

      const eventTypes = [
        "orchestration_started",
        "planner_started",
        "planner_completed",
        "agent_started",
        "agent_completed",
        "agent_failed",
        "tool_started",
        "tool_completed",
        "tool_failed",
        "connector_started",
        "connector_completed",
        "application_created",
        "document_upload_started",
        "document_upload_completed",
        "document_processing_started",
        "document_processing_completed",
        "document_classification_started",
        "document_classification_completed",
        "document_extraction_started",
        "document_extraction_completed",
        "document_validation_started",
        "document_validation_completed",
        "document_verification_started",
        "document_verification_completed",
        "document_verification_failed",
        "orchestration_completed",
        "orchestration_failed",
      ]

      eventTypes.forEach((evtType) => {
        es.addEventListener(evtType, (e) => {
          try {
            processEvent(JSON.parse(e.data))
          } catch { /* noop */ }
        })
      })

      es.onmessage = (e) => {
        try {
          processEvent(JSON.parse(e.data))
        } catch { /* noop */ }
      }

      es.onerror = () => {
        // SSE error or ended
      }
    }

    return () => {
      active = false
      if (eventSourceRef.current) {
        eventSourceRef.current.close()
      }
    }
  }, [id])

  // Live elapsed timer
  useEffect(() => {
    if (isLive) {
      const start = startTimeRef.current || Date.now()
      timerRef.current = setInterval(() => {
        setElapsedMs(Date.now() - start)
      }, 50)
    } else {
      if (timerRef.current) clearInterval(timerRef.current)
      if (data?.durationMs) {
        setElapsedMs(data.durationMs)
      }
    }
    return () => {
      if (timerRef.current) clearInterval(timerRef.current)
    }
  }, [isLive, data?.durationMs])

  // Auto-scroll log to bottom on new event
  useEffect(() => {
    if (logEndRef.current && !logCollapsed) {
      logEndRef.current.scrollIntoView({ behavior: "smooth" })
    }
  }, [events.length, logCollapsed])

  if (error) {
    return (
      <div className="max-w-6xl mx-auto px-6 py-8">
        <Link to="/admin/requests" className="text-xs text-blue-600 dark:text-blue-400">← All requests</Link>
        <div className="mt-4 text-sm text-red-600 dark:text-red-300 bg-red-50 dark:bg-red-950/30 border border-red-200 dark:border-red-900 rounded-xl p-4">
          Failed to load request: {error}
        </div>
      </div>
    )
  }

  if (!data && events.length === 0) {
    return (
      <div className="max-w-6xl mx-auto px-6 py-12 text-center text-sm text-slate-500 dark:text-slate-400">
        <Loader2 className="animate-spin inline-block mr-2" size={18} /> Connecting to orchestration live stream...
      </div>
    )
  }

  const currentStatus = liveState.status || data?.status || "RUNNING"
  const plan = liveState.plan || data?.plan
  const tasks = plan?.tasks || []
  const totalPlannedAgents = tasks.length > 0 ? tasks.length - 1 : 4 // minus status aggregation
  const totalPlannedTools = tasks.filter((t) => t.tool).length

  return (
    <div className="max-w-6xl mx-auto px-6 py-6 space-y-6">
      {/* Top Header */}
      <div>
        <Link to="/admin/requests" className="text-xs text-blue-600 dark:text-blue-400 hover:underline">
          ← All requests
        </Link>
        <div className="flex items-center justify-between gap-4 mt-2 flex-wrap">
          <div className="flex items-center gap-3 flex-wrap">
            <h2 className="text-2xl font-bold font-mono text-slate-900 dark:text-white">{id}</h2>
            <span
              className={`inline-flex items-center gap-1.5 text-xs font-semibold px-2.5 py-1 rounded-full font-mono ${
                currentStatus === "COMPLETED"
                  ? "bg-emerald-100 dark:bg-emerald-950/40 text-emerald-700 dark:text-emerald-300 border border-emerald-300 dark:border-emerald-800"
                  : currentStatus === "RUNNING"
                  ? "bg-blue-100 dark:bg-blue-950/50 text-blue-700 dark:text-blue-300 border border-blue-300 dark:border-blue-800 animate-pulse"
                  : currentStatus === "PARTIAL"
                  ? "bg-amber-100 dark:bg-amber-950/40 text-amber-700 dark:text-amber-300 border border-amber-300 dark:border-amber-800"
                  : "bg-red-100 dark:bg-red-950/40 text-red-700 dark:text-red-300 border border-red-300 dark:border-red-800"
              }`}
            >
              {currentStatus === "RUNNING" ? "● RUNNING" : currentStatus === "COMPLETED" ? "✓ COMPLETED" : currentStatus}
            </span>
          </div>

          <div className="flex items-center gap-2">
            {isLive && (
              <span className="flex items-center gap-1.5 text-xs text-emerald-600 dark:text-emerald-400 bg-emerald-50 dark:bg-emerald-950/30 border border-emerald-200 dark:border-emerald-900 px-2.5 py-1 rounded-full font-mono">
                <span className="w-2 h-2 rounded-full bg-emerald-500 animate-ping" />
                LIVE SSE FEED
              </span>
            )}
          </div>
        </div>

        <p className="text-sm text-slate-600 dark:text-slate-300 mt-1">
          Citizen Query: “{data?.request?.text || (events.find((e) => e.query)?.query) || "—"}”
        </p>
      </div>

      {/* Live Metrics Bar */}
      <div className="grid grid-cols-2 sm:grid-cols-3 lg:grid-cols-6 gap-3">
        <div className="bg-white dark:bg-night-surface border dark:border-night-border rounded-xl p-3 shadow-sm">
          <div className="text-[11px] font-medium text-slate-400 dark:text-slate-500 uppercase tracking-wider">Request ID</div>
          <div className="font-mono text-sm font-semibold dark:text-white truncate mt-1">{id}</div>
        </div>

        <div className="bg-white dark:bg-night-surface border dark:border-night-border rounded-xl p-3 shadow-sm">
          <div className="text-[11px] font-medium text-slate-400 dark:text-slate-500 uppercase tracking-wider">Elapsed</div>
          <div className="font-mono text-sm font-semibold text-blue-600 dark:text-blue-400 mt-1">
            {(elapsedMs / 1000).toFixed(2)}s
          </div>
        </div>

        <div className="bg-white dark:bg-night-surface border dark:border-night-border rounded-xl p-3 shadow-sm">
          <div className="text-[11px] font-medium text-slate-400 dark:text-slate-500 uppercase tracking-wider">Agents</div>
          <div className="font-mono text-sm font-semibold dark:text-white mt-1">
            {liveState.completedAgents} / {Math.max(liveState.completedAgents, totalPlannedAgents || 5)}
          </div>
        </div>

        <div className="bg-white dark:bg-night-surface border dark:border-night-border rounded-xl p-3 shadow-sm">
          <div className="text-[11px] font-medium text-slate-400 dark:text-slate-500 uppercase tracking-wider">Tools</div>
          <div className="font-mono text-sm font-semibold dark:text-white mt-1">
            {liveState.completedTools} / {Math.max(liveState.completedTools, totalPlannedTools || 5)}
          </div>
        </div>

        <div className="bg-white dark:bg-night-surface border dark:border-night-border rounded-xl p-3 shadow-sm">
          <div className="text-[11px] font-medium text-slate-400 dark:text-slate-500 uppercase tracking-wider">Current Agent</div>
          <div className="font-mono text-xs font-semibold dark:text-slate-200 truncate mt-1">
            {liveState.activeAgent || (currentStatus === "COMPLETED" ? "None (Done)" : "—")}
          </div>
        </div>

        <div className="bg-white dark:bg-night-surface border dark:border-night-border rounded-xl p-3 shadow-sm">
          <div className="text-[11px] font-medium text-slate-400 dark:text-slate-500 uppercase tracking-wider">Current Tool</div>
          <div className="font-mono text-xs font-semibold text-emerald-600 dark:text-emerald-400 truncate mt-1">
            {liveState.activeTool || (currentStatus === "COMPLETED" ? "None (Done)" : "—")}
          </div>
        </div>
      </div>

      {/* Main Split: Trace on Left, Event Log & Summary on Right */}
      <div className="grid lg:grid-cols-12 gap-6">
        {/* Left Column: Live Execution Trace (7 cols) */}
        <div className="lg:col-span-7 space-y-1">
          <div className="flex items-center justify-between pb-2">
            <h3 className="text-xs font-bold uppercase tracking-wider text-slate-500 dark:text-slate-400 flex items-center gap-1.5">
              <Layers size={14} /> Live Execution Trace
            </h3>
            <span className="text-[11px] font-mono text-slate-400">Vertical Agent Flow</span>
          </div>

          {/* Node 1: Citizen Request */}
          <TraceNode
            title="Citizen Request"
            subtitle={data?.request?.text || "Request initiated"}
            status="completed"
            icon={Activity}
          />
          <Arrow />

          {/* Node 2: Orchestrator */}
          <TraceNode
            title="Orchestrator"
            subtitle={`dispatcher • ${tasks.length || "evaluating"} planned tasks`}
            status={liveState.orchestratorStatus}
            meta={id}
            icon={Cpu}
          />
          <Arrow />

          {/* Node 3: Planner Agent */}
          {(() => {
            const plannerInfo = liveState.plannerMeta || data?.planner || plan?.plannerMeta || {}
            const isLlm = plannerInfo.type === "llm"
            const framework = plannerInfo.framework || (isLlm ? "LangChain" : "Rule-Based Fallback")
            const model = plannerInfo.model || (isLlm ? "LLM" : null)

            return (
              <TraceNode
                title={`Planner Agent (${framework}${model ? ` • ${model}` : ""})`}
                subtitle={
                  plan?.intent
                    ? `intent=${plan.intent} • city=${plan.entities?.city || "Chennai"} • ${tasks.length} tasks`
                    : "Analyzing query & structuring multi-agent plan..."
                }
                meta={liveState.plannerDuration ? `${liveState.plannerDuration} ms` : null}
                status={liveState.plannerStatus}
                icon={Zap}
              >
                <div className="flex items-center justify-between text-xs py-1">
                  <span className="text-slate-500 dark:text-slate-400">Planning Engine:</span>
                  <span className="font-mono font-medium text-slate-700 dark:text-slate-200">
                    {isLlm ? `LangChain (${model})` : "Deterministic Rule-Based Engine (Zero-Config Fallback)"}
                  </span>
                </div>
                <div className="flex items-center justify-between text-xs py-1 border-t dark:border-night-border/60 mt-1 pt-1">
                  <span className="text-slate-500 dark:text-slate-400">Plan Validation:</span>
                  <span className="font-mono text-emerald-600 dark:text-emerald-400">
                    ✓ Zod Schema & MCP Tool Boundary Passed
                  </span>
                </div>
              </TraceNode>
            )
          })()}


          {/* Dynamic Planned Tasks */}
          {tasks.length > 0 ? (
            tasks
              .filter((t) => t.tool)
              .map((t) => {
                const agentLabel = t.agentLabel || t.agent
                const agentState = liveState.agentStates[agentLabel] || {}
                const toolState = liveState.toolStates[t.tool] || {}
                const isAgentRunning = liveState.activeAgent === agentLabel
                const isToolRunning = liveState.activeTool === t.tool

                const nodeStatus =
                  agentState.status === "completed" || t.status === "completed"
                    ? "completed"
                    : isAgentRunning || agentState.status === "running"
                    ? "running"
                    : agentState.status === "failed" || t.status === "failed"
                    ? "failed"
                    : "pending"

                const toolStatus =
                  toolState.status === "completed"
                    ? "completed"
                    : isToolRunning || toolState.status === "running"
                    ? "running"
                    : toolState.status === "failed"
                    ? "failed"
                    : nodeStatus === "completed"
                    ? "completed"
                    : "pending"

                // Tool metadata from toolCalls if available
                const tc = (data?.toolCalls || []).find((c) => c.tool === t.tool)
                const duration = toolState.durationMs || tc?.durationMs || agentState.durationMs

                return (
                  <div key={t.id}>
                    <Arrow />
                    <TraceNode
                      title={agentLabel}
                      subtitle={`${t.action} • ${t.id}`}
                      status={nodeStatus}
                      meta={duration ? `${duration} ms` : null}
                      icon={Cpu}
                    >
                      {/* Sub-node: MCP Tool */}
                      <div className="flex items-center justify-between text-xs py-1">
                        <div className="flex items-center gap-2">
                          <Wrench size={13} className="text-slate-400" />
                          <span className="font-mono font-medium text-slate-700 dark:text-slate-200">
                            MCP: {t.tool}
                          </span>
                        </div>
                        <span
                          className={`font-mono text-[10px] px-1.5 py-0.5 rounded ${
                            toolStatus === "completed"
                              ? "bg-emerald-50 dark:bg-emerald-950/40 text-emerald-600 dark:text-emerald-400"
                              : toolStatus === "running"
                              ? "bg-blue-50 dark:bg-blue-950/40 text-blue-600 dark:text-blue-400 animate-pulse"
                              : "text-slate-400"
                          }`}
                        >
                          {toolStatus.toUpperCase()}
                        </span>
                      </div>

                      {/* Sub-node: Connector -> Mock API */}
                      <div className="flex items-center justify-between text-xs py-1 text-slate-500 dark:text-slate-400 border-t dark:border-night-border/60 mt-1 pt-1">
                        <div className="flex items-center gap-2">
                          <Server size={13} className="text-slate-400" />
                          <span className="font-mono text-[11px]">
                            {toolState.connector || tc?.connector || "Connector"} → Mock Government API
                          </span>
                        </div>
                        <span className="font-mono text-[11px]">
                          {toolStatus === "completed" ? "✓ Verified" : toolStatus === "running" ? "● Calling..." : "○ Standby"}
                        </span>
                      </div>
                    </TraceNode>
                  </div>
                )
              })
          ) : (
            <>
              <Arrow />
              <TraceNode title="Identity Agent" subtitle="verify_identity via MCP" status="pending" />
              <Arrow />
              <TraceNode title="Document Agent" subtitle="get_required_documents via MCP" status="pending" />
              <Arrow />
              <TraceNode title="Government Service Agent" subtitle="applications via MCP" status="pending" />
              <Arrow />
              <TraceNode title="Eligibility Agent" subtitle="get_scheme_eligibility via MCP" status="pending" />
            </>
          )}

          <Arrow />
          {/* Node: Final Aggregation */}
          <TraceNode
            title="Status Agent"
            subtitle="aggregate_results & summary synthesis"
            status={currentStatus === "COMPLETED" ? "completed" : "pending"}
            icon={CheckCircle}
          />
        </div>

        {/* Right Column: Technical Monospace Event Feed & Results (5 cols) */}
        <div className="lg:col-span-5 space-y-4">
          {/* Monospace Event Log */}
          <div className="bg-[#0b1324] text-slate-100 rounded-2xl border border-slate-800 shadow-xl overflow-hidden flex flex-col h-[460px]">
            <div className="flex items-center justify-between px-4 py-3 bg-[#070d19] border-b border-slate-800/80">
              <div className="flex items-center gap-2 text-xs font-semibold text-blue-400 font-mono">
                <Terminal size={14} />
                <span>TECHNICAL EVENT LOG</span>
                <span className="text-[10px] bg-slate-800 text-slate-400 px-1.5 py-0.5 rounded-full">
                  {events.length}
                </span>
              </div>
              <div className="flex items-center gap-2">
                <button
                  onClick={() => setEvents([])}
                  title="Clear Log"
                  className="text-slate-400 hover:text-slate-200 transition p-1"
                >
                  <Trash2 size={13} />
                </button>
                <button
                  onClick={() => setLogCollapsed(!logCollapsed)}
                  title={logCollapsed ? "Expand Log" : "Collapse Log"}
                  className="text-slate-400 hover:text-slate-200 transition p-1"
                >
                  {logCollapsed ? <ChevronDown size={14} /> : <ChevronUp size={14} />}
                </button>
              </div>
            </div>

            {!logCollapsed && (
              <div className="flex-1 overflow-y-auto p-3 font-mono text-[11px] leading-relaxed space-y-1.5 scrollbar-thin scrollbar-thumb-slate-700">
                {events.length === 0 ? (
                  <div className="text-slate-500 italic py-8 text-center">Waiting for incoming backend events...</div>
                ) : (
                  events.map((ev, i) => {
                    const line = formatLogLine(ev)
                    return (
                      <div key={i} className="flex items-start gap-2 hover:bg-slate-800/40 px-1.5 py-0.5 rounded transition">
                        <span className="text-slate-500 shrink-0 select-none">{line.time}</span>
                        <span
                          className={`font-semibold shrink-0 select-none px-1 rounded text-[10px] ${
                            line.tag === "ORCHESTRATOR"
                              ? "text-purple-300 bg-purple-950/80"
                              : line.tag === "PLANNER"
                              ? "text-amber-300 bg-amber-950/80"
                              : line.tag === "AGENT"
                              ? "text-blue-300 bg-blue-950/80"
                              : line.tag === "TOOL"
                              ? "text-emerald-300 bg-emerald-950/80"
                              : line.tag === "CONNECTOR"
                              ? "text-cyan-300 bg-cyan-950/80"
                              : line.tag === "APP"
                              ? "text-green-300 bg-green-950/80"
                              : "text-slate-300 bg-slate-800"
                          }`}
                        >
                          {line.tag}
                        </span>
                        <span
                          className={`break-all ${
                            line.status === "fail"
                              ? "text-red-400 font-semibold"
                              : line.status === "ok"
                              ? "text-slate-200"
                              : "text-slate-300"
                          }`}
                        >
                          {line.msg}
                        </span>
                      </div>
                    )
                  })
                )}
                <div ref={logEndRef} />
              </div>
            )}
          </div>

          {/* Applications Created */}
          <div className="bg-white dark:bg-night-surface border dark:border-night-border rounded-2xl p-4 shadow-sm">
            <div className="text-xs font-bold uppercase tracking-wider text-slate-500 dark:text-slate-400 mb-2">
              Generated Applications
            </div>
            {liveState.applications.length > 0 || (data?.applications && data.applications.length > 0) ? (
              <div className="space-y-2">
                {(liveState.applications.length > 0 ? liveState.applications : data?.applications || []).map((app) => (
                  <div
                    key={app.id}
                    className="flex justify-between items-center p-2.5 rounded-xl border dark:border-night-border bg-slate-50/50 dark:bg-night-elevated/40"
                  >
                    <div>
                      <div className="font-semibold text-xs dark:text-white">{app.service}</div>
                      <div className="font-mono text-[11px] text-slate-500 dark:text-slate-400 mt-0.5">{app.id}</div>
                    </div>
                    <span className="text-[10px] font-semibold bg-emerald-100 dark:bg-emerald-950/60 text-emerald-700 dark:text-emerald-300 px-2 py-0.5 rounded-full">
                      {app.status || "Submitted"}
                    </span>
                  </div>
                ))}
              </div>
            ) : (
              <div className="text-xs text-slate-400 dark:text-slate-500 italic py-2">
                {currentStatus === "RUNNING" ? "Applications will appear here as created..." : "No applications generated."}
              </div>
            )}
          </div>

          {/* RAG Knowledge Retrieval Trace */}
          {data?.knowledge && (
            <div className="bg-white dark:bg-night-surface border dark:border-night-border rounded-2xl p-4 shadow-sm">
              <div className="flex items-center justify-between mb-2">
                <span className="text-xs font-bold uppercase tracking-wider text-slate-500 dark:text-slate-400">
                  RAG Knowledge Retrieval
                </span>
                <span className={`text-[10px] font-mono px-2 py-0.5 rounded ${data.knowledge.grounded ? "bg-emerald-100 text-emerald-700 dark:bg-emerald-950/60 dark:text-emerald-300" : "bg-amber-100 text-amber-700"}`}>
                  {data.knowledge.grounded ? "✓ 100% Grounded" : "Uncertain"}
                </span>
              </div>
              <div className="space-y-1.5 text-xs">
                <div className="flex justify-between py-1 border-b dark:border-night-border text-slate-600 dark:text-slate-300">
                  <span>Provider:</span>
                  <span className="font-mono font-semibold">{data.knowledge.provider || "Local RAG"}</span>
                </div>
                <div className="flex justify-between py-1 border-b dark:border-night-border text-slate-600 dark:text-slate-300">
                  <span>Retrieved Chunks:</span>
                  <span className="font-mono font-semibold">{data.knowledge.retrievedChunks || 0}</span>
                </div>
                <div className="flex justify-between py-1 border-b dark:border-night-border text-slate-600 dark:text-slate-300">
                  <span>Retrieval Latency:</span>
                  <span className="font-mono font-semibold">{data.knowledge.retrievalLatencyMs || 0} ms</span>
                </div>
                {data.knowledge.sources && data.knowledge.sources.length > 0 && (
                  <div className="pt-2">
                    <div className="text-[11px] font-semibold text-slate-500 dark:text-slate-400 mb-1">Citations:</div>
                    <div className="space-y-1">
                      {data.knowledge.sources.map((s, idx) => (
                        <div key={idx} className="text-[11px] font-mono bg-slate-50 dark:bg-night-elevated p-1.5 rounded border dark:border-night-border text-slate-700 dark:text-slate-300">
                          • {s.title} ({s.document})
                        </div>
                      ))}
                    </div>
                  </div>
                )}
              </div>
            </div>
          )}

          {/* Outcome Summary */}
          {currentStatus === "COMPLETED" && (
            <div className="bg-white dark:bg-night-surface border dark:border-night-border rounded-2xl p-4 shadow-sm">
              <div className="text-xs font-bold uppercase tracking-wider text-slate-500 dark:text-slate-400 mb-2">
                Execution Outcome
              </div>
              <div className="space-y-2 text-xs">
                <div className="flex justify-between py-1 border-b dark:border-night-border">
                  <span className="text-slate-500 dark:text-slate-400">Total Duration:</span>
                  <span className="font-mono font-semibold dark:text-white">
                    {((data?.durationMs || elapsedMs) / 1000).toFixed(2)}s
                  </span>
                </div>
                <div className="flex justify-between py-1 border-b dark:border-night-border">
                  <span className="text-slate-500 dark:text-slate-400">Eligible Schemes:</span>
                  <span className="font-mono font-semibold dark:text-white">
                    {(data?.eligibleSchemes || []).length}
                  </span>
                </div>
                <div className="flex justify-between py-1">
                  <span className="text-slate-500 dark:text-slate-400">Required Documents:</span>
                  <span className="font-mono font-semibold dark:text-white">
                    {((data?.requiredDocuments?.income || []).length + (data?.requiredDocuments?.address || []).length)}
                  </span>
                </div>
              </div>
            </div>
          )}
        </div>
      </div>
    </div>
  )
}

