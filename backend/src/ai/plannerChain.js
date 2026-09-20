import { ChatPromptTemplate } from "@langchain/core/prompts";
import { SYSTEM_PROMPT, USER_PROMPT_TEMPLATE } from "./prompts.js";
import { PlanSchema } from "./schemas.js";
import { createLlmClient } from "./llm.js";

export function createPlannerChain() {
  const llm = createLlmClient();
  if (!llm) return null;

  const prompt = ChatPromptTemplate.fromMessages([
    ["system", SYSTEM_PROMPT],
    ["human", USER_PROMPT_TEMPLATE],
  ]);

  // Use LangChain structured output binding
  const structuredLlm = llm.withStructuredOutput(PlanSchema, { name: "structured_plan" });

  return prompt.pipe(structuredLlm);
}

export async function runPlannerChain(query) {
  const chain = createPlannerChain();
  if (!chain) {
    throw new Error("LLM client not configured (missing API credentials)");
  }

  const rawOutput = await chain.invoke({ query });
  return rawOutput;
}
