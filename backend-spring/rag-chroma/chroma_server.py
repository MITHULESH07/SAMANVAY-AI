import json
import os
import urllib.error
import urllib.request
from pathlib import Path
from typing import Any, Dict, List, Optional

import chromadb
from fastapi import FastAPI, HTTPException
from fastapi.middleware.cors import CORSMiddleware
from pydantic import BaseModel, Field

BASE_DIR = Path(__file__).resolve().parent
DEFAULT_PERSIST_DIR = (BASE_DIR.parent.parent / "knowledge" / "uploads" / "chromadb").resolve()
PERSIST_DIR = Path(os.getenv("CHROMA_PERSIST_DIR", str(DEFAULT_PERSIST_DIR))).resolve()
OLLAMA_URL = os.getenv("OLLAMA_BASE_URL", "http://127.0.0.1:11434").rstrip("/")
OLLAMA_EMBED_MODEL = os.getenv("OLLAMA_EMBED_MODEL", "qwen3-embedding:0.6b")
COLLECTION_PREFIX = os.getenv("CHROMA_COLLECTION", "samanvay_rag")
USE_OLLAMA_EMBED = os.getenv("USE_OLLAMA_EMBED", "auto").lower()  # auto | true | false

PERSIST_DIR.mkdir(parents=True, exist_ok=True)

app = FastAPI(title="Samanvay AI ChromaDB Vector Service")
app.add_middleware(
    CORSMiddleware,
    allow_origins=["*"],
    allow_methods=["*"],
    allow_headers=["*"],
)

_client: Optional[chromadb.PersistentClient] = None


def get_client() -> chromadb.PersistentClient:
    global _client
    if _client is None:
        _client = chromadb.PersistentClient(path=str(PERSIST_DIR))
    return _client


def _ollama_embed(texts: List[str]) -> Optional[List[List[float]]]:
    if USE_OLLAMA_EMBED == "false" or not texts:
        return None
    payload = json.dumps({"model": OLLAMA_EMBED_MODEL, "input": texts}).encode("utf-8")
    req = urllib.request.Request(
        f"{OLLAMA_URL}/api/embed",
        data=payload,
        headers={"Content-Type": "application/json"},
        method="POST",
    )
    try:
        with urllib.request.urlopen(req, timeout=30) as resp:
            data = json.loads(resp.read().decode("utf-8"))
            embeddings = data.get("embeddings")
            if isinstance(embeddings, list) and len(embeddings) == len(texts):
                return embeddings
    except (urllib.error.URLError, TimeoutError, ValueError, OSError):
        if USE_OLLAMA_EMBED == "true":
            raise
    return None


def _ollama_available() -> bool:
    if USE_OLLAMA_EMBED == "false":
        return False
    try:
        with urllib.request.urlopen(f"{OLLAMA_URL}/api/tags", timeout=1.5) as resp:
            if resp.status == 200:
                data = json.loads(resp.read().decode("utf-8"))
                models = [m.get("name", "") for m in data.get("models", [])]
                return any(m == OLLAMA_EMBED_MODEL or m.startswith(OLLAMA_EMBED_MODEL.split(":")[0]) for m in models)
    except Exception:
        return False
    return False


def _get_collection(backend: str):
    name = f"{COLLECTION_PREFIX}_{backend}"
    return get_client().get_or_create_collection(
        name=name,
        metadata={"hnsw:space": "cosine", "embedding_backend": backend},
    )


def _active_backend() -> str:
    if USE_OLLAMA_EMBED == "true":
        return "ollama"
    if USE_OLLAMA_EMBED == "auto" and _ollama_available():
        return "ollama"
    return "default"


class ChunkInput(BaseModel):
    chunkId: str
    text: str
    metadata: Dict[str, Any] = Field(default_factory=dict)


class UpsertRequest(BaseModel):
    docId: str
    chunks: List[ChunkInput]


class QueryRequest(BaseModel):
    query: str
    topK: int = 5
    where: Optional[Dict[str, Any]] = None


def _clean_metadata(doc_id: str, meta: Dict[str, Any]) -> Dict[str, Any]:
    cleaned: Dict[str, Any] = {"docId": str(doc_id)}
    for k, v in (meta or {}).items():
        if v is None:
            continue
        if isinstance(v, (str, int, float, bool)):
            cleaned[k] = v
        else:
            cleaned[k] = str(v)
    return cleaned


@app.get("/health")
def health():
    backend = _active_backend()
    col = _get_collection(backend)
    return {
        "ok": True,
        "service": "chroma-vector-service",
        "persistDir": str(PERSIST_DIR),
        "collection": col.name,
        "vectorCount": col.count(),
        "embeddingBackend": backend,
        "ollamaModel": OLLAMA_EMBED_MODEL if backend == "ollama" else None,
    }


@app.post("/upsert")
def upsert_document(req: UpsertRequest):
    if not req.docId.strip():
        raise HTTPException(status_code=400, detail="docId is required")
    if not req.chunks:
        return {"ok": True, "docId": req.docId, "upserted": 0, "embeddingBackend": _active_backend()}

    ids = [c.chunkId for c in req.chunks]
    texts = [c.text for c in req.chunks]
    metadatas = [_clean_metadata(req.docId, c.metadata) for c in req.chunks]

    embeddings = _ollama_embed(texts)
    backend = "ollama" if embeddings is not None else "default"
    col = _get_collection(backend)

    # Remove old vectors for this docId before upserting to prevent stale chunks
    try:
        col.delete(where={"docId": req.docId})
    except Exception:
        pass

    if embeddings is not None:
        col.upsert(ids=ids, documents=texts, metadatas=metadatas, embeddings=embeddings)
    else:
        col.upsert(ids=ids, documents=texts, metadatas=metadatas)

    return {
        "ok": True,
        "docId": req.docId,
        "collection": col.name,
        "upserted": len(ids),
        "vectorCount": col.count(),
        "embeddingBackend": backend,
        "embeddingModel": OLLAMA_EMBED_MODEL if backend == "ollama" else "all-MiniLM-L6-v2",
    }


@app.post("/query")
def query_vectors(req: QueryRequest):
    query = (req.query or "").strip()
    if not query:
        raise HTTPException(status_code=400, detail="query is required")
    top_k = max(1, min(req.topK, 20))

    # Prefer ollama collection when available and populated, else default
    candidates = []
    if _ollama_available():
        candidates.append("ollama")
    candidates.append("default")

    for backend in candidates:
        col = _get_collection(backend)
        if col.count() == 0:
            continue

        kwargs: Dict[str, Any] = {
            "n_results": min(top_k, col.count()),
            "include": ["documents", "metadatas", "distances"],
        }
        if req.where:
            kwargs["where"] = req.where

        if backend == "ollama":
            emb = _ollama_embed([query])
            if emb is None:
                continue
            kwargs["query_embeddings"] = emb
        else:
            kwargs["query_texts"] = [query]

        res = col.query(**kwargs)
        docs = (res.get("documents") or [[]])[0]
        metas = (res.get("metadatas") or [[]])[0]
        dists = (res.get("distances") or [[]])[0]
        ids = (res.get("ids") or [[]])[0]

        matches = []
        for idx, text in enumerate(docs):
            distance = float(dists[idx]) if idx < len(dists) else 1.0
            similarity = max(0.0, min(1.0, 1.0 - distance))
            matches.append({
                "chunkId": ids[idx] if idx < len(ids) else "",
                "text": text,
                "metadata": metas[idx] if idx < len(metas) else {},
                "distance": round(distance, 4),
                "score": round(similarity, 4),
            })

        return {
            "ok": True,
            "collection": col.name,
            "embeddingBackend": backend,
            "embeddingModel": OLLAMA_EMBED_MODEL if backend == "ollama" else "all-MiniLM-L6-v2",
            "matches": matches,
        }

    return {
        "ok": True,
        "collection": f"{COLLECTION_PREFIX}_{_active_backend()}",
        "embeddingBackend": _active_backend(),
        "matches": [],
    }


@app.delete("/documents/{doc_id}")
def delete_document(doc_id: str):
    deleted_from = []
    for backend in ("ollama", "default"):
        try:
            col = _get_collection(backend)
            col.delete(where={"docId": doc_id})
            deleted_from.append(col.name)
        except Exception:
            pass
    return {"ok": True, "deletedDocId": doc_id, "collections": deleted_from}


if __name__ == "__main__":
    import uvicorn

    host = os.getenv("CHROMA_HOST", "127.0.0.1")
    port = int(os.getenv("CHROMA_PORT", "8002"))
    uvicorn.run(app, host=host, port=port)
