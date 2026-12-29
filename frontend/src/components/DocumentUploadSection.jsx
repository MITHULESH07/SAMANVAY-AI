import { useState, useRef, useEffect } from "react"
import { verifyDocument, getDocumentTemplates } from "../services/api"
import { connectScopedSse } from "../services/sseClient"
import {
  Upload,
  FileCheck,
  AlertTriangle,
  CheckCircle2,
  XCircle,
  Loader2,
  FileText,
  Shield,
  Sparkles,
  X,
} from "lucide-react"
import Button from "./ui/Button"
import Badge from "./ui/Badge"
import { cn } from "../utils/cn"

export default function DocumentUploadSection({ requestId }) {
  const [file, setFile] = useState(null)
  const [dragging, setDragging] = useState(false)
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
    return () => {
      if (eventSourceRef.current) eventSourceRef.current.close()
    }
  }, [requestId])

  const selectFile = (selected) => {
    if (!selected) return
    setFile(selected)
    setSelectedTemplateKey("")
    setResult(null)
    setError(null)
  }

  const handleTemplateSelect = (key) => {
    setSelectedTemplateKey(key)
    if (!key || !templates[key]) return
    const content = templates[key]
    const blob = new Blob([content], { type: "text/plain" })
    const fakeFile = new File([blob], `${key.toLowerCase()}.txt`, { type: "text/plain" })
    setFile(fakeFile)
    setResult(null)
    setError(null)
  }

  const handleDrop = (e) => {
    e.preventDefault()
    setDragging(false)
    const dropped = e.dataTransfer?.files?.[0]
    if (dropped) selectFile(dropped)
  }

  const clearFile = (e) => {
    e.stopPropagation()
    setFile(null)
    setSelectedTemplateKey("")
    setResult(null)
    setError(null)
    if (fileInputRef.current) fileInputRef.current.value = ""
  }

  const handleUploadAndVerify = async () => {
    if (!file) return
    setUploading(true)
    setResult(null)
    setError(null)
    setCitizenStep("Uploading your document...")

    const activeReqId = requestId || `REQ-DOC-${Date.now()}`
    if (eventSourceRef.current) {
      eventSourceRef.current.close()
      eventSourceRef.current = null
    }
    const stepLabels = {
      document_upload_started: "Uploading your document...",
      document_upload_completed: "Reading your document...",
      document_processing_started: "Reading your document...",
      document_classification_started: "Identifying document type...",
      document_extraction_started: "Checking required information...",
      document_validation_started: "Comparing with your profile...",
      document_verification_started: "Comparing with your profile...",
      document_verification_completed: "Document verification completed.",
      document_verification_failed: "Verification finished with findings.",
    }
    const disconnect = connectScopedSse(`/orchestrate/${encodeURIComponent(activeReqId)}/events`, {
      onEvent: ({ type, data }) => {
        const key = type || (data && typeof data === "object" ? data.type : "")
        if (key && stepLabels[key]) setCitizenStep(stepLabels[key])
      },
    })
    eventSourceRef.current = { close: disconnect }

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
          eventSourceRef.current = null
        }
      }, 1000)
    }
  }

  return (
    <div className="bg-white dark:bg-night-surface border border-slate-200/80 dark:border-night-border rounded-2xl p-5 shadow-soft space-y-4">
      <div className="flex items-center justify-between flex-wrap gap-2">
        <div className="flex items-center gap-2.5">
          <div className="w-9 h-9 rounded-xl bg-blue-50 dark:bg-blue-950/50 text-blue-600 dark:text-blue-400 flex items-center justify-center">
            <FileCheck size={18} />
          </div>
          <div>
            <h4 className="font-bold text-sm text-[#0f2140] dark:text-white">Document Verification</h4>
            <p className="text-xs text-slate-500 dark:text-slate-400">
              Drop a document below for instant automated checks
            </p>
          </div>
        </div>
        <Badge tone="neutral">SIMULATED</Badge>
      </div>

      {/* Preset synthetic fixtures */}
      {Object.keys(templates).length > 0 && (
        <div className="bg-slate-50 dark:bg-night-elevated p-3 rounded-xl border border-slate-200/70 dark:border-night-border space-y-2">
          <div className="flex items-center gap-1.5 text-xs font-semibold text-slate-600 dark:text-slate-300">
            <Sparkles size={13} className="text-amber-500" />
            <span>1-Click Demo Presets</span>
          </div>
          <div className="flex flex-wrap gap-1.5">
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
                  className={cn(
                    "text-xs font-medium px-2.5 py-1 rounded-lg border transition-all focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-blue-500",
                    selectedTemplateKey === key
                      ? "bg-blue-600 text-white border-blue-600 shadow-sm"
                      : "bg-white dark:bg-night-surface text-slate-700 dark:text-slate-200 border-slate-200 dark:border-night-border hover:border-blue-300"
                  )}
                >
                  {label}
                </button>
              )
            })}
          </div>
        </div>
      )}

      {/* Drag and drop zone */}
      <div
        role="button"
        tabIndex={0}
        onClick={() => fileInputRef.current?.click()}
        onKeyDown={(e) => {
          if (e.key === "Enter" || e.key === " ") {
            e.preventDefault()
            fileInputRef.current?.click()
          }
        }}
        onDragOver={(e) => {
          e.preventDefault()
          setDragging(true)
        }}
        onDragLeave={() => setDragging(false)}
        onDrop={handleDrop}
        className={cn(
          "border-2 border-dashed rounded-2xl p-6 text-center cursor-pointer transition-all focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-blue-500",
          dragging
            ? "border-blue-500 bg-blue-50/70 dark:bg-blue-950/30 scale-[1.01]"
            : file
            ? "border-emerald-400 bg-emerald-50/30 dark:border-emerald-700 dark:bg-emerald-950/15"
            : "border-slate-200 dark:border-night-border hover:border-blue-400 dark:hover:border-blue-500 hover:bg-slate-50/60 dark:hover:bg-night-elevated/40"
        )}
      >
        <input
          ref={fileInputRef}
          type="file"
          accept=".pdf,.png,.jpg,.jpeg,.txt"
          onChange={(e) => selectFile(e.target.files?.[0])}
          className="hidden"
        />
        {file ? (
          <div className="flex items-center justify-center gap-2.5 text-sm font-semibold text-emerald-700 dark:text-emerald-300 flex-wrap">
            <FileText size={19} />
            <span className="truncate max-w-xs">{file.name}</span>
            <span className="text-xs font-normal text-slate-500">({(file.size / 1024).toFixed(1)} KB)</span>
            <button
              type="button"
              onClick={clearFile}
              aria-label="Remove selected file"
              className="w-6 h-6 rounded-full bg-white dark:bg-night-surface border border-slate-200 dark:border-night-border text-slate-500 hover:text-rose-600 flex items-center justify-center"
            >
              <X size={13} />
            </button>
          </div>
        ) : (
          <div className="flex flex-col items-center space-y-1.5">
            <div className="w-11 h-11 rounded-2xl bg-slate-100 dark:bg-night-elevated flex items-center justify-center text-slate-400">
              <Upload size={19} />
            </div>
            <div className="text-sm font-semibold text-slate-700 dark:text-slate-200">
              {dragging ? "Drop file to attach" : "Click to browse or drag & drop"}
            </div>
            <div className="text-xs text-slate-400">PDF, PNG, JPG, JPEG, TXT • Max 10 MB</div>
          </div>
        )}
      </div>

      {/* Action */}
      <div className="flex items-center justify-between gap-3 flex-wrap">
        <Button onClick={handleUploadAndVerify} disabled={!file || uploading} loading={uploading} size="sm">
          {!uploading && <Shield size={15} />}
          {uploading ? "Verifying..." : "Verify Document"}
        </Button>

        {uploading && (
          <div className="flex items-center gap-2 text-xs font-medium text-blue-600 dark:text-blue-400">
            <Loader2 size={14} className="animate-spin" />
            <span>{citizenStep}</span>
          </div>
        )}
      </div>

      {error && (
        <div role="alert" className="p-3 text-xs bg-rose-50 dark:bg-rose-950/30 text-rose-700 dark:text-rose-300 border border-rose-200 dark:border-rose-900 rounded-xl flex items-center gap-2">
          <XCircle size={15} className="shrink-0" />
          <span>{error}</span>
        </div>
      )}

      {result && (() => {
        const vResult = result.verificationResult || result
        const status = vResult.status
        const docType = vResult.document?.documentType || vResult.documentType || "UNKNOWN"
        const errors = vResult.errors || []
        const tone = status === "VALID" ? "success" : status === "REVIEW_REQUIRED" ? "warning" : "error"

        return (
          <div
            className={cn(
              "rounded-2xl p-4 border animate-fade-in",
              status === "VALID"
                ? "bg-emerald-50/70 dark:bg-emerald-950/25 border-emerald-300 dark:border-emerald-800"
                : status === "REVIEW_REQUIRED"
                ? "bg-amber-50/70 dark:bg-amber-950/25 border-amber-300 dark:border-amber-800"
                : "bg-rose-50/70 dark:bg-rose-950/25 border-rose-300 dark:border-rose-800"
            )}
          >
            <div className="flex items-start justify-between gap-3">
              <div className="flex items-start gap-3">
                {status === "VALID" ? (
                  <CheckCircle2 size={21} className="text-emerald-600 dark:text-emerald-400 mt-0.5 shrink-0" />
                ) : status === "REVIEW_REQUIRED" ? (
                  <AlertTriangle size={21} className="text-amber-600 dark:text-amber-400 mt-0.5 shrink-0" />
                ) : (
                  <XCircle size={21} className="text-rose-600 dark:text-rose-400 mt-0.5 shrink-0" />
                )}
                <div>
                  <h5 className="text-sm font-bold text-slate-900 dark:text-white">
                    {status === "VALID"
                      ? "Document verified successfully"
                      : status === "REVIEW_REQUIRED"
                      ? "Manual review required"
                      : "Verification incomplete"}
                  </h5>
                  <p className="text-xs text-slate-600 dark:text-slate-300 mt-1">
                    Type: <span className="font-semibold">{docType.replace(/_/g, " ")}</span>
                  </p>
                  <p className="text-xs text-slate-500 dark:text-slate-400 mt-1 leading-relaxed">
                    {status === "VALID"
                      ? "All required fields were extracted and matched against your demo citizen profile."
                      : status === "REVIEW_REQUIRED"
                      ? "Most fields match, though one or more items need verification officer review."
                      : "The document could not be validated against the required schema or profile."}
                  </p>
                  {errors.length > 0 && (
                    <ul className="mt-2 text-xs text-rose-700 dark:text-rose-300 space-y-1 list-disc ml-4">
                      {errors.map((err, idx) => (
                        <li key={idx}>{err}</li>
                      ))}
                    </ul>
                  )}
                </div>
              </div>
              <Badge tone={tone}>{status}</Badge>
            </div>
          </div>
        )
      })()}
    </div>
  )
}
