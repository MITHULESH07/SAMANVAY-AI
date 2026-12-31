# syntax=docker/dockerfile:1
# PR-3.2 (PRA-004): Production multi-stage Dockerfile for SAMANVAY AI Python Voice Service.
# Build from the repository root:
#   docker build -f backend-spring/voice/Dockerfile -t samanvay/voice:local .
#
# NOTE: faster-whisper models are NOT downloaded during image build.
# Mount a persistent volume at /var/cache/samanvay so downloaded Whisper models survive container restarts.

FROM python:3.12.9-slim-bookworm AS builder

ENV PIP_NO_CACHE_DIR=1 \
    PIP_DISABLE_PIP_VERSION_CHECK=1

WORKDIR /build

RUN python -m venv /opt/venv
ENV PATH="/opt/venv/bin:${PATH}"

COPY backend-spring/voice/requirements.txt ./requirements.txt
RUN pip install --no-cache-dir -r requirements.txt


FROM python:3.12.9-slim-bookworm AS runtime

LABEL org.opencontainers.image.title="samanvay-voice" \
      org.opencontainers.image.description="SAMANVAY AI Python Voice Service (FastAPI + faster-whisper + pyttsx3)" \
      org.opencontainers.image.vendor="SAMANVAY AI"

# Install minimal runtime OS libraries required for pyttsx3 TTS (espeak-ng) and TLS roots.
RUN apt-get update \
 && apt-get install -y --no-install-recommends \
      ca-certificates \
      espeak-ng \
      libespeak1 \
 && rm -rf /var/lib/apt/lists/*

# Create dedicated non-root runtime user and group (UID/GID 10001).
RUN groupadd --gid 10001 --system samanvay \
 && useradd --uid 10001 --gid 10001 --system --no-create-home --shell /usr/sbin/nologin samanvay

# Copy pre-built virtual environment from builder (no compilers/pip cache clutter).
COPY --from=builder --chown=10001:10001 /opt/venv /opt/venv

WORKDIR /app
COPY --chown=10001:10001 backend-spring/voice/voice_server.py ./voice_server.py

# Prepare writable model/cache directories owned by non-root user.
RUN mkdir -p /var/cache/samanvay/huggingface /var/cache/samanvay/cache \
 && chown -R 10001:10001 /var/cache/samanvay

ENV PATH="/opt/venv/bin:${PATH}" \
    PYTHONDONTWRITEBYTECODE=1 \
    PYTHONUNBUFFERED=1 \
    VOICE_HOST=0.0.0.0 \
    VOICE_PORT=8001 \
    WHISPER_MODEL=base \
    WHISPER_DEVICE=cpu \
    WHISPER_COMPUTE=int8 \
    HF_HOME=/var/cache/samanvay/huggingface \
    XDG_CACHE_HOME=/var/cache/samanvay/cache

USER 10001:10001

VOLUME ["/var/cache/samanvay"]

EXPOSE 8001

# Probes the FastAPI /health endpoint and verifies JSON {"ok": true}.
# NOTE: Does not force Whisper model download on healthcheck; whisperLoaded reports model load state.
HEALTHCHECK --interval=30s --timeout=5s --start-period=30s --retries=3 \
  CMD python -c "import json,os,urllib.request; p=os.getenv('VOICE_PORT','8001'); r=urllib.request.urlopen(f'http://127.0.0.1:{p}/health',timeout=4); d=json.loads(r.read().decode()); assert r.status==200 and d.get('ok') is True" || exit 1

# Exec-form entrypoint ensures Python/Uvicorn runs as PID 1 and handles SIGTERM directly.
ENTRYPOINT ["python", "/app/voice_server.py"]
