# Stage 1: Build Frontend
FROM node:20-alpine AS frontend-builder
WORKDIR /app/frontend

COPY frontend/package*.json ./
RUN npm ci

COPY frontend/ ./
RUN npm run build

# Stage 2: Production Runtime (Backend + Static Frontend + Local Knowledge Base)
FROM node:20-alpine AS runtime
WORKDIR /app

ENV NODE_ENV=production
ENV PORT=3001
ENV OPENRAG_ENABLED=false

COPY backend/package*.json ./backend/
RUN npm --prefix backend ci --omit=dev

COPY backend/src ./backend/src
COPY knowledge ./knowledge
COPY --from=frontend-builder /app/frontend/dist ./frontend/dist

EXPOSE 3001

HEALTHCHECK --interval=30s --timeout=5s --start-period=10s --retries=3 \
  CMD wget -qO- http://127.0.0.1:3001/api/health || exit 1

CMD ["node", "backend/src/server.js"]
