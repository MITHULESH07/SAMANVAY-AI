import { ChatOpenAI } from "@langchain/openai";

export function getLlmConfig() {
  const provider = (process.env.LLM_PROVIDER || "openai").toLowerCase();
  
  let defaultBaseUrl = undefined;
  let defaultModel = "gpt-4o-mini";

  if (provider === "openrouter") {
    defaultBaseUrl = "https://openrouter.ai/api/v1";
    defaultModel = "openai/gpt-4o-mini";
  } else if (provider === "groq") {
    defaultBaseUrl = "https://api.groq.com/openai/v1";
    defaultModel = "llama-3.3-70b-versatile";
  }

  const model = process.env.LLM_MODEL || defaultModel;
  const apiKey =
    process.env.LLM_API_KEY ||
    process.env.OPENROUTER_API_KEY ||
    process.env.OPENAI_API_KEY ||
    process.env.GROQ_API_KEY ||
    "";
  const baseUrl = process.env.LLM_BASE_URL || defaultBaseUrl;
  const temperature = parseFloat(process.env.LLM_TEMPERATURE || "0");

  return {
    provider,
    model,
    apiKey,
    baseUrl,
    temperature,
    isConfigured: Boolean(apiKey && apiKey.trim().length > 0),
  };
}

export function isLlmConfigured() {
  return getLlmConfig().isConfigured;
}

export function getLlmMetadata() {
  const cfg = getLlmConfig();
  return {
    provider: cfg.provider,
    model: cfg.model,
    isConfigured: cfg.isConfigured,
    temperature: cfg.temperature,
    baseUrl: cfg.baseUrl ? cfg.baseUrl : "default",
  };
}

export function createLlmClient() {
  const cfg = getLlmConfig();
  if (!cfg.isConfigured) {
    return null;
  }

  const headers = {};
  if (cfg.provider === "openrouter" || (cfg.baseUrl && cfg.baseUrl.includes("openrouter.ai"))) {
    headers["HTTP-Referer"] = "http://localhost:5173";
    headers["X-Title"] = "Samanvay AI";
  }

  return new ChatOpenAI({
    model: cfg.model,
    modelName: cfg.model,
    apiKey: cfg.apiKey,
    openAIApiKey: cfg.apiKey,
    configuration: {
      apiKey: cfg.apiKey,
      baseURL: cfg.baseUrl,
      defaultHeaders: Object.keys(headers).length > 0 ? headers : undefined,
    },
    temperature: cfg.temperature,
    maxRetries: 2,
    timeout: 20000,
  });
}

