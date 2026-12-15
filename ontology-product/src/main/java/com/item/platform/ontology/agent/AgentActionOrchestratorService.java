package com.item.platform.ontology.agent;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.item.platform.common.service.LLMService;
import com.item.platform.model.OntologySchema;
import com.item.platform.model.OntologySchema.*;
import com.item.platform.model.RuleEvaluationResult;
import com.item.platform.ontology.agent.DomainActionHandler.ActionHandlerResult;
import com.item.platform.ontology.request.ActionExecuteRequest;
import com.item.platform.ontology.request.ActionExecuteRequest.ActionPrecheckReport;

import com.item.platform.ontology.service.ActionPrecheckService;
import com.item.platform.request.UserRequest;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.util.*;
import java.util.function.Function;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * Agent选择Action服务
 */
@Service
public class AgentActionOrchestratorService {

    private static final Pattern TOKEN_SPLIT_PATTERN = Pattern.compile("[\\s,，。；;：:、/\\-_()（）\\[\\]{}\"']+");
    private final ObjectMapper objectMapper = new ObjectMapper();
    @Autowired
    private LLMService llmService;
    @Autowired
    private  ActionSkillPromptBuilder promptBuilder;
    @Autowired
    private ActionPrecheckService precheckService;
    private List<DomainActionHandler> actionHandlers;

    private static final String systemPrompt = """
        你是一个意图识别与 与 Action 选择 Agent。任务是根据用户请求、补充参数、规则评估结果和可用 Action 列表，识别用户下一步想执行的 Action，并提取已知参数。只输出建议。调用方须在必填参数齐全后展示 Action 和参数，取得用户明确确认后才可执行。
        
        规则：
        1. 根据 Action 的名称、描述和参数匹配用户意图。优先推荐一个能直接完成目标的 Action，仅在多个 Action 缺一不可时返回多个。仅询问、分析、解释或无明确匹配时，返回空列表。
        2. 按 Action 定义填写参数。值只能来自用户请求、补充参数或已确认的评估事实。外部未提供值时，可使用已声明的 defaultValue。不猜测业务标识或关键参数。值有冲突且无法确定时，省略该参数。
        3. 必填参数缺失时，仍返回匹配的 Action、已知参数和缺失项。若建议直接依据某条评估结果，附上该结果的 sourceEvaluationId。
        4. 若用户同时要求查询和操作，在 summary 中报告已确认的查询结果，并在 actionCalls 中返回操作建议。
    
        只输出 JSON：
        {
          "reasoning": "简要说明意图匹配与参数映射依据",
          "actionCalls": [
            {
              "actionName": "可用 Action 的名称",
              "parameters": {},
              "missingRequiredParameters": [],
              "sourceEvaluationId": "有对应评估结果时才输出"
            }
          ]
        }
    """;
    public record AgentExecutionOutcome(
            String reasoning,
            String actionName,
            String sourceEvaluationId,
            Map<String, Object> resolvedParameters,
            ActionPrecheckReport precheckReport,
            ActionHandlerResult handlerResult
    ) {}

    public List<AgentExecutionOutcome> recognizeAndExecute(
            OntologySchema schema,
            UserRequest userRequest,
            Boolean approvalGranted,
            Map<String, Object> suppliedParameters,
            List<RuleEvaluationResult> ruleEvaluationResults
    ) {
        String userPrompt = userRequest.getTaskContext().getUserQuery();
        List<ActionSchema> actions = schema.actions();
        String skillSpecJson = promptBuilder.buildActionListSkillSpec(schema, ruleEvaluationResults);
        String evaluationContext = promptBuilder.buildEvaluationContext(ruleEvaluationResults);

        String userMessage = """
            【用户意图】:
            %s

            【补充参数】:
            %s

            【规则评估结果】:
            %s

            【可用 Action 列表】:
            %s
            """.formatted(
                userPrompt != null ? userPrompt : "",
                suppliedParameters != null ? suppliedParameters : Map.of(),
                evaluationContext,
                skillSpecJson
        );
        AgentActionDecision decision = llmService.chat(systemPrompt,userMessage,AgentActionDecision.class);
        if (decision == null || decision.actionCalls == null || decision.actionCalls.isEmpty()) {
            return List.of();
        }

        Map<String, ActionSchema> actionDefMap = actions.stream()
                .filter(Objects::nonNull)
                .filter(a -> a.name() != null)
                .collect(Collectors.toMap(ActionSchema::name, Function.identity(), (a, b) -> a));

        Map<String, RuleEvaluationResult> evalMap = (ruleEvaluationResults != null ? ruleEvaluationResults : List.<RuleEvaluationResult>of())
                .stream()
                .filter(r -> r != null && r.evaluationId() != null)
                .collect(Collectors.toMap(RuleEvaluationResult::evaluationId, Function.identity(), (a, b) -> a));

        List<AgentActionDecision.PlannedActionCall> actionCalls = (decision.actionCalls() != null && !decision.actionCalls().isEmpty())
                ? decision.actionCalls()
                : fallbackCallsFromIntent(actions, userPrompt, ruleEvaluationResults);

        if (actionCalls.isEmpty()) {
            return List.of();
        }

        List<AgentExecutionOutcome> outcomes = new ArrayList<>(actionCalls.size());

        for (AgentActionDecision.PlannedActionCall actionCall : actionCalls) {
            ActionSchema actionDef = resolveAction(actionDefMap, actions, actionCall.actionName(), userPrompt, ruleEvaluationResults);
            if (actionDef == null) {
                continue;
            }

            RuleEvaluationResult ruleEvaluationResult = (actionCall.sourceEvaluationId() != null && !actionCall.sourceEvaluationId().isBlank())
                    ? evalMap.get(actionCall.sourceEvaluationId())
                    : pickDefaultMatchedEvaluation(actionDef, ruleEvaluationResults);

            Map<String, Object> mergedParams = mergeParameters(actionCall.parameters(), suppliedParameters);

            // 第五步：执行前重新核验（统一安全与业务状态门禁）
            ActionExecuteRequest actionRequest = new ActionExecuteRequest(
                    actionDef.name(),
                    null,
                    userRequest.getPrincipal(),
                    approvalGranted,
                    mergedParams,
                    ruleEvaluationResult != null ? List.of(ruleEvaluationResult) :List.of()
            );

            List<ActionPrecheckReport> reports = precheckService.recheckBeforeExecution(schema,actionRequest);
            ActionPrecheckReport report = reports.isEmpty() ? null : reports.get(0);

            ActionHandlerResult handlerResult = null;
            if (report != null && report.readyToExecute()) {
                Map<String, Object> finalParams = report.resolvedParameters();
                DomainActionHandler handler = findHandler(actionDef);
                ActionExecuteRequest execReq = new ActionExecuteRequest(
                        actionDef.name(),
                        report.idempotencyKey(),
                        userRequest.getPrincipal(),
                        approvalGranted,
                        finalParams,
                        ruleEvaluationResult != null ? List.of(ruleEvaluationResult) : new ArrayList()
                );
                handlerResult = handler.execute(actionDef, execReq, finalParams);
            }

            outcomes.add(new AgentExecutionOutcome(
                    decision.reasoning(),
                    actionDef.name(),
                    ruleEvaluationResult != null ? ruleEvaluationResult.evaluationId() : actionCall.sourceEvaluationId(),
                    report != null ? report.resolvedParameters() : mergedParams,
                    report,
                    handlerResult
            ));
        }

        return outcomes;
    }

    private ActionSchema resolveAction(
            Map<String, ActionSchema> actionDefMap,
            List<ActionSchema> allActions,
            String proposedName,
            String userPrompt,
            List<RuleEvaluationResult> step4Results
    ) {
        if (proposedName != null && !proposedName.isBlank()) {
            ActionSchema exact = actionDefMap.get(proposedName.trim());
            if (exact != null) {
                return exact;
            }
            // 大小写或下划线/驼峰归一化兜底
            String normProposed = normalizeIdentifier(proposedName);
            Optional<ActionSchema> normalizedMatch = allActions.stream()
                    .filter(a -> normalizeIdentifier(a.name()).equals(normProposed))
                    .findFirst();
            if (normalizedMatch.isPresent()) {
                return normalizedMatch.get();
            }
        }
        return rankByGenericMetadata(allActions, userPrompt, step4Results).orElse(null);
    }

    private List<AgentActionDecision.PlannedActionCall> fallbackCallsFromIntent(
            List<ActionSchema> allActions,
            String userPrompt,
            List<RuleEvaluationResult> step4Results
    ) {
        return rankByGenericMetadata(allActions, userPrompt, step4Results)
                .map(action -> {
                    RuleEvaluationResult eval = pickDefaultMatchedEvaluation(action, step4Results);
                    return List.of(new AgentActionDecision.PlannedActionCall(
                            action.name(),
                            eval != null ? eval.evaluationId() : null,
                            Map.of(),
                            List.of()
                    ));
                })
                .orElse(List.of());
    }

    /**
     * 纯通用元数据相似度兜底：仅比对 ActionDef 自身字段（name/displayName/description/targetObjectType/triggerRuleIds）
     * 与用户输入及第四步评估结果的词元交集，不包含任何硬编码业务词汇。
     */
    private Optional<ActionSchema> rankByGenericMetadata(
            List<ActionSchema> actions,
            String userPrompt,
            List<RuleEvaluationResult> step4Results
    ) {
        Set<String> promptTokens = tokenize(userPrompt);
        Set<String> evalTokens = new LinkedHashSet<>();
        Set<String> matchedRuleIds = new LinkedHashSet<>();
        Set<String> matchedTargetTypes = new LinkedHashSet<>();

        if (step4Results != null) {
            for (RuleEvaluationResult r : step4Results) {
                if (r != null && r.matched()) {
                    if (r.ruleId() != null) matchedRuleIds.add(r.ruleId());
                    if (r.targetObjectType() != null) {
                        matchedTargetTypes.add(r.targetObjectType());
                        evalTokens.addAll(tokenize(r.targetObjectType()));
                    }
                    if (r.derivedProperty() != null) {
                        evalTokens.addAll(tokenize(r.derivedProperty()));
                    }
                }
            }
        }

        return actions.stream()
                .filter(Objects::nonNull)
                .max(Comparator.comparingInt(a -> {
                    int score = 0;
//                    if (a.name() != null && a.name().anyMatch(matchedRuleIds::contains)) {
//                        score += 20;
//                    }
//                    if (a.targetObjectType() != null && matchedTargetTypes.contains(a.targetObjectType())) {
//                        score += 10;
//                    }
                    String metaText = String.join(" ",
                            Objects.toString(a.name(), ""),
//                            Objects.toString(a.displayName(), ""),
                            Objects.toString(a.description(), "")
//                            Objects.toString(a.targetObjectType(), "")
                    );
                    for (String token : tokenize(metaText)) {
                        if (promptTokens.contains(token)) {
                            score += 3;
                        }
                        if (evalTokens.contains(token)) {
                            score += 1;
                        }
                    }
                    return score;
                }))
                .filter(best -> {
                    String metaText = String.join(" ",
                            Objects.toString(best.name(), ""),
//                            Objects.toString(best.displayName(), ""),
                            Objects.toString(best.description(), "")
                    );
                    Set<String> metaTokens = tokenize(metaText);
                    boolean hasPromptOverlap = metaTokens.stream().anyMatch(promptTokens::contains);
                    return hasPromptOverlap;
                });
    }

    private RuleEvaluationResult pickDefaultMatchedEvaluation(ActionSchema actionDef, List<RuleEvaluationResult> ruleEvaluationResults) {
        if (ruleEvaluationResults == null || ruleEvaluationResults.isEmpty()) {
            return null;
        }
        return ruleEvaluationResults.stream()
                .filter(Objects::nonNull)
                .filter(RuleEvaluationResult::matched)
                .filter(r -> actionDef.name().equalsIgnoreCase(r.ruleId())) //TODO待确定
//                .filter(r -> actionDef.targetObjectType() == null
//                        || actionDef.targetObjectType().equalsIgnoreCase(r.targetObjectType()))
                .findFirst()
                .orElseGet(() -> ruleEvaluationResults.stream()
                        .filter(r -> r != null && r.matched())
                        .findFirst()
                        .orElse(null));
    }

    private Map<String, Object> mergeParameters(
            Map<String, Object> agentParams,
            Map<String, Object> suppliedParams
    ) {
        Map<String, Object> merged = new LinkedHashMap<>();
        if (agentParams != null) {
            agentParams.forEach((k, v) -> {
                if (k != null && v != null) merged.put(k, v);
            });
        }
        if (suppliedParams != null) {
            suppliedParams.forEach((k, v) -> {
                if (k != null && v != null) merged.put(k, v);
            });
        }
        return merged;
    }

    private DomainActionHandler findHandler(ActionSchema actionDef) {
        return actionHandlers.stream()
                .filter(h -> h.supports(actionDef))
                .findFirst()
                .orElseThrow(() -> new IllegalStateException("未找到支持 Action [" + actionDef.name() + "] 的 DomainActionHandler"));
    }

    private Set<String> tokenize(String text) {
        if (text == null || text.isBlank()) {
            return Set.of();
        }
        // 将驼峰命名拆分为独立词元，如 CreateMaintenanceWorkOrder -> create maintenance work order
        String expandedCamel = text.replaceAll("([a-z])([A-Z])", "$1 $2").toLowerCase(Locale.ROOT);
        return Arrays.stream(TOKEN_SPLIT_PATTERN.split(expandedCamel))
                .map(String::trim)
                .filter(s -> s.length() >= 2)
                .collect(Collectors.toSet());
    }

    private String normalizeIdentifier(String s) {
        return s == null ? "" : s.replaceAll("[_\\-\\s]", "").toLowerCase(Locale.ROOT);
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record AgentActionDecision(
            String reasoning,
            List<PlannedActionCall> actionCalls
    ) {
        @JsonIgnoreProperties(ignoreUnknown = true)
        public record PlannedActionCall(
                String actionName,
                String sourceEvaluationId,
                Map<String, Object> parameters,
                List<String> missingRequiredParameters
        ) {}
    }
}