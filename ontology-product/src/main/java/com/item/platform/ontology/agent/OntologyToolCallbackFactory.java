package com.item.platform.ontology.agent;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.item.platform.model.OntologySchema;
import com.item.platform.model.OntologySchema.ActionSchema;
import com.item.platform.model.OntologySchema.ActionParameterSchema;
import com.item.platform.model.RuleEvaluationResult;
import com.item.platform.ontology.request.ActionExecuteRequest;
import com.item.platform.ontology.request.ActionExecuteRequest.ActionPrecheckReport;
import com.item.platform.ontology.service.ActionPrecheckService;
import com.item.platform.ontology.agent.DomainActionHandler.ActionHandlerResult;
import com.item.platform.request.UserRequest;
import org.springframework.ai.chat.model.ToolContext;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.ai.tool.definition.ToolDefinition;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.util.*;

/**
 * 将schemaAction转为Agent可以调用的Tools的工厂
 */
@Component
public class OntologyToolCallbackFactory {

    public static final String CTX_DOMAIN = "ontology.domain";
    public static final String CTX_ACTOR_USER_ID = "ontology.actorUserId";
    public static final String CTX_ACTOR_ROLE = "ontology.actorRole";
    public static final String CTX_ACTOR_ATTRS = "ontology.actorAttributes";
    public static final String CTX_APPROVAL_GRANTED = "ontology.approvalGranted";
    public static final String CTX_EVALUATION_OUTCOMES = "ontology.evaluationOutcomes";
    @Autowired
    private ActionPrecheckService precheckService;
    private final ObjectMapper objectMapper = new ObjectMapper();
    private List<DomainActionHandler> actionHandlers;

    /**
     * 将本体中的所有 ActionDef 动态转换为 Spring AI ToolCallback 列表
     */
    public List<ToolCallback> buildToolCallbacks(OntologySchema schema,
                                                 UserRequest.Principal userPrincipal ) {
        if (schema == null || schema.actions() == null || schema.actions().isEmpty()) {
            return List.of();
        }
        String fallbackDomain = schema.domain();
        return schema.actions().stream()
                .filter(Objects::nonNull)
                .map(action -> createCallbackForAction(schema,userPrincipal,fallbackDomain, action))
                .toList();
    }

    public ToolCallback createCallbackForAction(OntologySchema ontologySchema,
                                                UserRequest.Principal userPrincipal,String fallbackDomain, ActionSchema actionDef) {
        String effectiveDomain = (actionDef.domain() != null && !actionDef.domain().isBlank())
                ? actionDef.domain()
                : fallbackDomain;

        ToolDefinition definition = ToolDefinition.builder()
                .name(actionDef.name())
                .description(buildToolDescription(actionDef))
                .inputSchema(buildInputJsonSchema(actionDef))
                .build();

        return new ToolCallback() {
            @Override
            public ToolDefinition getToolDefinition() {
                return definition;
            }

            @Override
            public String call(String toolInput) {
                return call(toolInput, null);
            }

            @Override
            public String call(String toolInput, ToolContext toolContext) {
                return executePrecheck(ontologySchema,userPrincipal, actionDef, toolInput, toolContext);
            }
        };
    }

    private String buildToolDescription(ActionSchema actionDef) {
        StringBuilder sb = new StringBuilder();
//        if (actionDef.displayName() != null && !actionDef.displayName().isBlank()) {
//            sb.append("[").append(actionDef.displayName()).append("] ");
//        }
        if (actionDef.description() != null && !actionDef.description().isBlank()) {
            sb.append(actionDef.description());
        }
//        if (actionDef.targetObjectType() != null) {
//            sb.append(" (目标对象: ").append(actionDef.targetObjectType()).append(")");
//        }
        if (actionDef.requiresApprovalOrDefault()) {
            sb.append(" [需审批: ").append(actionDef.approvalRole()).append("]");
        }
        return sb.toString();
    }

    /**
     * 根据 ActionDef.parameters 动态生成符合 JSON Schema Draft-07 的参数 Schema
     */
    private String buildInputJsonSchema(ActionSchema actionDef) {
        Map<String, Object> schema = new LinkedHashMap<>();
        schema.put("type", "object");

        Map<String, Object> properties = new LinkedHashMap<>();
        List<String> requiredList = new ArrayList<>();

        for (ActionParameterSchema spec : actionDef.parametersOrDefault()) {
            Map<String, Object> propSchema = new LinkedHashMap<>();
            propSchema.put("type", mapToJsonSchemaType(spec.type()));
            if (spec.fromBasisPath() != null && !spec.fromBasisPath().isBlank()) {
                propSchema.put("description", "建议从第四步评估依据提取，路径提示: " + spec.fromBasisPath());
            }
            if (spec.allowedValues() != null && !spec.allowedValues().isEmpty()) {
                propSchema.put("enum", spec.allowedValues());
            }
            if (spec.defaultValue() != null) {
                propSchema.put("default", spec.defaultValue());
            }
            properties.put(spec.name(), propSchema);

            // 若参数有 fromBasisPath 或 defaultValue，允许模型暂不填由系统兜底；否则严格标为 required
            if (spec.isRequiredOrDefault()
                    && (spec.fromBasisPath() == null || spec.fromBasisPath().isBlank())
                    && spec.defaultValue() == null) {
                requiredList.add(spec.name());
            }
        }

        // 附加可选溯源字段提示，方便模型关联第四步评估记录
        properties.put("sourceEvaluationId", Map.of(
                "type", "string",
                "description", "触发该 Action 的第四步规则评估编号 evaluationId（可选）"
        ));

        schema.put("properties", properties);
        if (!requiredList.isEmpty()) {
            schema.put("required", requiredList);
        }
        schema.put("additionalProperties", true);

        try {
            return objectMapper.writeValueAsString(schema);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("生成 Action [" + actionDef.name() + "] inputSchema 失败", e);
        }
    }

    private String mapToJsonSchemaType(String paramType) {
        if (paramType == null) return "string";
        return switch (paramType.toUpperCase(Locale.ROOT)) {
            case "INTEGER" -> "integer";
            case "NUMBER" -> "number";
            case "BOOLEAN" -> "boolean";
            case "LIST" -> "array";
            default -> "string";
        };
    }

    /**
     * Action执行前预核验，拦截不满足条件的调用；通过后才执行 DomainActionHandler
     */
    @SuppressWarnings("unchecked")
    private String executePrecheck(
            OntologySchema ontologySchema,
            UserRequest.Principal userPrincipal,
            ActionSchema actionDef,
            String toolInput,
            ToolContext toolContext
    ) {
        Map<String, Object> rawArgs = parseToolInputJson(toolInput);
        Map<String, Object> contextMap = (toolContext != null && toolContext.getContext() != null)
                ? toolContext.getContext()
                : Map.of();

        String actorUserId = Objects.toString(contextMap.get(CTX_ACTOR_USER_ID), "SYSTEM_AGENT");
        String actorRole = Objects.toString(contextMap.get(CTX_ACTOR_ROLE), null);
        Map<String, Object> actorAttrs = (contextMap.get(CTX_ACTOR_ATTRS) instanceof Map<?, ?> m)
                ? (Map<String, Object>) m
                : Map.of();
        Boolean approvalGranted = (contextMap.get(CTX_APPROVAL_GRANTED) instanceof Boolean b)
                ? b
                : Boolean.FALSE;
        List<RuleEvaluationResult> evalOutcomes = (contextMap.get(CTX_EVALUATION_OUTCOMES) instanceof List<?> list)
                ? (List<RuleEvaluationResult>) list
                : List.of();

        // 若模型指明了 sourceEvaluationId，则优先筛选出对应那条评估结果送入第五步重新核验
        String specifiedEvalId = Objects.toString(rawArgs.remove("sourceEvaluationId"), null);
        List<RuleEvaluationResult> scopedOutcomes = filterOutcomes(evalOutcomes, specifiedEvalId);

        // 1. 第五步：执行前重新核验（拦截器核心）
        ActionExecuteRequest actionExecuteRequest = new ActionExecuteRequest(
                ontologySchema.domain(),
                actionDef.name(),
                userPrincipal,
                approvalGranted,
//                actorAttrs,
                rawArgs,
                scopedOutcomes
        );

        List<ActionPrecheckReport> reports = precheckService.recheckBeforeExecution(ontologySchema,actionExecuteRequest);
        ActionExecuteRequest.ActionPrecheckReport report = reports.isEmpty() ? null : reports.get(0);

        if (report == null || !report.readyToExecute()) {
            // 拦截写操作，把第五步预核验拦截报告结构化返回给 Agent
            return toJsonResult(Map.of(
                    "executed", false,
                    "blockedByStep5Precheck", true,
                    "actionName", actionDef.name(),
                    "decision", report != null ? report.decision() : "REJECTED",
                    "approvalStatus", report != null ? report.approvalStatus() : "NOT_REQUIRED",
                    "blockingReasons", report != null ? report.blockingReasons() : List.of("预核验未通过"),
                    "checks", report != null ? report.checks() : List.of()
            ));
        }

        // 2. 第五步预核验放行后，调用对应 DomainActionHandler 执行实际写操作
        DomainActionHandler handler = actionHandlers.stream()
                .filter(h -> h.supports(actionDef))
                .findFirst()
                .orElseThrow(() -> new IllegalStateException("未找到支持 Action [" + actionDef.name() + "] 的处理器"));

        Map<String, Object> finalParams = report.resolvedParameters();
        RuleEvaluationResult matchedBasis = scopedOutcomes.isEmpty() ? null : scopedOutcomes.get(0);

        UserRequest.Principal principal = new UserRequest.Principal();
        principal.setUserId("userId");
        principal.setRoles(List.of("PRODUCTION_SUPERVISOR"));
        ActionExecuteRequest execRequest = new ActionExecuteRequest(
                actionDef.name(),
                report.idempotencyKey(),
                principal,
                approvalGranted,
//                actorAttrs,
                finalParams,
                List.of(matchedBasis)
        );

        ActionHandlerResult handlerResult = handler.execute(actionDef, execRequest, finalParams);

        return toJsonResult(Map.of(
                "executed", true,
                "blockedByStep5Precheck", false,
                "actionName", actionDef.name(),
                "idempotencyKey", report.idempotencyKey(),
                "approvalStatus", report.approvalStatus(),
                "createdObject", handlerResult.businessObject(),
                "outputs", handlerResult.outputs(),
                "message", handlerResult.message()
        ));
    }

    private List<RuleEvaluationResult> filterOutcomes(List<RuleEvaluationResult> all, String specifiedEvalId) {
        if (all == null || all.isEmpty()) {
            return List.of();
        }
        if (specifiedEvalId == null || specifiedEvalId.isBlank()) {
            return all;
        }
        List<RuleEvaluationResult> exact = all.stream()
                .filter(r -> specifiedEvalId.equals(r.evaluationId()))
                .toList();
        return exact.isEmpty() ? all : exact;
    }

    private Map<String, Object> parseToolInputJson(String toolInput) {
        if (toolInput == null || toolInput.isBlank()) {
            return new LinkedHashMap<>();
        }
        try {
            Map<String, Object> parsed = objectMapper.readValue(
                    toolInput, new TypeReference<LinkedHashMap<String, Object>>() {}
            );
            return parsed != null ? parsed : new LinkedHashMap<>();
        } catch (JsonProcessingException e) {
            throw new IllegalArgumentException("解析 Agent 工具入参 JSON 失败: " + toolInput, e);
        }
    }

    private String toJsonResult(Object payload) {
        try {
            return objectMapper.writeValueAsString(payload);
        } catch (JsonProcessingException e) {
            return "{\"executed\":false,\"error\":\"序列化工具返回结果失败\"}";
        }
    }
}
