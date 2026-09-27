import { ChatPromptTemplate } from "@langchain/core/prompts";
import { SYSTEM_PROMPT, USER_PROMPT_TEMPLATE } from "./prompts.js";
import { PlanSchema } from "./schemas.js";
import { createLlmClient } from "./llm.js";

export function createPlannerChain() {
  const llm = createLlmClient();
  if (!llm) return null;

  const prompt = ChatPromptTemplate.fromMessages([
    ["system", SYSTEM_PROMPT.replace(/\{/g, "{{").replace(/\}/g, "}}")],
    ["human", USER_PROMPT_TEMPLATE],
  ]);

  // Use LangChain structured output binding
  const structuredLlm = llm.withStructuredOutput(PlanSchema, { name: "structured_plan" });

  return prompt.pipe(structuredLlm);
}

export async function runPlannerChain(query) {
  const llm = createLlmClient();
  if (!llm) {
    throw new Error("LLM client not configured (missing API credentials)");
  }

  const prompt = ChatPromptTemplate.fromMessages([
    ["system", SYSTEM_PROMPT.replace(/\{/g, "{{").replace(/\}/g, "}}")],
    ["human", USER_PROMPT_TEMPLATE],
  ]);

  try {
    const structuredLlm = llm.withStructuredOutput(PlanSchema, { name: "structured_plan" });
    const chain = prompt.pipe(structuredLlm);
    const rawOutput = await chain.invoke({ query });
    if (rawOutput && typeof rawOutput === "object" && Object.keys(rawOutput).length > 0) {
      return rawOutput;
    }
  } catch (err) {
    // If provider / model does not support tool calling / structured output binding,
    // fallback to direct prompt execution and extract JSON from completion text.
    const chain = prompt.pipe(llm);
    const response = await chain.invoke({ query });
    const content = typeof response === "string" ? response : response?.content;
    if (content) {
      const match = content.match(/\{[\s\S]*\}/);
      if (match) {
        return JSON.parse(match[0]);
      }
      return JSON.parse(content);
    }
    throw err;
  }
}
