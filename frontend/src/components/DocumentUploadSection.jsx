import { useState, useRef, useEffect } from "react"
import { verifyDocument, getEventsUrl, getDocumentTemplates } from "../services/api"
import {
  Upload,
  FileCheck,
  AlertTriangle,
  CheckCircle2,
  XCircle,
  Loader2,
  FileText,
  Shield,
  HelpCircle,
  Sparkles,
} from "lucide-react"

export default function DocumentUploadSection({ requestId }) {
  const [file, setFile] = useState(null)
  const [uploading, setUploading] = useState(false)
  const [result, setResult] = useState(null)
  const [error, setError] = useState(null)
  const [templates, setTemplates] = useState({})
  const [selectedTemplateKey, setSelectedTemplateKey] = useState("")
  const [citizenStep, setCitizenStep] = useState("")
  const fileInputRef = useRef(null)
  const eventSourceRef = useRef(null)

  useEffect(() => {
    getDocumentTemplates()
      .then((res) => {
        if (res.templates) setTemplates(res.templates)
      })
      .catch(() => {})
  }, [])

  const handleTemplateSelect = (key) => {
    setSelectedTemplateKey(key)
    if (!key || !templates[key]) return

    const content = templates[key]
    const ext = "txt"
    const blob = new Blob([content], { type: "text/plain" })
    const fileName = `${key.toLowerCase()}.${ext}`
    const fakeFile = new File([blob], fileName, { type: "text/plain" })
    setFile(fakeFile)
    setResult(null)
    setError(null)
  }

  const handleFileChange = (e) => {
    const selected = e.target.files?.[0]
    if (selected) {
      setFile(selected)
      setSelectedTemplateKey("")
      setResult(null)
      setError(null)
    }
  }

  const handleUploadAndVerify = async () => {
    if (!file) return

    setUploading(true)
    setResult(null)
    setError(null)
    setCitizenStep("Uploading your document...")

    // Setup real SSE listener for friendly Citizen progression
    const activeReqId = requestId || `REQ-DOC-${Date.now()}`
    const sseUrl = getEventsUrl(activeReqId)
    const es = new EventSource(sseUrl)
    eventSourceRef.current = es

    es.addEventListener("document_upload_started", () => {
      setCitizenStep("Uploading your document...")
    })
    es.addEventListener("document_upload_completed", () => {
      setCitizenStep("Reading your document...")
    })
    es.addEventListener("document_processing_started", () => {
      setCitizenStep("Reading your document...")
    })
    es.addEventListener("document_classification_started", () => {
      setCitizenStep("Identifying document type...")
    })
    es.addEventListener("document_extraction_started", () => {
      setCitizenStep("Checking required information...")
    })
    es.addEventListener("document_validation_started", () => {
      setCitizenStep("Comparing with your profile...")
    })
    es.addEventListener("document_verification_started", () => {
      setCitizenStep("Comparing with your profile...")
    })
    es.addEventListener("document_verification_completed", () => {
      setCitizenStep("Document verification completed.")
    })
    es.addEventListener("document_verification_failed", () => {
      setCitizenStep("Document verification finished with findings.")
    })

    const formData = new FormData()
    formData.append("document", file)
    formData.append("requestId", activeReqId)

    try {
      const res = await verifyDocument(formData)
      setResult(res)
      setCitizenStep("Document verification completed.")
    } catch (err) {
      setError(err.message || "Failed to verify document.")
    } finally {
      setUploading(false)
      setTimeout(() => {
        if (eventSourceRef.current) {
          eventSourceRef.current.close()
        }
      }, 1000)
    }
  }

  return (
    <div className="bg-white dark:bg-night-surface border dark:border-night-border rounded-2xl p-5 shadow-sm space-y-4">
      <div className="flex items-center justify-between flex-wrap gap-2">
        <div className="flex items-center gap-2">
          <div className="w-8 h-8 rounded-lg bg-blue-50 dark:bg-blue-950/40 text-blue-600 dark:text-blue-400 flex items-center justify-center font-bold">
            <FileCheck size={18} />
          </div>
          <div>
            <h4 className="font-semibold text-sm text-[#0f2140] dark:text-white">Document Verification</h4>
            <p className="text-xs text-slate-500 dark:text-slate-400">
              Submit your document for instant automated verification
            </p>
          </div>
        </div>
        <span className="text-[10px] font-mono px-2.5 py-0.5 rounded-full bg-slate-100 dark:bg-night-elevated text-slate-600 dark:text-slate-300 border dark:border-night-border">
          SIMULATED VERIFICATION
        </span>
      </div>

      {/* Preset synthetic fixtures for 1-click easy testing */}
      <div className="bg-slate-50 dark:bg-night-elevated p-3 rounded-xl border dark:border-night-border space-y-2">
        <div className="flex items-center gap-1.5 text-xs font-medium text-slate-700 dark:text-slate-300">
          <Sparkles size={14} className="text-amber-500" />
          <span>Demo Document Presets (Instant 1-Click Testing)</span>
        </div>
        <div className="flex flex-wrap gap-2">
          {Object.keys(templates).map((key) => {
            const label = key
              .replace(/_/g, " ")
              .toLowerCase()
              .replace(/\b\w/g, (c) => c.toUpperCase())
            return (
              <button
                key={key}
                type="button"
                onClick={() => handleTemplateSelect(key)}
                className={`text-xs px-2.5 py-1 rounded-lg border transition ${
                  selectedTemplateKey === key
                    ? "bg-blue-600 text-white border-blue-600"
                    : "bg-white dark:bg-night-surface text-slate-700 dark:text-slate-200 border-slate-200 dark:border-night-border hover:border-blue-300"
                }`}
              >
                {label}
              </button>
            )
          })}
        </div>
      </div>

      {/* Custom File Upload Area */}
      <div
        onClick={() => fileInputRef.current?.click()}
        className={`border-2 border-dashed rounded-xl p-6 text-center cursor-pointer transition ${
          file
            ? "border-emerald-400 bg-emerald-50/20 dark:border-emerald-700 dark:bg-emerald-950/10"
            : "border-slate-200 dark:border-night-border hover:border-blue-400 dark:hover:border-blue-500"
        }`}
      >
        <input
          ref={fileInputRef}
          type="file"
          accept=".pdf,.png,.jpg,.jpeg,.txt"
          onChange={handleFileChange}
          className="hidden"
        />
        <div className="flex flex-col items-center justify-center space-y-2">
          {file ? (
            <div className="flex items-center gap-2 text-sm font-medium text-emerald-700 dark:text-emerald-300">
              <FileText size={20} />
              <span>{file.name}</span>
              <span className="text-xs text-slate-400">({(file.size / 1024).toFixed(1)} KB)</span>
            </div>
          ) : (
            <>
              <div className="w-10 h-10 rounded-full bg-slate-100 dark:bg-night-elevated flex items-center justify-center text-slate-400">
                <Upload size={18} />
              </div>
              <div className="text-sm font-medium text-slate-700 dark:text-slate-200">
                Click to browse or drop document here
              </div>
              <div className="text-xs text-slate-400">Supported formats: PDF, PNG, JPG, JPEG, TXT (Max 10MB)</div>
            </>
          )}
        </div>
      </div>

      {/* Action Button & Live Citizen Progress */}
      <div className="flex items-center justify-between gap-3 flex-wrap">
        <button
          onClick={handleUploadAndVerify}
          disabled={!file || uploading}
          className={`inline-flex items-center gap-2 px-4 py-2 rounded-xl text-sm font-semibold text-white transition ${
            !file || uploading
              ? "bg-slate-300 dark:bg-slate-700 cursor-not-allowed"
              : "bg-[#0f2140] dark:bg-night-primary hover:bg-[#1a3a5c]"
          }`}
        >
          {uploading ? (
            <>
              <Loader2 size={16} className="animate-spin" />
              <span>Processing...</span>
            </>
          ) : (
            <>
              <Shield size={16} />
              <span>Verify Document</span>
            </>
          )}
        </button>

        {uploading && (
          <div className="flex items-center gap-2 text-xs font-medium text-blue-600 dark:text-blue-400 animate-pulse">
            <Loader2 size={14} className="animate-spin" />
            <span>{citizenStep}</span>
          </div>
        )}
      </div>

      {error && (
        <div className="p-3 text-xs bg-red-50 dark:bg-red-950/40 text-red-700 dark:text-red-300 border border-red-200 dark:border-red-900 rounded-xl flex items-center gap-2">
          <XCircle size={15} className="shrink-0" />
          <span>{error}</span>
        </div>
      )}

      {/* Friendly Citizen Result Card */}
      {result && (() => {
        const vResult = result.verificationResult || result;
        const status = vResult.status;
        const docType = vResult.document?.documentType || vResult.documentType || "UNKNOWN";
        const errors = vResult.errors || [];

        return (
          <div
            className={`rounded-xl p-4 border transition-all ${
              status === "VALID"
                ? "bg-emerald-50/70 dark:bg-emerald-950/20 border-emerald-300 dark:border-emerald-800"
                : status === "REVIEW_REQUIRED"
                ? "bg-amber-50/70 dark:bg-amber-950/20 border-amber-300 dark:border-amber-800"
                : "bg-red-50/70 dark:bg-red-950/20 border-red-300 dark:border-red-800"
            }`}
          >
            <div className="flex items-start justify-between gap-3">
              <div className="flex items-start gap-3">
                {status === "VALID" ? (
                  <CheckCircle2 size={22} className="text-emerald-600 dark:text-emerald-400 mt-0.5 shrink-0" />
                ) : status === "REVIEW_REQUIRED" ? (
                  <AlertTriangle size={22} className="text-amber-600 dark:text-amber-400 mt-0.5 shrink-0" />
                ) : (
                  <XCircle size={22} className="text-red-600 dark:text-red-400 mt-0.5 shrink-0" />
                )}
                <div>
                  <h5 className="text-sm font-bold text-slate-800 dark:text-white">
                    {status === "VALID"
                      ? "✓ Document verified"
                      : status === "REVIEW_REQUIRED"
                      ? "Manual Review Required"
                      : "Document Verification Incomplete"}
                  </h5>
                  <p className="text-xs text-slate-600 dark:text-slate-300 mt-1">
                    Document Type:{" "}
                    <span className="font-semibold text-slate-800 dark:text-slate-100">
                      {docType.replace(/_/g, " ")}
                    </span>
                  </p>
                  <p className="text-xs text-slate-500 dark:text-slate-400 mt-1">
                    {status === "VALID"
                      ? "Your submitted document contains the required information and matches the demo citizen profile."
                      : status === "REVIEW_REQUIRED"
                      ? "Your document is largely complete but has items needing verification officer review."
                      : "Your submitted document could not be validated against the required schema or profile."}
                  </p>

                  {errors.length > 0 && (
                    <ul className="mt-2 text-xs text-red-600 dark:text-red-300 space-y-1 list-disc ml-4">
                      {errors.map((err, idx) => (
                        <li key={idx}>{err}</li>
                      ))}
                    </ul>
                  )}
                </div>
              </div>

              <div className="text-right shrink-0">
                <span
                  className={`text-[11px] font-bold px-2 py-0.5 rounded-full ${
                    status === "VALID"
                      ? "bg-emerald-100 dark:bg-emerald-900/60 text-emerald-800 dark:text-emerald-200"
                      : status === "REVIEW_REQUIRED"
                      ? "bg-amber-100 dark:bg-amber-900/60 text-amber-800 dark:text-amber-200"
                      : "bg-red-100 dark:bg-red-900/60 text-red-800 dark:text-red-200"
                  }`}
                >
                  {status}
                </span>
              </div>
            </div>
          </div>
        );
      })()}
    </div>
  )
}
