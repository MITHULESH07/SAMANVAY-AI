# syntax=docker/dockerfile:1
# PR-3.2 (PRA-004): Production multi-stage Dockerfile for SAMANVAY AI React 19 + Vite Frontend.
# Build from the repository root:
#   docker build -f frontend/Dockerfile -t samanvay/frontend:local .
#
# By default, VITE_API_URL is empty so the built SPA calls relative /api/... endpoints
# proxied privately to API_GATEWAY_URL by nginx (no hardcoded localhost or secrets).
# Do NOT pass secrets via VITE_* build arguments (they are embedded in public browser bundles).

FROM node:22.14.0-alpine AS build

WORKDIR /app

# Install dependencies reproducibly using package-lock.json.
COPY frontend/package.json frontend/package-lock.json ./
RUN npm ci

# Copy only frontend source/build files (never .env files or unrelated repo assets).
COPY frontend/index.html frontend/vite.config.js frontend/postcss.config.js frontend/tailwind.config.js ./
COPY frontend/public ./public
COPY frontend/src ./src

# Optional non-secret public API base URL (leave empty for same-origin /api reverse proxy).
ARG VITE_API_URL=""
ENV VITE_API_URL=${VITE_API_URL}

RUN npm run build


FROM nginxinc/nginx-unprivileged:1.27.5-alpine AS runtime

LABEL org.opencontainers.image.title="samanvay-frontend" \
      org.opencontainers.image.description="SAMANVAY AI React 19 Frontend (Nginx unprivileged)" \
      org.opencontainers.image.vendor="SAMANVAY AI"

# Restrict envsubst to API_GATEWAY_URL so Nginx runtime variables ($uri, $host, etc.) stay intact.
ENV API_GATEWAY_URL=http://api-gateway:3001 \
    NGINX_ENVSUBST_FILTER=API_GATEWAY_URL

COPY frontend/nginx.conf /etc/nginx/templates/default.conf.template
COPY --from=build --chown=101:101 /app/dist /usr/share/nginx/html

# Explicit non-root runtime user provided by nginx-unprivileged (UID/GID 101).
USER 101:101

EXPOSE 8080

# Static Nginx process liveness check (does not verify upstream API Gateway readiness).
HEALTHCHECK --interval=30s --timeout=5s --start-period=10s --retries=3 \
  CMD wget -qO- "http://127.0.0.1:8080/healthz" >/dev/null 2>&1 || exit 1
