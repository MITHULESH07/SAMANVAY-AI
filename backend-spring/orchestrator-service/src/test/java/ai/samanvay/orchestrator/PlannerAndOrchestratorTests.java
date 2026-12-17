package ai.samanvay.orchestrator;

import ai.samanvay.common.model.PlanModels;
import ai.samanvay.orchestrator.ai.FallbackPlannerService;
import ai.samanvay.orchestrator.ai.PlanValidatorService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest
class PlannerAndOrchestratorTests {

    @Autowired
    private FallbackPlannerService fallbackPlanner;

    @Autowired
    private PlanValidatorService validator;

    @Test
    void fallbackPlannerBuildsMultiServicePlan() {
        PlanModels.ExecutionPlan plan = fallbackPlanner.planRequest(
                "I moved to Bengaluru and want to apply for an income certificate and check eligible schemes");
        assertEquals("MULTI_SERVICE_REQUEST", plan.getIntent());
        assertEquals("Bengaluru", plan.getEntities().getCity());
        assertFalse(plan.getTasks().isEmpty());
        assertEquals("identity", plan.getTasks().get(0).getAgent());
        assertEquals("aggregate_results", plan.getTasks().get(plan.getTasks().size() - 1).getAction());

        PlanValidatorService.ValidationResult vr = validator.validatePlan(plan);
        assertTrue(vr.isValid(), () -> "Expected valid plan, got errors: " + vr.errors());
    }

    @Test
    void validatorRejectsCircularDependencies() {
        String cyclicJson = """
                {
                  "intent": "UPDATE_ADDRESS",
                  "tasks": [
                    { "taskId": "T1", "agent": "identity", "action": "verify_identity", "tool": "verify_identity", "description": "id", "dependsOn": ["T2"] },
                    { "taskId": "T2", "agent": "government_service", "action": "update_address", "tool": "update_address", "description": "addr", "dependsOn": ["T1"] }
                  ]
                }
                """;
        PlanValidatorService.ValidationResult vr = validator.validatePlan(cyclicJson);
        assertFalse(vr.isValid());
        assertTrue(vr.errors().stream().anyMatch(e -> e.contains("Circular dependency")));
    }

    @Test
    void validatorRejectsInvalidAgentActionCombination() {
        String badCombo = """
                {
                  "intent": "APPLY_CERTIFICATE",
                  "tasks": [
                    { "taskId": "T1", "agent": "identity", "action": "apply_income_certificate", "tool": "apply_income_certificate", "description": "bad", "dependsOn": [] }
                  ]
                }
                """;
        PlanValidatorService.ValidationResult vr = validator.validatePlan(badCombo);
        assertFalse(vr.isValid());
        assertTrue(vr.errors().stream().anyMatch(e -> e.contains("cannot perform action")));
    }
}
