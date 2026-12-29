import { getCitizenToken, refreshAccessToken } from "./api";

const API_BASE = (import.meta.env.VITE_API_URL || "").replace(/\/$/, "") + "/api";

/**
 * Phase 7.5 — Fetch-based SSE client.
 * Never places JWT access/refresh tokens in URL query parameters!
 * Sends Authorization: Bearer <accessToken> and Last-Event-ID headers,
 * parses SSE frames via ReadableStream, handles single-flight token refresh,
 * and reconnects with bounded exponential backoff + jitter.
 */
export function connectScopedSse(path, { onEvent, onStatusChange, onRevoked } = {}) {
  let closed = false;
  let controller = null;
  let timerId = null;
  let attempt = 0;
  let lastEventId = "";
  const seenIds = new Set();

  const notifyStatus = (status) => {
    if (onStatusChange) onStatusChange(status);
  };

  const scheduleReconnect = () => {
    if (closed) return;
    attempt = Math.min(attempt + 1, 6);
    const base = Math.min(30_000, 1_000 * Math.pow(2, attempt - 1));
    const jitter = Math.floor(Math.random() * 500);
    timerId = setTimeout(run, base + jitter);
  };

  const dispatchFrame = (frame) => {
    let eventName = "message";
    let eventId = "";
    const dataLines = [];
    for (const rawLine of frame.split(/\r?\n/)) {
      if (!rawLine || rawLine.startsWith(":")) continue;
      const idx = rawLine.indexOf(":");
      const field = idx >= 0 ? rawLine.slice(0, idx) : rawLine;
      const value = idx >= 0 ? rawLine.slice(idx + 1).replace(/^ /, "") : "";
      if (field === "event") eventName = value;
      else if (field === "id") eventId = value;
      else if (field === "data") dataLines.push(value);
    }
    if (eventId) lastEventId = eventId;
    const dataStr = dataLines.join("\n");
    if (eventName === "heartbeat" || eventName === "connected" || eventName === "cursor-reset") {
      return "ok";
    }
    if (eventName === "auth-revoked") {
      closed = true;
      notifyStatus("revoked");
      if (onRevoked) onRevoked();
      return "stop";
    }
    if (eventName === "auth-expired") {
      return "refresh";
    }
    if (eventId) {
      if (seenIds.has(eventId)) return "ok";
      seenIds.add(eventId);
      if (seenIds.size > 500) {
        const first = seenIds.values().next().value;
        seenIds.delete(first);
      }
    }
    if (onEvent && dataStr) {
      try {
        onEvent({ id: eventId, type: eventName, data: JSON.parse(dataStr) });
      } catch {
        onEvent({ id: eventId, type: eventName, data: dataStr });
      }
    }
    return "ok";
  };

  const run = async () => {
    if (closed) return;
    let token = getCitizenToken();
    if (!token) {
      notifyStatus("disconnected");
      return;
    }

    controller = new AbortController();
    const headers = {
      Authorization: `Bearer ${token}`,
      Accept: "text/event-stream",
    };
    if (lastEventId) headers["Last-Event-ID"] = lastEventId;

    try {
      const res = await fetch(`${API_BASE}${path}`, {
        method: "GET",
        headers,
        credentials: "include",
        signal: controller.signal,
      });

      if (res.status === 401) {
        const renewed = await refreshAccessToken();
        if (renewed && !closed) {
          attempt = 0;
          scheduleReconnect();
        } else {
          notifyStatus("disconnected");
        }
        return;
      }
      if (res.status === 403) {
        closed = true;
        notifyStatus("revoked");
        if (onRevoked) onRevoked();
        return;
      }
      if (!res.ok || !res.body) {
        notifyStatus("fallback");
        scheduleReconnect();
        return;
      }

      attempt = 0;
      notifyStatus("connected");

      const reader = res.body.getReader();
      const decoder = new TextDecoder("utf-8");
      let buffer = "";
      let needsRefresh = false;

      while (!closed) {
        const { value, done } = await reader.read();
        if (done) break;
        buffer += decoder.decode(value, { stream: true });
        let sep;
        while ((sep = buffer.indexOf("\n\n")) !== -1) {
          const frame = buffer.slice(0, sep);
          buffer = buffer.slice(sep + 2);
          const action = dispatchFrame(frame);
          if (action === "stop") return;
          if (action === "refresh") {
            needsRefresh = true;
            break;
          }
        }
        if (needsRefresh) break;
      }

      if (needsRefresh && !closed) {
        await refreshAccessToken();
      }
      if (!closed) {
        notifyStatus("fallback");
        scheduleReconnect();
      }
    } catch (err) {
      if (closed || err?.name === "AbortError") return;
      notifyStatus("fallback");
      scheduleReconnect();
    }
  };

  run();

  return () => {
    closed = true;
    if (timerId) clearTimeout(timerId);
    if (controller) controller.abort();
  };
}
