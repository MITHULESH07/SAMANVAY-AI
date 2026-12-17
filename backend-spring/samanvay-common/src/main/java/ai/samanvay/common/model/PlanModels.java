package ai.samanvay.common.model;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public final class PlanModels {
    private PlanModels() {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public static class Entities {
        private String city;
        private Boolean cityProvided;
        private String applicationId;
        private List<String> services = new ArrayList<>();

        public String getCity() { return city; }
        public void setCity(String city) { this.city = city; }
        public Boolean getCityProvided() { return cityProvided; }
        public void setCityProvided(Boolean cityProvided) { this.cityProvided = cityProvided; }
        public String getApplicationId() { return applicationId; }
        public void setApplicationId(String applicationId) { this.applicationId = applicationId; }
        public List<String> getServices() { return services; }
        public void setServices(List<String> services) { this.services = services != null ? services : new ArrayList<>(); }
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public static class PlanTask {
        private String id;
        private String taskId;
        private String agent;
        private String agentLabel;
        private String action;
        private String tool;
        private Map<String, Object> params = new HashMap<>();
        private Map<String, Object> input = new HashMap<>();
        private String description = "";
        private List<String> dependsOn = new ArrayList<>();
        private List<String> dependencies = new ArrayList<>();
        private String status = "pending";
        private Integer attempts;
        private Boolean deferred;
        private String errorCode;
        private String blockedReason;
        private Boolean recovered;

        public String getId() { return id != null ? id : taskId; }
        public void setId(String id) { this.id = id; }
        public String getTaskId() { return taskId != null ? taskId : id; }
        public void setTaskId(String taskId) { this.taskId = taskId; }
        public String getAgent() { return agent; }
        public void setAgent(String agent) { this.agent = agent; }
        public String getAgentLabel() { return agentLabel; }
        public void setAgentLabel(String agentLabel) { this.agentLabel = agentLabel; }
        public String getAction() { return action; }
        public void setAction(String action) { this.action = action; }
        public String getTool() { return tool; }
        public void setTool(String tool) { this.tool = tool; }
        public Map<String, Object> getParams() { return params; }
        public void setParams(Map<String, Object> params) { this.params = params != null ? params : new HashMap<>(); }
        public Map<String, Object> getInput() { return input; }
        public void setInput(Map<String, Object> input) { this.input = input != null ? input : new HashMap<>(); }
        public String getDescription() { return description; }
        public void setDescription(String description) { this.description = description; }
        public List<String> getDependsOn() { return dependsOn; }
        public void setDependsOn(List<String> dependsOn) { this.dependsOn = dependsOn != null ? dependsOn : new ArrayList<>(); }
        public List<String> getDependencies() { return dependencies; }
        public void setDependencies(List<String> dependencies) { this.dependencies = dependencies != null ? dependencies : new ArrayList<>(); }
        public String getStatus() { return status; }
        public void setStatus(String status) { this.status = status; }
        public Integer getAttempts() { return attempts; }
        public void setAttempts(Integer attempts) { this.attempts = attempts; }
        public Boolean getDeferred() { return deferred; }
        public void setDeferred(Boolean deferred) { this.deferred = deferred; }
        public String getErrorCode() { return errorCode; }
        public void setErrorCode(String errorCode) { this.errorCode = errorCode; }
        public String getBlockedReason() { return blockedReason; }
        public void setBlockedReason(String blockedReason) { this.blockedReason = blockedReason; }
        public Boolean getRecovered() { return recovered; }
        public void setRecovered(Boolean recovered) { this.recovered = recovered; }
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public static class PlannerMeta {
        private String type;
        private String framework;
        private String model;
        private String plannerSource;
        private Boolean validationPassed;
        private Boolean fallbackUsed;
        private List<String> validationErrors;
        private String error;
        private Long latencyMs;

        public String getType() { return type; }
        public void setType(String type) { this.type = type; }
        public String getFramework() { return framework; }
        public void setFramework(String framework) { this.framework = framework; }
        public String getModel() { return model; }
        public void setModel(String model) { this.model = model; }
        public String getPlannerSource() { return plannerSource; }
        public void setPlannerSource(String plannerSource) { this.plannerSource = plannerSource; }
        public Boolean getValidationPassed() { return validationPassed; }
        public void setValidationPassed(Boolean validationPassed) { this.validationPassed = validationPassed; }
        public Boolean getFallbackUsed() { return fallbackUsed; }
        public void setFallbackUsed(Boolean fallbackUsed) { this.fallbackUsed = fallbackUsed; }
        public List<String> getValidationErrors() { return validationErrors; }
        public void setValidationErrors(List<String> validationErrors) { this.validationErrors = validationErrors; }
        public String getError() { return error; }
        public void setError(String error) { this.error = error; }
        public Long getLatencyMs() { return latencyMs; }
        public void setLatencyMs(Long latencyMs) { this.latencyMs = latencyMs; }
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public static class ExecutionPlan {
        private Boolean success;
        private String stage;
        private String errorCode;
        private String message;
        private String reason;
        private List<String> validationErrors;
        private String planId;
        private String requestId;
        private String query;
        private String intent;
        private Entities entities;
        private List<PlanTask> tasks = new ArrayList<>();
        private String plannerSource;
        private PlannerMeta plannerMeta;

        public Boolean getSuccess() { return success; }
        public void setSuccess(Boolean success) { this.success = success; }
        public String getStage() { return stage; }
        public void setStage(String stage) { this.stage = stage; }
        public String getErrorCode() { return errorCode; }
        public void setErrorCode(String errorCode) { this.errorCode = errorCode; }
        public String getMessage() { return message; }
        public void setMessage(String message) { this.message = message; }
        public String getReason() { return reason; }
        public void setReason(String reason) { this.reason = reason; }
        public List<String> getValidationErrors() { return validationErrors; }
        public void setValidationErrors(List<String> validationErrors) { this.validationErrors = validationErrors; }
        public String getPlanId() { return planId; }
        public void setPlanId(String planId) { this.planId = planId; }
        public String getRequestId() { return requestId; }
        public void setRequestId(String requestId) { this.requestId = requestId; }
        public String getQuery() { return query; }
        public void setQuery(String query) { this.query = query; }
        public String getIntent() { return intent; }
        public void setIntent(String intent) { this.intent = intent; }
        public Entities getEntities() { return entities; }
        public void setEntities(Entities entities) { this.entities = entities; }
        public List<PlanTask> getTasks() { return tasks; }
        public void setTasks(List<PlanTask> tasks) { this.tasks = tasks != null ? tasks : new ArrayList<>(); }
        public String getPlannerSource() { return plannerSource; }
        public void setPlannerSource(String plannerSource) { this.plannerSource = plannerSource; }
        public PlannerMeta getPlannerMeta() { return plannerMeta; }
        public void setPlannerMeta(PlannerMeta plannerMeta) { this.plannerMeta = plannerMeta; }
    }
}
