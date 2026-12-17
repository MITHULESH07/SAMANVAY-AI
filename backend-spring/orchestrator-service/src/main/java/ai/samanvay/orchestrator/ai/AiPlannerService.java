package ai.samanvay.orchestrator.ai;

import ai.samanvay.common.model.PlanModels;
import ai.samanvay.common.util.IdGenerator;
import org.springframework.stereotype.Service;

import java.util.*;

@Service
public class AiPlannerService {

    private final LlmClientService llmClient;
    private final PlanValidatorService validator;
    private final FallbackPlannerService fallbackPlanner;
    private final PlannerEvaluationService evaluationService;

    public AiPlannerService(LlmClientService llmClient, PlanValidatorService validator,
                            FallbackPlannerService fallbackPlanner, PlannerEvaluationService evaluationService) {
        this.llmClient = llmClient;
        this.validator = validator;
        this.fallbackPlanner = fallbackPlanner;
        this.evaluationService = evaluationService;
    }

    public PlanModels.ExecutionPlan planRequestWithAi(String query, String requestId) {
        long start = System.currentTimeMillis();
        Map<String, Object> llmMeta = llmClient.getLlmMetadata();
        String modelName = String.valueOf(llmMeta.get("model"));

        if (!llmClient.isLlmConfigured()) {
            PlanModels.ExecutionPlan fb = fallbackPlanner.planRequest(query);
            PlanValidatorService.ValidationResult check = validator.validatePlan(fb);
            long latencyMs = System.currentTimeMillis() - start;

            if (!check.isValid()) {
                return recordFailure(requestId, query, "fallback", "rule-based", null, latencyMs, check.errors());
            }

            evaluationService.recordEvaluation(requestId, query, "fallback", "rule-based", null,
                    check.sanitizedPlan().getIntent(), check.sanitizedPlan().getTasks().size(),
                    latencyMs, false, true, List.of());

            return withMeta(check.sanitizedPlan(), "fallback", "rule-based", null, true, false, latencyMs, null, null);
        }

        try {
            String rawOutput = llmClient.runPlannerChain(query);
            PlanValidatorService.ValidationResult validation = validator.validatePlan(rawOutput);
            long latencyMs = System.currentTimeMillis() - start;

            if (validation.isValid()) {
                evaluationService.recordEvaluation(requestId, query, "llm", "spring-llm", modelName,
                        validation.sanitizedPlan().getIntent(), validation.sanitizedPlan().getTasks().size(),
                        latencyMs, false, true, List.of());
                return withMeta(validation.sanitizedPlan(), "llm", "spring-llm", modelName, true, false, latencyMs, null, null);
            }

            PlanModels.ExecutionPlan fb = fallbackPlanner.planRequest(query);
            PlanValidatorService.ValidationResult fbCheck = validator.validatePlan(fb);
            if (!fbCheck.isValid()) {
                return recordFailure(requestId, query, "llm", "spring-llm", modelName, latencyMs, validation.errors());
            }

            evaluationService.recordEvaluation(requestId, query, "llm", "spring-llm", modelName,
                    fbCheck.sanitizedPlan().getIntent(), fbCheck.sanitizedPlan().getTasks().size(),
                    latencyMs, true, false, validation.errors());
            return withMeta(fbCheck.sanitizedPlan(), "fallback", "rule-based", modelName, false, true, latencyMs, validation.errors(), null);
        } catch (Exception e) {
            long latencyMs = System.currentTimeMillis() - start;
            PlanModels.ExecutionPlan fb = fallbackPlanner.planRequest(query);
            PlanValidatorService.ValidationResult fbCheck = validator.validatePlan(fb);
            if (!fbCheck.isValid()) {
                return recordFailure(requestId, query, "llm", "spring-llm", modelName, latencyMs, List.of(e.getMessage()));
            }
            evaluationService.recordEvaluation(requestId, query, "llm", "spring-llm", modelName,
                    fbCheck.sanitizedPlan().getIntent(), fbCheck.sanitizedPlan().getTasks().size(),
                    latencyMs, true, false, List.of(e.getMessage()));
            return withMeta(fbCheck.sanitizedPlan(), "fallback", "rule-based", modelName, false, true, latencyMs, null, e.getMessage());
        }
    }

    public PlanModels.ExecutionPlan planLegacyTasks(String query) {
        return fallbackPlanner.planRequest(query);
    }

    private PlanModels.ExecutionPlan recordFailure(String requestId, String query, String plannerType,
                                                   String framework, String model, long latencyMs, List<String> errors) {
        evaluationService.recordEvaluation(requestId, query, plannerType, framework, model, "UNKNOWN", 0, latencyMs, true, false, errors);
        PlanModels.ExecutionPlan fail = new PlanModels.ExecutionPlan();
        fail.setSuccess(false);
        fail.setStage("planning");
        fail.setErrorCode("PLAN_GENERATION_FAILED");
        fail.setMessage("Unable to generate a valid execution plan.");
        fail.setValidationErrors(errors);
        fail.setPlanId(IdGenerator.genPlanId());
        fail.setRequestId(requestId);
        fail.setQuery(query);
        fail.setIntent("UNKNOWN");
        fail.setEntities(new PlanModels.Entities());
        fail.setTasks(List.of());
        PlanModels.PlannerMeta meta = new PlanModels.PlannerMeta();
        meta.setType("none");
        meta.setFramework("none");
        meta.setModel(model);
        meta.setValidationPassed(false);
        meta.setFallbackUsed(true);
        meta.setValidationErrors(errors);
        meta.setLatencyMs(latencyMs);
        fail.setPlannerMeta(meta);
        return fail;
    }

    private PlanModels.ExecutionPlan withMeta(PlanModels.ExecutionPlan plan, String type, String framework,
                                              String model, boolean validationPassed, boolean fallbackUsed,
                                              long latencyMs, List<String> validationErrors, String error) {
        plan.setSuccess(true);
        String source = "llm".equals(type) ? "llm" : "fallback";
        plan.setPlannerSource(source);

        PlanModels.PlannerMeta meta = new PlanModels.PlannerMeta();
        meta.setType(type);
        meta.setFramework(framework);
        meta.setModel(model);
        meta.setPlannerSource(source);
        meta.setValidationPassed(validationPassed);
        meta.setFallbackUsed(fallbackUsed);
        meta.setLatencyMs(latencyMs);
        meta.setValidationErrors(validationErrors);
        meta.setError(error);
        plan.setPlannerMeta(meta);
        return plan;
    }
}
