import { useEffect, useRef, useState } from "react"
import { useNavigate } from "react-router-dom"
import { orchestrate, getEventsUrl } from "../services/api"
import { CheckCircle, Loader2, Clock, FileText, ArrowRight, AlertCircle } from "lucide-react"

const CITIZEN_STEPS = [
  { key: "understand", label: "Understanding your request..." },
  { key: "verify", label: "Verifying your details..." },
  { key: "docs", label: "Checking required documents..." },
  { key: "process", label: "Processing your applications..." },
  { key: "schemes", label: "Checking available schemes..." },
  { key: "ready", label: "Preparing your results..." },
];

export default function Workspace(){
  const query = localStorage.getItem("samanvay_query") || "I moved to Chennai and want to update my address, apply for an income certificate and check what schemes I am eligible for.";
  const [loading, setLoading] = useState(true);
  const [data, setData] = useState(null);
  const [error, setError] = useState(null);
  const [stepStates, setStepStates] = useState({
    understand: "running",
    verify: "pending",
    docs: "pending",
    process: "pending",
    schemes: "pending",
    ready: "pending",
  });
  const [partialNotice, setPartialNotice] = useState(null);
  const eventSourceRef = useRef(null);
  const nav = useNavigate();

  const setStep = (key, status) => {
    setStepStates((prev) => ({ ...prev, [key]: status }));
  };

  const run = async () => {
    if (eventSourceRef.current) {
      eventSourceRef.current.close();
      eventSourceRef.current = null;
    }

    setLoading(true);
    setData(null);
    setError(null);
    setPartialNotice(null);
    setStepStates({
      understand: "running",
      verify: "pending",
      docs: "pending",
      process: "pending",
      schemes: "pending",
      ready: "pending",
    });

    try {
      const initRes = await orchestrate(query);
      const requestId = initRes.requestId;
      if (!requestId) throw new Error("No requestId returned from server");

      try {
        localStorage.setItem("samanvay_last_request", requestId);
      } catch { /* noop */ }

      // Connect to real Server-Sent Events stream
      const sseUrl = getEventsUrl(requestId);
      const es = new EventSource(sseUrl);
      eventSourceRef.current = es;

      const handleEvent = (eventObj) => {
        const { type, agent, status, result } = eventObj;

        if (type === "orchestration_started") {
          setStep("understand", "running");
        } else if (type === "planner_started") {
          setStep("understand", "running");
        } else if (type === "planner_completed") {
          setStepStates((prev) => ({ ...prev, understand: "completed", verify: "running" }));
        } else if (type === "agent_started") {
          if (agent === "Identity Agent") {
            setStepStates((prev) => ({ ...prev, understand: "completed", verify: "running" }));
          } else if (agent === "Document Agent") {
            setStepStates((prev) => ({ ...prev, verify: "completed", docs: "running" }));
          } else if (agent === "Government Service Agent") {
            setStepStates((prev) => ({ ...prev, docs: "completed", process: "running" }));
          } else if (agent === "Eligibility Agent") {
            setStepStates((prev) => ({ ...prev, process: "completed", schemes: "running" }));
          } else if (agent === "Status Agent") {
            setStepStates((prev) => ({ ...prev, schemes: "completed", ready: "running" }));
          }
        } else if (type === "agent_completed") {
          if (agent === "Identity Agent") {
            setStepStates((prev) => ({ ...prev, verify: "completed", docs: "running" }));
          } else if (agent === "Document Agent") {
            setStepStates((prev) => ({ ...prev, docs: "completed", process: "running" }));
          } else if (agent === "Government Service Agent") {
            setStepStates((prev) => ({ ...prev, process: "completed", schemes: "running" }));
          } else if (agent === "Eligibility Agent") {
            setStepStates((prev) => ({ ...prev, schemes: "completed", ready: "running" }));
          } else if (agent === "Status Agent") {
            setStepStates((prev) => ({ ...prev, ready: "completed" }));
          }
        } else if (type === "application_created") {
          setStepStates((prev) => ({ ...prev, process: "running" }));
        } else if (type === "agent_failed" || type === "tool_failed") {
          setPartialNotice("One service could not be completed right now. Your other requested services have been processed.");
        } else if (type === "orchestration_completed") {
          setStepStates({
            understand: "completed",
            verify: "completed",
            docs: "completed",
            process: "completed",
            schemes: "completed",
            ready: "completed",
          });
          setData(result || eventObj);
          setLoading(false);
          es.close();
        } else if (type === "orchestration_failed") {
          setError(eventObj.error || "Orchestration encountered an error");
          setLoading(false);
          es.close();
        }
      };

      // Listen on all custom SSE events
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
        "orchestration_completed",
        "orchestration_failed",
      ];

      eventTypes.forEach((evtType) => {
        es.addEventListener(evtType, (e) => {
          try {
            const parsed = JSON.parse(e.data);
            handleEvent(parsed);
          } catch (parseErr) {
            console.error("Failed to parse SSE event:", parseErr);
          }
        });
      });

      es.onmessage = (e) => {
        try {
          const parsed = JSON.parse(e.data);
          handleEvent(parsed);
        } catch { /* noop */ }
      };

      es.onerror = (err) => {
        console.error("SSE connection error:", err);
      };
    } catch (e) {
      setError(e.message || "Failed to start orchestration");
      setLoading(false);
    }
  };

  useEffect(() => {
    run();
    return () => {
      if (eventSourceRef.current) {
        eventSourceRef.current.close();
      }
    };
  }, []);

  const apps = data?.applications || [];
  const schemes = data?.eligibleSchemes || [];
  const incomeDocs = data?.requiredDocuments?.income || [];
  const addressDocs = data?.requiredDocuments?.address || [];
  const allDocs = [...incomeDocs, ...addressDocs];

  return (
    <div className="max-w-4xl mx-auto px-6 py-8">
      <h2 className="text-2xl font-bold text-[#0f2140] dark:text-white">Your Request</h2>
      <div className="mt-3 bg-white dark:bg-night-surface border dark:border-night-border rounded-2xl p-5 shadow-sm">
        <p className="text-sm bg-blue-50 dark:bg-night-elevated border border-blue-100 dark:border-night-border rounded-xl p-3 dark:text-slate-100">{query}</p>

        <div className="mt-5 space-y-3">
          {CITIZEN_STEPS.map((s) => {
            const st = stepStates[s.key] || "pending";
            const done = st === "completed";
            const running = st === "running";

            return (
              <div key={s.key} className="flex items-center gap-3 transition-colors duration-200">
                <div className={`w-8 h-8 rounded-full flex items-center justify-center transition-all ${done ? "bg-emerald-500 text-white" : running ? "bg-blue-500 text-white shadow-md shadow-blue-500/20" : "bg-slate-100 dark:bg-night-elevated text-slate-400 dark:text-slate-500"}`}>
                  {done ? <CheckCircle size={16} /> : running ? <Loader2 size={16} className="animate-spin" /> : <Clock size={14} />}
                </div>
                <div className={`text-sm ${done ? "text-slate-800 dark:text-slate-100 font-medium" : running ? "text-blue-600 dark:text-blue-400 font-medium" : "text-slate-400 dark:text-slate-500"}`}>
                  {s.label} {done ? "✓" : ""}
                </div>
              </div>
            );
          })}
        </div>

        {partialNotice && (
          <div className="mt-4 flex items-center gap-2 text-sm text-amber-700 dark:text-amber-300 bg-amber-50 dark:bg-amber-900/30 border border-amber-200 dark:border-amber-800 rounded-xl p-3">
            <AlertCircle size={16} className="shrink-0" />
            <span>{partialNotice}</span>
          </div>
        )}

        {error && (
          <div className="mt-4 text-sm text-red-700 dark:text-red-300 bg-red-50 dark:bg-red-900/30 border border-red-200 dark:border-red-800 rounded-xl p-3">
            Something went wrong: {error}
          </div>
        )}
      </div>

      {data && (
        <div className="mt-6">
          <h3 className="text-lg font-bold text-[#0f2140] dark:text-white">Your request has been coordinated</h3>
          <div className="grid md:grid-cols-2 gap-4 mt-3">
            {apps.map((a) => (
              <div key={a.id} className="bg-white dark:bg-night-surface border dark:border-night-border rounded-2xl p-5 shadow-sm">
                <div className="font-semibold dark:text-white">{a.service}</div>
                <span className="inline-block mt-1 text-xs bg-emerald-100 dark:bg-emerald-900/40 text-emerald-700 dark:text-emerald-300 px-2 py-0.5 rounded-full font-medium">{a.status}</span>
                <div className="text-xs text-slate-500 dark:text-slate-400 mt-2">Application ID</div>
                <div className="font-mono text-sm dark:text-slate-100">{a.id}</div>
              </div>
            ))}
            {schemes.length > 0 && (
              <div className="bg-white dark:bg-night-surface border dark:border-night-border rounded-2xl p-5 shadow-sm">
                <div className="font-semibold dark:text-white">Government Schemes</div>
                <div className="text-sm text-slate-600 dark:text-slate-300 mt-1">{schemes.length} schemes may be applicable to you</div>
                <ul className="text-sm mt-2 space-y-1 dark:text-slate-200">
                  {schemes.map((s) => <li key={s.id}>• {s.name} — <span className="text-slate-500 dark:text-slate-400">{s.benefit}</span></li>)}
                </ul>
              </div>
            )}
          </div>

          {allDocs.length > 0 && (
            <div className="bg-white dark:bg-night-surface border dark:border-night-border rounded-2xl p-5 mt-4 shadow-sm">
              <div className="font-semibold dark:text-white">Documents</div>
              <ul className="text-sm mt-2 space-y-1 dark:text-slate-200">
                {allDocs.map((d, i) => <li key={i}>✓ {d}</li>)}
              </ul>
              <p className="text-xs text-slate-500 dark:text-slate-400 mt-2">You may need to provide your income proof to continue.</p>
            </div>
          )}

          <div className="bg-white dark:bg-night-surface border dark:border-night-border rounded-2xl p-5 mt-4 shadow-sm">
            <div className="font-semibold dark:text-white">Next Steps</div>
            <ol className="text-sm mt-2 space-y-1 list-decimal ml-5 text-slate-600 dark:text-slate-300">
              <li>Keep your documents ready.</li>
              <li>Track your applications.</li>
              {schemes.length > 0 && <li>Review the schemes available to you.</li>}
            </ol>
            <button onClick={() => nav("/applications")} className="mt-4 inline-flex items-center gap-2 bg-[#0f2140] dark:bg-night-primary text-white px-4 py-2 rounded-xl text-sm font-semibold hover:bg-[#1a3a5c] transition"><FileText size={15} /> Track your applications <ArrowRight size={15} /></button>
          </div>
        </div>
      )}
    </div>
  )
}

