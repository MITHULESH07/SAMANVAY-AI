# syntax=docker/dockerfile:1
# PR-3.2 (PRA-004): Production multi-stage Dockerfile for SAMANVAY AI Python ChromaDB Vector Service.
# Build from the repository root:
#   docker build -f backend-spring/rag-chroma/Dockerfile -t samanvay/rag-chroma:local .
#
# NOTE: Mount a persistent volume at /var/lib/samanvay/chromadb so indexed vectors survive container restarts.

FROM python:3.12.9-slim-bookworm AS builder

ENV PIP_NO_CACHE_DIR=1 \
    PIP_DISABLE_PIP_VERSION_CHECK=1

WORKDIR /build

RUN python -m venv /opt/venv
ENV PATH="/opt/venv/bin:${PATH}"

COPY backend-spring/rag-chroma/requirements.txt ./requirements.txt
RUN pip install --no-cache-dir -r requirements.txt


FROM python:3.12.9-slim-bookworm AS runtime

LABEL org.opencontainers.image.title="samanvay-rag-chroma" \
      org.opencontainers.image.description="SAMANVAY AI ChromaDB Vector Service (FastAPI + ChromaDB)" \
      org.opencontainers.image.vendor="SAMANVAY AI"

RUN apt-get update \
 && apt-get install -y --no-install-recommends \
      ca-certificates \
 && rm -rf /var/lib/apt/lists/*

# Create dedicated non-root runtime user and group (UID/GID 10001).
RUN groupadd --gid 10001 --system samanvay \
 && useradd --uid 10001 --gid 10001 --system --no-create-home --shell /usr/sbin/nologin samanvay

# Copy pre-built virtual environment from builder.
COPY --from=builder --chown=10001:10001 /opt/venv /opt/venv

WORKDIR /app
COPY --chown=10001:10001 backend-spring/rag-chroma/chroma_server.py ./chroma_server.py

# Prepare writable persistent storage and embedding cache directories owned by non-root user.
RUN mkdir -p /var/lib/samanvay/chromadb /var/cache/samanvay/cache \
 && chown -R 10001:10001 /var/lib/samanvay /var/cache/samanvay

ENV PATH="/opt/venv/bin:${PATH}" \
    PYTHONDONTWRITEBYTECODE=1 \
    PYTHONUNBUFFERED=1 \
    ANONYMIZED_TELEMETRY=FALSE \
    CHROMA_HOST=0.0.0.0 \
    CHROMA_PORT=8002 \
    CHROMA_PERSIST_DIR=/var/lib/samanvay/chromadb \
    XDG_CACHE_HOME=/var/cache/samanvay/cache

USER 10001:10001

VOLUME ["/var/lib/samanvay/chromadb"]

EXPOSE 8002

# Probes FastAPI /health and verifies JSON {"ok": true} against the live ChromaDB collection.
HEALTHCHECK --interval=30s --timeout=5s --start-period=30s --retries=3 \
  CMD python -c "import json,os,urllib.request; p=os.getenv('CHROMA_PORT','8002'); r=urllib.request.urlopen(f'http://127.0.0.1:{p}/health',timeout=4); d=json.loads(r.read().decode()); assert r.status==200 and d.get('ok') is True" || exit 1

# Exec-form entrypoint ensures Python/Uvicorn runs as PID 1 and handles SIGTERM directly.
ENTRYPOINT ["python", "/app/chroma_server.py"]
