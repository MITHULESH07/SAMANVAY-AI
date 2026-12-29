import { useEffect, useState } from "react"
import {
  FileUp,
  Eye,
  Download,
  RefreshCw,
  Trash2,
  ShieldCheck,
  AlertTriangle,
  CheckCircle2,
  XCircle,
  Loader2,
} from "lucide-react"
import {
  getApplicationDocumentRequirements,
  getApplicationDocuments,
  uploadApplicationDocument,
  replaceApplicationDocument,
  deleteApplicationDocument,
  fetchCitizenDocumentBlob,
} from "../services/api"
import Badge from "./ui/Badge"
import Button from "./ui/Button"

function statusTone(status) {
  const s = String(status || "").toUpperCase()
  if (s === "VERIFIED" || s === "CLEAN") return "success"
  if (s === "REJECTED" || s === "INFECTED" || s === "SCAN_FAILED") return "error"
  if (s === "PENDING" || s === "UNVERIFIED") return "warning"
  return "info"
}

function formatBytes(bytes) {
  const b = Number(bytes || 0)
  if (b < 1024) return `${b} B`
  if (b < 1024 * 1024) return `${(b / 1024).toFixed(1)} KB`
  return `${(b / (1024 * 1024)).toFixed(2)} MB`
}

export default function ApplicationDocumentsCard({ applicationId, applicationStatus }) {
  const [requirements, setRequirements] = useState([])
  const [documents, setDocuments] = useState([])
  const [loading, setLoading] = useState(true)
  const [uploadingKey, setUploadingKey] = useState(null)
  const [error, setError] = useState(null)
  const [notice, setNotice] = useState(null)

  const isClosed = ["APPROVED", "REJECTED", "CANCELLED"].includes(String(applicationStatus || "").toUpperCase())
  const isDraft = String(applicationStatus || "").toUpperCase() === "DRAFT"

  const load = async () => {
    if (!applicationId) return
    setLoading(true)
    setError(null)
    try {
      const [reqRes, docRes] = await Promise.all([
        getApplicationDocumentRequirements(applicationId),
        getApplicationDocuments(applicationId),
      ])
      setRequirements(Array.isArray(reqRes?.requirements) ? reqRes.requirements : [])
      setDocuments(Array.isArray(docRes?.documents) ? docRes.documents : [])
    } catch (err) {
      setError(err.message || "Unable to load application documents.")
    } finally {
      setLoading(false)
    }
  }

  useEffect(() => {
    load()
  }, [applicationId])

  const handleUpload = async (requirementCode, file) => {
    if (!file) return
    setUploadingKey(requirementCode)
    setError(null)
    setNotice(null)
    try {
      await uploadApplicationDocument(applicationId, file, requirementCode, requirementCode)
      setNotice(`Uploaded ${file.name} securely. Status is UNVERIFIED until operator review.`)
      await load()
    } catch (err) {
      setError(err.message || "Document upload failed.")
    } finally {
      setUploadingKey(null)
    }
  }

  const handleReplace = async (doc, file) => {
    if (!file) return
    setUploadingKey(doc.id)
    setError(null)
    setNotice(null)
    try {
      await replaceApplicationDocument(doc.id, applicationId, file)
      setNotice(`Replacement uploaded for ${doc.requirementCode}. Previous history is preserved.`)
      await load()
    } catch (err) {
      setError(err.message || "Document replacement failed.")
    } finally {
      setUploadingKey(null)
    }
  }

  const handleDelete = async (doc) => {
    setError(null)
    setNotice(null)
    try {
      await deleteApplicationDocument(doc.id, applicationId)
      setNotice(`Removed ${doc.originalFilename} from this draft application.`)
      await load()
    } catch (err) {
      setError(err.message || "Unable to remove document.")
    }
  }

  const openBlob = async (doc, download) => {
    setError(null)
    try {
      const blob = await fetchCitizenDocumentBlob(doc.id, download)
      const url = URL.createObjectURL(blob)
      if (download) {
        const a = document.createElement("a")
        a.href = url
        a.download = doc.originalFilename || "document"
        document.body.appendChild(a)
        a.click()
        a.remove()
      } else {
        window.open(url, "_blank", "noopener,noreferrer")
      }
      setTimeout(() => URL.revokeObjectURL(url), 60000)
    } catch (err) {
      setError(err.message || "Unable to open document.")
    }
  }

  const activeByReq = {}
  for (const d of documents) {
    if (d.associationStatus === "ACTIVE" && !activeByReq[d.requirementCode]) {
      activeByReq[d.requirementCode] = d
    }
  }

  return (
    <div className="bg-white dark:bg-night-surface border border-slate-200/80 dark:border-night-border rounded-2xl p-6 shadow-soft space-y-4">
      <div className="flex flex-wrap items-center justify-between gap-2">
        <div>
          <h2 className="font-bold text-sm text-[#0f2140] dark:text-white flex items-center gap-2">
            <ShieldCheck size={16} className="text-blue-600 dark:text-blue-400" />
            Secure Document Vault
          </h2>
          <p className="text-xs text-slate-500 dark:text-slate-400 mt-0.5">
            Accepted formats: valid PDF, JPEG, PNG (max 5 MB). Files are stored privately and scanned before operator review.
          </p>
        </div>
        <Button size="sm" variant="secondary" onClick={load} disabled={loading}>
          <RefreshCw size={13} /> Refresh
        </Button>
      </div>

      {error && (
        <div className="p-3 rounded-xl bg-rose-50 dark:bg-rose-950/30 border border-rose-200 dark:border-rose-800 text-xs text-rose-700 dark:text-rose-300 flex items-start gap-2">
          <XCircle size={14} className="shrink-0 mt-0.5" />
          <span>{error}</span>
        </div>
      )}

      {notice && (
        <div className="p-3 rounded-xl bg-emerald-50 dark:bg-emerald-950/30 border border-emerald-200 dark:border-emerald-800 text-xs text-emerald-700 dark:text-emerald-300 flex items-start gap-2">
          <CheckCircle2 size={14} className="shrink-0 mt-0.5" />
          <span>{notice}</span>
        </div>
      )}

      {loading ? (
        <div className="text-xs text-slate-500 flex items-center gap-2 py-2">
          <Loader2 size={14} className="animate-spin" /> Loading required documents...
        </div>
      ) : requirements.length === 0 ? (
        <div className="text-xs text-slate-500 dark:text-slate-400">
          No document upload is currently required for this service operation.
        </div>
      ) : (
        <div className="space-y-3">
          {requirements.map((req) => {
            const doc = activeByReq[req.requirementCode]
            const busy = uploadingKey === req.requirementCode || (doc && uploadingKey === doc.id)
            return (
              <div
                key={req.requirementCode}
                className="rounded-xl border border-slate-200 dark:border-night-border bg-slate-50/70 dark:bg-night-elevated/60 p-4 space-y-3"
              >
                <div className="flex flex-wrap items-start justify-between gap-2">
                  <div>
                    <div className="font-bold text-xs sm:text-sm text-[#0f2140] dark:text-white flex items-center gap-2 flex-wrap">
                      <span>{req.displayName}</span>
                      <Badge tone={req.required ? "warning" : "neutral"}>
                        {req.required ? "Required" : "Optional"}
                      </Badge>
                      {doc ? (
                        <Badge tone={statusTone(doc.verificationStatus)}>
                          {doc.verificationStatus}
                        </Badge>
                      ) : (
                        <Badge tone="neutral">Missing</Badge>
                      )}
                    </div>
                    <p className="text-[11px] text-slate-500 dark:text-slate-400 mt-1">{req.description}</p>
                  </div>

                  {!isClosed && !doc && (
                    <label className="inline-flex items-center gap-1.5 px-3 py-1.5 rounded-lg bg-[#0f2140] dark:bg-blue-600 text-white text-xs font-semibold cursor-pointer hover:bg-[#1a3a5c] dark:hover:bg-blue-500 transition-colors">
                      {busy ? <Loader2 size={13} className="animate-spin" /> : <FileUp size={13} />}
                      {busy ? "Uploading..." : "Upload File"}
                      <input
                        type="file"
                        accept=".pdf,.jpg,.jpeg,.png,application/pdf,image/jpeg,image/png"
                        className="hidden"
                        disabled={busy}
                        onChange={(e) => {
                          const f = e.target.files?.[0]
                          e.target.value = ""
                          handleUpload(req.requirementCode, f)
                        }}
                      />
                    </label>
                  )}
                </div>

                {doc && (
                  <div className="rounded-lg bg-white dark:bg-night-surface border border-slate-200/80 dark:border-night-border p-3 space-y-2">
                    <div className="flex flex-wrap items-center justify-between gap-2 text-xs">
                      <div className="min-w-0">
                        <div className="font-semibold text-slate-800 dark:text-slate-100 truncate">
                          {doc.originalFilename}
                        </div>
                        <div className="text-[11px] text-slate-500 dark:text-slate-400 font-mono">
                          {doc.documentReference} · {formatBytes(doc.fileSize)} · Scan: {doc.scanStatus}
                        </div>
                      </div>
                      <div className="flex flex-wrap items-center gap-1.5">
                        <Button size="sm" variant="secondary" onClick={() => openBlob(doc, false)}>
                          <Eye size={12} /> Preview
                        </Button>
                        <Button size="sm" variant="secondary" onClick={() => openBlob(doc, true)}>
                          <Download size={12} /> Download
                        </Button>
                        {!isClosed && (
                          <label className="inline-flex items-center gap-1 px-2.5 py-1.5 rounded-lg border border-slate-200 dark:border-night-border text-[11px] font-semibold text-slate-700 dark:text-slate-200 cursor-pointer hover:bg-slate-50 dark:hover:bg-night-elevated">
                            {busy ? <Loader2 size={12} className="animate-spin" /> : <FileUp size={12} />}
                            Replace
                            <input
                              type="file"
                              accept=".pdf,.jpg,.jpeg,.png,application/pdf,image/jpeg,image/png"
                              className="hidden"
                              disabled={busy}
                              onChange={(e) => {
                                const f = e.target.files?.[0]
                                e.target.value = ""
                                handleReplace(doc, f)
                              }}
                            />
                          </label>
                        )}
                        {isDraft && (
                          <Button size="sm" variant="secondary" onClick={() => handleDelete(doc)} className="text-rose-600 dark:text-rose-400">
                            <Trash2 size={12} /> Remove
                          </Button>
                        )}
                      </div>
                    </div>

                    {doc.rejectionReason && (
                      <div className="p-2.5 rounded-lg bg-rose-50 dark:bg-rose-950/30 border border-rose-200 dark:border-rose-800 text-[11px] text-rose-700 dark:text-rose-300 flex items-start gap-1.5">
                        <AlertTriangle size={13} className="shrink-0 mt-0.5" />
                        <span><strong>Rejection reason:</strong> {doc.rejectionReason}</span>
                      </div>
                    )}
                  </div>
                )}
              </div>
            )
          })}
        </div>
      )}

      {documents.some((d) => d.associationStatus !== "ACTIVE") && (
        <div className="pt-2 border-t border-slate-100 dark:border-night-border space-y-1.5">
          <div className="text-[11px] font-semibold uppercase tracking-wide text-slate-400">
            Previous / Replaced Documents (History Preserved)
          </div>
          {documents
            .filter((d) => d.associationStatus !== "ACTIVE")
            .map((d) => (
              <div key={d.id} className="flex items-center justify-between gap-2 text-[11px] text-slate-500 dark:text-slate-400 bg-slate-50 dark:bg-night-elevated rounded-lg px-3 py-1.5">
                <span className="truncate">{d.requirementCode} · {d.originalFilename} ({d.documentReference})</span>
                <Badge tone="neutral">{d.associationStatus}</Badge>
              </div>
            ))}
        </div>
      )}
    </div>
  )
}
