import { useState, useEffect, useRef } from "react"
import {
  uploadRagPdf,
  getRagDocuments,
  deleteRagDocument,
  getRagDocumentFileUrl,
  searchRagKnowledge,
} from "../services/api"
import {
  Upload,
  FileText,
  Trash2,
  ExternalLink,
  Search,
  Loader2,
  CheckCircle2,
  AlertCircle,
  BookOpen,
  Database,
  X,
  ShieldCheck,
} from "lucide-react"
import Button from "../components/ui/Button"
import Badge from "../components/ui/Badge"
import { Skeleton } from "../components/ui/Skeleton"
import EmptyState from "../components/ui/EmptyState"
import ErrorBanner from "../components/ui/ErrorBanner"
import SectionHeader from "../components/ui/SectionHeader"
import SafeMarkdown from "../components/SafeMarkdown"
import { cn } from "../utils/cn"

function formatBytes(bytes) {
  if (!bytes || bytes < 1024) return `${bytes || 0} B`
  if (bytes < 1024 * 1024) return `${(bytes / 1024).toFixed(1)} KB`
  return `${(bytes / (1024 * 1024)).toFixed(2)} MB`
}

export default function KnowledgeBase() {
  const [docs, setDocs] = useState([])
  const [loadingDocs, setLoadingDocs] = useState(true)
  const [loadError, setLoadError] = useState(null)
  const [selectedFile, setSelectedFile] = useState(null)
  const [dragging, setDragging] = useState(false)
  const [title, setTitle] = useState("")
  const [domain, setDomain] = useState("uploaded_pdf")
  const [department, setDepartment] = useState("User Knowledge Upload")
  const [uploading, setUploading] = useState(false)
  const [uploadStatus, setUploadStatus] = useState(null)
  const [uploadError, setUploadError] = useState(null)
  const [deletingId, setDeletingId] = useState(null)
  const [query, setQuery] = useState("")
  const [searching, setSearching] = useState(false)
  const [searchResult, setSearchResult] = useState(null)
  const [searchError, setSearchError] = useState(null)
  const fileInputRef = useRef(null)

  const loadDocs = async () => {
    setLoadingDocs(true)
    setLoadError(null)
    try {
      const res = await getRagDocuments()
      setDocs(res.documents || [])
    } catch (err) {
      setLoadError(err.message || "Unable to fetch stored RAG documents.")
      setDocs([])
    } finally {
      setLoadingDocs(false)
    }
  }

  useEffect(() => {
    loadDocs()
  }, [])

  const applyFile = (f) => {
    if (!f) return
    setSelectedFile(f)
    setUploadStatus(null)
    setUploadError(null)
    if (!title) {
      setTitle(f.name.replace(/\.pdf$/i, "").replace(/[_-]+/g, " ").trim())
    }
  }

  const handleDrop = (e) => {
    e.preventDefault()
    setDragging(false)
    const f = e.dataTransfer?.files?.[0]
    if (f) applyFile(f)
  }

  const handleUpload = async (e) => {
    e.preventDefault()
    if (!selectedFile) return
    setUploading(true)
    setUploadStatus(null)
    setUploadError(null)

    const formData = new FormData()
    formData.append("file", selectedFile)
    if (title.trim()) formData.append("title", title.trim())
    if (domain.trim()) formData.append("domain", domain.trim())
    if (department.trim()) formData.append("department", department.trim())

    try {
      const res = await uploadRagPdf(formData)
      setUploadStatus(res.document?.message || "PDF stored and indexed into ChromaDB / RAG.")
      setSelectedFile(null)
      setTitle("")
      if (fileInputRef.current) fileInputRef.current.value = ""
      await loadDocs()
    } catch (err) {
      setUploadError(err.message || "Failed to upload PDF.")
    } finally {
      setUploading(false)
    }
  }

  const handleDelete = async (id) => {
    setDeletingId(id)
    setUploadError(null)
    try {
      await deleteRagDocument(id)
      await loadDocs()
    } catch (err) {
      setUploadError(err.message || "Failed to delete document.")
    } finally {
      setDeletingId(null)
    }
  }

  const handleSearch = async (e) => {
    e.preventDefault()
    if (!query.trim()) return
    setSearching(true)
    setSearchError(null)
    try {
      const res = await searchRagKnowledge(query.trim(), 5)
      setSearchResult(res)
    } catch (err) {
      setSearchError(err.message || "Search failed.")
    } finally {
      setSearching(false)
    }
  }

  return (
    <div className="max-w-6xl mx-auto px-4 sm:px-6 py-8 space-y-6">
      <SectionHeader
        eyebrow="PDFBox + Vector Store"
        title="Knowledge Base & RAG Pipeline"
        description="Upload government policy PDFs to chunk, index, and query with grounded citations."
        actions={
          <Badge tone="teal" dot>
            <Database size={12} />
            {docs.length} Stored PDF{docs.length === 1 ? "" : "s"}
          </Badge>
        }
      />

      <div className="grid lg:grid-cols-12 gap-6 items-start">
        {/* Left: Search Console */}
        <div className="lg:col-span-7 space-y-5">
          <div className="bg-white dark:bg-night-surface border border-slate-200/80 dark:border-night-border rounded-2xl p-5 sm:p-6 shadow-soft space-y-4">
            <div className="flex items-center gap-2">
              <div className="w-8 h-8 rounded-xl bg-blue-50 dark:bg-blue-950/50 text-blue-600 dark:text-blue-400 flex items-center justify-center">
                <Search size={16} />
              </div>
              <div>
                <h2 className="text-sm font-bold text-[#0f2140] dark:text-white">Semantic RAG Search</h2>
                <p className="text-xs text-slate-500 dark:text-slate-400">Query built-in guidelines and your uploaded PDFs</p>
              </div>
            </div>

            <form onSubmit={handleSearch} className="flex flex-col sm:flex-row gap-2">
              <input
                type="text"
                value={query}
                onChange={(e) => setQuery(e.target.value)}
                placeholder="Ask a question about eligibility, documents, or uploaded PDFs..."
                className="flex-1 px-4 py-2.5 rounded-xl text-sm border border-slate-200 dark:border-night-border bg-slate-50/50 dark:bg-night-elevated text-slate-900 dark:text-white focus:bg-white dark:focus:bg-night-elevated focus:border-blue-500 focus:ring-4 focus:ring-blue-500/10 outline-none transition"
              />
              <Button type="submit" disabled={!query.trim() || searching} loading={searching}>
                {!searching && <Search size={15} />}
                Search
              </Button>
            </form>

            {searchError && <ErrorBanner message={searchError} />}

            {searchResult && (
              <div className="space-y-4 pt-2 animate-fade-in">
                <div className="p-4 rounded-2xl bg-slate-50 dark:bg-night-elevated border border-slate-200/70 dark:border-night-border">
                  <div className="flex items-center justify-between gap-2 flex-wrap mb-2">
                    <div className="flex items-center gap-2 flex-wrap">
                      <Badge tone={searchResult.grounded ? "success" : "warning"}>
                        <ShieldCheck size={12} />
                        {searchResult.grounded ? "Grounded" : "No Direct Match"}
                      </Badge>
                      <span className="text-[11px] text-slate-500 dark:text-slate-400">
                        {searchResult.retrievedChunks} chunk{searchResult.retrievedChunks === 1 ? "" : "s"}
                        {searchResult.provider ? ` • ${searchResult.provider}` : ""}
                      </span>
                    </div>
                    <span className="font-mono text-[11px] text-slate-500 dark:text-slate-400">
                      {searchResult.retrievalLatencyMs} ms
                    </span>
                  </div>
                  <SafeMarkdown content={searchResult.answer} />
                </div>

                {searchResult.sources?.length > 0 && (
                  <div className="space-y-2">
                    <div className="text-[11px] font-bold text-slate-500 dark:text-slate-400 uppercase tracking-wider">
                      Retrieved Citations
                    </div>
                    {searchResult.sources.map((src, idx) => (
                      <div
                        key={idx}
                        className="p-3.5 rounded-xl border border-slate-200/80 dark:border-night-border bg-white dark:bg-night-surface text-xs space-y-1"
                      >
                        <div className="flex items-center justify-between gap-2 flex-wrap">
                          <span className="font-bold text-[#0f2140] dark:text-white">
                            {src.title} {src.section ? `— ${src.section}` : ""}
                          </span>
                          <span className="text-[10px] font-mono px-2 py-0.5 rounded bg-slate-100 dark:bg-night-elevated text-slate-500">
                            {src.document}
                          </span>
                        </div>
                        <div className="text-slate-600 dark:text-slate-300 leading-relaxed">
                          <SafeMarkdown content={src.snippet} />
                        </div>
                      </div>
                    ))}
                  </div>
                )}
              </div>
            )}
          </div>

          {/* Stored PDF Library */}
          <div className="bg-white dark:bg-night-surface border border-slate-200/80 dark:border-night-border rounded-2xl p-5 sm:p-6 shadow-soft space-y-4">
            <h2 className="text-sm font-bold text-[#0f2140] dark:text-white">Stored PDF Documents</h2>
            {loadError && <ErrorBanner message={loadError} onRetry={loadDocs} />}
            {loadingDocs ? (
              <div className="space-y-3">
                <Skeleton className="h-14 w-full" />
                <Skeleton className="h-14 w-full" />
              </div>
            ) : docs.length === 0 ? (
              <EmptyState
                icon={BookOpen}
                title="No uploaded PDFs yet"
                description="Upload a policy PDF on the right to persist, chunk, and index it into the RAG pipeline."
              />
            ) : (
              <div className="space-y-2.5">
                {docs.map((doc) => (
                  <div
                    key={doc.id}
                    className="p-3.5 rounded-2xl border border-slate-200/80 dark:border-night-border bg-slate-50/40 dark:bg-night-elevated/40 flex items-center justify-between gap-3 flex-wrap"
                  >
                    <div className="flex items-start gap-3 min-w-0">
                      <div className="w-10 h-10 rounded-xl bg-rose-50 dark:bg-rose-950/40 text-rose-600 dark:text-rose-400 flex items-center justify-center shrink-0">
                        <FileText size={18} />
                      </div>
                      <div className="min-w-0">
                        <div className="font-bold text-sm text-[#0f2140] dark:text-white truncate">{doc.title}</div>
                        <div className="text-[11px] text-slate-500 dark:text-slate-400 flex flex-wrap gap-x-2 mt-0.5">
                          <span className="truncate max-w-[180px]">{doc.originalFilename}</span>
                          <span>• {doc.pageCount} pg</span>
                          <span>• {doc.chunkCount} chunks</span>
                          <span>• {formatBytes(doc.sizeBytes)}</span>
                        </div>
                      </div>
                    </div>
                    <div className="flex items-center gap-1.5 shrink-0">
                      <a
                        href={getRagDocumentFileUrl(doc.id)}
                        target="_blank"
                        rel="noreferrer"
                        className="inline-flex items-center gap-1 px-2.5 py-1.5 rounded-lg text-xs font-semibold border border-slate-200 dark:border-night-border bg-white dark:bg-night-surface text-slate-700 dark:text-slate-200 hover:bg-slate-50 dark:hover:bg-night-elevated transition-colors"
                      >
                        <ExternalLink size={12} />
                        Open
                      </a>
                      <Button
                        variant="dangerOutline"
                        size="xs"
                        loading={deletingId === doc.id}
                        onClick={() => handleDelete(doc.id)}
                        aria-label={`Delete ${doc.title}`}
                      >
                        <Trash2 size={12} />
                      </Button>
                    </div>
                  </div>
                ))}
              </div>
            )}
          </div>
        </div>

        {/* Right: Upload PDF Card */}
        <form
          onSubmit={handleUpload}
          className="lg:col-span-5 lg:sticky lg:top-24 bg-white dark:bg-night-surface border border-slate-200/80 dark:border-night-border rounded-2xl p-5 sm:p-6 shadow-soft space-y-4"
        >
          <div className="flex items-center gap-2">
            <div className="w-8 h-8 rounded-xl bg-teal-50 dark:bg-teal-950/50 text-teal-600 dark:text-teal-400 flex items-center justify-center">
              <Upload size={16} />
            </div>
            <div>
              <h2 className="text-sm font-bold text-[#0f2140] dark:text-white">Upload PDF to RAG Store</h2>
              <p className="text-xs text-slate-500 dark:text-slate-400">Stored on disk & indexed automatically</p>
            </div>
          </div>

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
            onDragOver={(e) => { e.preventDefault(); setDragging(true) }}
            onDragLeave={() => setDragging(false)}
            onDrop={handleDrop}
            className={cn(
              "border-2 border-dashed rounded-2xl p-6 text-center cursor-pointer transition-all focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-blue-500",
              dragging
                ? "border-blue-500 bg-blue-50/70 dark:bg-blue-950/30"
                : selectedFile
                ? "border-emerald-400 bg-emerald-50/30 dark:border-emerald-700 dark:bg-emerald-950/15"
                : "border-slate-200 dark:border-night-border hover:border-blue-400"
            )}
          >
            <input
              ref={fileInputRef}
              type="file"
              accept=".pdf,application/pdf"
              onChange={(e) => applyFile(e.target.files?.[0])}
              className="hidden"
            />
            {selectedFile ? (
              <div className="flex items-center justify-center gap-2 text-xs font-semibold text-emerald-700 dark:text-emerald-300 flex-wrap">
                <FileText size={18} />
                <span className="truncate max-w-[200px]">{selectedFile.name}</span>
                <span className="font-normal text-slate-500">({formatBytes(selectedFile.size)})</span>
                <button
                  type="button"
                  onClick={(e) => {
                    e.stopPropagation()
                    setSelectedFile(null)
                    if (fileInputRef.current) fileInputRef.current.value = ""
                  }}
                  className="w-5 h-5 rounded-full bg-white dark:bg-night-surface border border-slate-200 flex items-center justify-center text-slate-500 hover:text-rose-600"
                >
                  <X size={12} />
                </button>
              </div>
            ) : (
              <div className="space-y-1.5">
                <div className="w-10 h-10 mx-auto rounded-xl bg-slate-100 dark:bg-night-elevated flex items-center justify-center text-slate-400">
                  <Upload size={18} />
                </div>
                <div className="text-sm font-semibold text-slate-700 dark:text-slate-200">
                  {dragging ? "Drop PDF here" : "Click or drag PDF here"}
                </div>
                <div className="text-xs text-slate-400">PDF only • Max 20 MB</div>
              </div>
            )}
          </div>

          <div className="space-y-3">
            <div>
              <label htmlFor="rag-title" className="block text-xs font-semibold text-slate-600 dark:text-slate-300 mb-1">
                Title (optional)
              </label>
              <input
                id="rag-title"
                type="text"
                value={title}
                onChange={(e) => setTitle(e.target.value)}
                placeholder="e.g. Housing Subsidy Policy"
                className="w-full px-3 py-2 rounded-xl text-sm border border-slate-200 dark:border-night-border bg-slate-50/50 dark:bg-night-elevated text-slate-900 dark:text-white focus:border-blue-500 outline-none"
              />
            </div>
            <div className="grid grid-cols-2 gap-3">
              <div>
                <label htmlFor="rag-domain" className="block text-xs font-semibold text-slate-600 dark:text-slate-300 mb-1">
                  Domain
                </label>
                <input
                  id="rag-domain"
                  type="text"
                  value={domain}
                  onChange={(e) => setDomain(e.target.value)}
                  className="w-full px-3 py-2 rounded-xl text-sm border border-slate-200 dark:border-night-border bg-slate-50/50 dark:bg-night-elevated text-slate-900 dark:text-white focus:border-blue-500 outline-none"
                />
              </div>
              <div>
                <label htmlFor="rag-dept" className="block text-xs font-semibold text-slate-600 dark:text-slate-300 mb-1">
                  Department
                </label>
                <input
                  id="rag-dept"
                  type="text"
                  value={department}
                  onChange={(e) => setDepartment(e.target.value)}
                  className="w-full px-3 py-2 rounded-xl text-sm border border-slate-200 dark:border-night-border bg-slate-50/50 dark:bg-night-elevated text-slate-900 dark:text-white focus:border-blue-500 outline-none"
                />
              </div>
            </div>
          </div>

          <Button type="submit" disabled={!selectedFile || uploading} loading={uploading} className="w-full">
            {!uploading && <Upload size={15} />}
            {uploading ? "Storing & Indexing..." : "Upload & Index PDF"}
          </Button>

          {uploadStatus && (
            <div className="flex items-start gap-2 text-xs text-emerald-700 dark:text-emerald-300 bg-emerald-50 dark:bg-emerald-950/30 border border-emerald-200 dark:border-emerald-800 rounded-xl p-3">
              <CheckCircle2 size={15} className="shrink-0 mt-0.5" />
              <span>{uploadStatus}</span>
            </div>
          )}
          {uploadError && (
            <div className="flex items-start gap-2 text-xs text-rose-700 dark:text-rose-300 bg-rose-50 dark:bg-rose-950/30 border border-rose-200 dark:border-rose-900 rounded-xl p-3">
              <AlertCircle size={15} className="shrink-0 mt-0.5" />
              <span>{uploadError}</span>
            </div>
          )}
        </form>
      </div>
    </div>
  )
}
