// OpenRAG Client — communicates with external OpenRAG service (FastAPI / OpenSearch / Docling)
// Supports REST search/chat endpoints, MCP ping, and live health status probes.

export class OpenRagClient {
  constructor(config = {}) {
    this.baseUrl = (config.baseUrl || process.env.OPENRAG_BASE_URL || "http://localhost:8000").replace(/\/$/, "");
    this.apiKey = config.apiKey || process.env.OPENRAG_API_KEY || "";
    this.mcpUrl = (config.mcpUrl || process.env.OPENRAG_MCP_URL || `${this.baseUrl}/mcp`).replace(/\/$/, "");
    this.enabled = config.enabled !== undefined ? config.enabled : (process.env.OPENRAG_ENABLED !== "false");
    this.timeoutMs = config.timeoutMs || 4000;
  }

  getHeaders() {
    const headers = {
      "Content-Type": "application/json",
      "Accept": "application/json",
    };
    if (this.apiKey) {
      headers["X-API-Key"] = this.apiKey;
      headers["Authorization"] = `Bearer ${this.apiKey}`;
    }
    return headers;
  }

  async healthCheck() {
    if (!this.enabled) {
      return {
        status: "DISABLED",
        ok: false,
        latencyMs: 0,
        message: "OpenRAG integration is disabled via OPENRAG_ENABLED=false",
      };
    }

    const start = Date.now();
    try {
      const controller = new AbortController();
      const timeoutId = setTimeout(() => controller.abort(), this.timeoutMs);

      // Check /v1/status or /health or root
      let response = null;
      try {
        response = await fetch(`${this.baseUrl}/v1/status`, {
          method: "GET",
          headers: this.getHeaders(),
          signal: controller.signal,
        });
      } catch {
        // Fallback to /health or /
        try {
          response = await fetch(`${this.baseUrl}/health`, {
            method: "GET",
            headers: this.getHeaders(),
            signal: controller.signal,
          });
        } catch {
          // Fallback probe
          response = await fetch(`${this.baseUrl}/`, {
            method: "GET",
            headers: this.getHeaders(),
            signal: controller.signal,
          });
        }
      } finally {
        clearTimeout(timeoutId);
      }

      const latencyMs = Date.now() - start;
      if (response && (response.ok || response.status === 200 || response.status === 404)) {
        return {
          status: "HEALTHY",
          ok: true,
          latencyMs,
          url: this.baseUrl,
          message: "OpenRAG service is responsive",
        };
      }

      return {
        status: "DEGRADED",
        ok: false,
        latencyMs,
        url: this.baseUrl,
        message: `OpenRAG returned status ${response?.status || "unknown"}`,
      };
    } catch (err) {
      return {
        status: "OFFLINE",
        ok: false,
        latencyMs: Date.now() - start,
        url: this.baseUrl,
        message: err.name === "AbortError" ? "Connection timed out" : (err.message || "Failed to connect to OpenRAG"),
      };
    }
  }

  async searchKnowledge(query, options = {}) {
    if (!this.enabled) {
      throw new Error("OpenRAG is disabled");
    }

    const controller = new AbortController();
    const timeoutId = setTimeout(() => controller.abort(), this.timeoutMs);

    try {
      // Try search endpoint
      const response = await fetch(`${this.baseUrl}/v1/search`, {
        method: "POST",
        headers: this.getHeaders(),
        body: JSON.stringify({
          query,
          limit: options.limit || 4,
          filter: options.filter || {},
        }),
        signal: controller.signal,
      });

      if (!response.ok) {
        throw new Error(`OpenRAG search failed with status ${response.status}`);
      }

      const data = await response.json();
      return data;
    } finally {
      clearTimeout(timeoutId);
    }
  }

  async askKnowledge(query, options = {}) {
    if (!this.enabled) {
      throw new Error("OpenRAG is disabled");
    }

    const controller = new AbortController();
    const timeoutId = setTimeout(() => controller.abort(), this.timeoutMs);

    try {
      // Try chat/ask endpoint
      const response = await fetch(`${this.baseUrl}/v1/chat`, {
        method: "POST",
        headers: this.getHeaders(),
        body: JSON.stringify({
          message: query,
          stream: false,
          context: options.context || {},
        }),
        signal: controller.signal,
      });

      if (!response.ok) {
        throw new Error(`OpenRAG ask failed with status ${response.status}`);
      }

      const data = await response.json();
      return data;
    } finally {
      clearTimeout(timeoutId);
    }
  }
}

export const defaultOpenRagClient = new OpenRagClient();
