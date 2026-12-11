package com.item.platform.ontology.Agent;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.item.platform.common.llm.LlmTurn;
import com.item.platform.common.llm.ToolCallingLlmClient;
import com.item.platform.common.llm.model.AgentMessage;
import com.item.platform.common.service.LLMService;
import com.item.platform.model.OntologySchema;
import com.item.platform.model.OntologySchema.*;
import com.item.platform.model.RuleEvaluationResult;
import com.item.platform.ontology.request.ActionExecuteRequest;
import com.item.platform.ontology.service.ActionPrecheckService;
import com.item.platform.ontology.Agent.AgentActionOrchestratorService.*;
import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.data.message.ChatMessage;
import dev.langchain4j.data.message.SystemMessage;
import dev.langchain4j.data.message.UserMessage;
import dev.langchain4j.model.chat.ChatLanguageModel;
import dev.langchain4j.model.chat.request.ChatRequest;
import dev.langchain4j.model.chat.response.ChatResponse;
import dev.langchain4j.model.output.Response;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.util.*;
import java.util.function.Function;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

@Slf4j
@Service
public class OntologyToolAgentService {
    private static final Pattern TOKEN_SPLIT_PATTERN = Pattern.compile("[\\s,，。；;：:、/\\-_()（）\\[\\]{}\"']+");

    @Autowired
    private OntologyToolCallbackFactory toolCallbackFactory;
    @Autowired
    private ToolCallingLlmClient llmClient;
    private ChatLanguageModel chatLanguageModel;
    private ActionSkillPromptBuilder promptBuilder;
    private ActionPrecheckService precheckService;
    private List<DomainActionHandler> actionHandlers;
    private ObjectMapper objectMapper = new ObjectMapper();

    private static final String GENERIC_SYSTEM_PROMPT = """
        你是一个面向企业本体模型的通用意图解析与动作编排 Agent（当前领域: %s）。
        请结合【用户意图】、【补充参数】以及【第四步规则评估结果】，从【可用 Action 列表】中分析并决定需要调用的一个或多个 Action：

        1. 意图对齐：对比用户自然语言中的动作诉求、目标对象与第四步评估结果（重点关注 matched=true 的记录及 derivedProperty/derivedValue），选择语义最匹配的 actionName。
        2. 评估关联：若某条评估结果触发了该动作，请填入对应的 sourceEvaluationId；若全局意图与特定单条无关或仅有一条，可按需关联。
        3. 参数组装：严格依据所选 Action 的 parameters 定义提取参数：
           - 优先从第四步评估结果的 targetCanonicalId、referencedFacts（对应 objectType 的 canonicalId）或补充参数中提取真实值；
           - 仅在参数声明了 defaultValue 且未提供值时可使用默认值；
           - 严禁捏造未在上下文或补充参数中出现的实体标识。
        4. 不执行条件：若用户意图仅为查询/分析且不需要触发任何写动作，或没有符合条件的评估依据，请将 shouldExecute 设为 false。

        请严格输出合法 JSON（不要输出多余解释文本），结构如下：
        {
          "shouldExecute": true,
          "reasoning": "简要说明意图匹配与参数映射依据",
          "actionCalls": [
            {
              "actionName": "动作名称",
              "sourceEvaluationId": "评估编号或null",
              "parameters": {
                "参数名": "参数值"
              }
            }
          ]
        }
        """;

//    runWithDynamicActionTools

    public List<AgentActionOrchestratorService.AgentExecutionOutcome> recognizeAndExecute(
            OntologySchema schema,
            String userPrompt,
            String actorUserId,
            String actorRole,
            Map<String, Object> actorAttributes,
            Boolean approvalGranted,
            Map<String, Object> suppliedParameters,
            List<RuleEvaluationResult> step4Results
    ) {
        if (schema == null) {
            throw new IllegalArgumentException("OntologySchema 不能为空");
        }
        List<ActionSchema> actions = schema.actions() != null ? schema.actions() : List.of();
        if (actions.isEmpty()) {
            return List.of();
        }

        String skillSpecJson = promptBuilder.buildActionListSkillSpec(schema, step4Results);
        String step4ContextJson = promptBuilder.buildStep4EvaluationContext(step4Results);

        String systemPrompt = GENERIC_SYSTEM_PROMPT.formatted(
                schema.domain() != null ? schema.domain() : "DEFAULT"
        );

        String userMessageText = """
            【用户意图】:
            %s

            【补充参数】:
            %s

            【第四步规则评估结果】:
            %s

            【可用 Action 列表】:
            %s
            """.formatted(
                userPrompt != null ? userPrompt : "",
                suppliedParameters != null ? suppliedParameters : Map.of(),
                step4ContextJson,
                skillSpecJson
        );

        AgentActionOrchestratorService.AgentActionDecision decision = invokeModelForDecision(systemPrompt, userMessageText);
        if (decision == null || decision.actionCalls() == null || decision.actionCalls().isEmpty()) {
            return List.of();
        }

        Map<String, ActionSchema> actionDefMap = actions.stream()
                .filter(Objects::nonNull)
                .filter(a -> a.name() != null)
                .collect(Collectors.toMap(ActionSchema::name, Function.identity(), (a, b) -> a));

        Map<String, RuleEvaluationResult> evalMap = (step4Results != null ? step4Results : List.<RuleEvaluationResult>of())
                .stream()
                .filter(r -> r != null && r.evaluationId() != null)
                .collect(Collectors.toMap(RuleEvaluationResult::evaluationId, Function.identity(), (a, b) -> a));

//        List<AgentActionOrchestratorService.AgentActionDecision.PlannedActionCall> calls = (decision.actionCalls() != null && !decision.actionCalls().isEmpty())
//                ? decision.actionCalls()
//                : fallbackCallsFromIntent(actions, userPrompt, step4Results);
//
//        if (calls.isEmpty()) {
//            return List.of();
//        }
//
//        List<AgentActionOrchestratorService.AgentExecutionOutcome> outcomes = new ArrayList<>(calls.size());
        List<AgentActionOrchestratorService.AgentExecutionOutcome> outcomes = new ArrayList<>();
//
//        for (AgentActionOrchestratorService.AgentActionDecision.PlannedActionCall call : calls) {
//            ActionSchema actionDef = resolveAction(actionDefMap, actions, call.actionName(), userPrompt, step4Results);
//            if (actionDef == null) {
//                continue;
//            }
//
//            RuleEvaluationResult basisEval = (call.sourceEvaluationId() != null && !call.sourceEvaluationId().isBlank())
//                    ? evalMap.get(call.sourceEvaluationId())
//                    : pickDefaultMatchedEvaluation(actionDef, step4Results);
//
//            Map<String, Object> mergedParams = mergeParameters(call.parameters(), suppliedParameters);
//
//            // 第五步：执行前重新核验（统一安全与业务状态门禁）
//            ActionExecuteRequest precheckRequest = new ActionExecuteRequest(
//                    schema.domain(),
//                    actionDef.name(),
//                    null,
//                    actorUserId,
//                    actorRole,
//                    actorAttributes,
//                    approvalGranted,
//                    mergedParams,
//                    basisEval != null ? List.of(basisEval) : List.of()
//            );
//
//            List<ActionExecuteRequest.ActionPrecheckReport> reports = precheckService.recheckBeforeExecution(precheckRequest);
//            ActionExecuteRequest.ActionPrecheckReport report = reports.isEmpty() ? null : reports.get(0);
//
//            DomainActionHandler.ActionHandlerResult handlerResult = null;
//            if (report != null && report.readyToExecute()) {
//                Map<String, Object> finalParams = report.resolvedParameters();
//                DomainActionHandler handler = findHandler(actionDef);
//                ActionExecuteRequest execReq = new ActionExecuteRequest(
//                        actionDef.name(),
//                        report.idempotencyKey(),
//                       null,
//
//                        approvalGranted,
//                        finalParams,
////                        actorAttributes,
//                        List.of(basisEval)
//                );
//                handlerResult = handler.execute(actionDef, execReq, finalParams);
//            }
//
//            outcomes.add(new AgentExecutionOutcome(
//                    decision.reasoning(),
//                    actionDef.name(),
//                    basisEval != null ? basisEval.evaluationId() : call.sourceEvaluationId(),
//                    report != null ? report.resolvedParameters() : mergedParams,
//                    report,
//                    handlerResult
//            ));
//        }

        return outcomes;
    }

    /**
     * 调用 LangChain4j ChatLanguageModel 并解析结构化决策 JSON
     */
    private AgentActionDecision invokeModelForDecision(String systemPrompt, String userPromptText) {
        List<AgentMessage> messages = List.of(AgentMessage.text("user", userPromptText));
        LlmTurn response =  llmClient.complete(systemPrompt,messages, List.of());
        String rawText = (response != null && response.content() != null)
                ? response.content()
                : null;
        if (rawText == null || rawText.isBlank()) {
            return null;
        }
        String jsonPayload = extractJsonBlock(rawText.trim());
        try {
            return objectMapper.readValue(jsonPayload, AgentActionDecision.class);
        } catch (Exception e) {
            log.warn("解析 LangChain4j 动作决策 JSON 失败，降级为通用元数据路由。原始输出: {}", rawText, e);
            return new AgentActionDecision("LLM 输出非标准 JSON，启用元数据兜底路由", List.of());
        }
    }

    /**
     * 兼容模型返回 ```json ... ``` 或夹杂前后缀文本的情况
     */
    private String extractJsonBlock(String text) {
        String cleaned = text;
        if (cleaned.startsWith("```")) {
            int firstNewLine = cleaned.indexOf('\n');
            if (firstNewLine > 0) {
                cleaned = cleaned.substring(firstNewLine + 1);
            }
            int lastFence = cleaned.lastIndexOf("```");
            if (lastFence >= 0) {
                cleaned = cleaned.substring(0, lastFence);
            }
            cleaned = cleaned.trim();
        }
        int startBrace = cleaned.indexOf('{');
        int endBrace = cleaned.lastIndexOf('}');
        if (startBrace >= 0 && endBrace > startBrace) {
            return cleaned.substring(startBrace, endBrace + 1);
        }
        return cleaned;
    }

//    private ActionDef resolveAction(
//            Map<String, ActionDef> actionDefMap,
//            List<ActionDef> allActions,
//            String proposedName,
//            String userPrompt,
//            List<RuleEvaluationResult> step4Results
//    ) {
//        if (proposedName != null && !proposedName.isBlank()) {
//            ActionDef exact = actionDefMap.get(proposedName.trim());
//            if (exact != null) {
//                return exact;
//            }
//            String normProposed = normalizeIdentifier(proposedName);
//            Optional<ActionDef> normalizedMatch = allActions.stream()
//                    .filter(a -> normalizeIdentifier(a.name()).equals(normProposed)
//                            || (a.displayName() != null && normalizeIdentifier(a.displayName()).equals(normProposed)))
//                    .findFirst();
//            if (normalizedMatch.isPresent()) {
//                return normalizedMatch.get();
//            }
//        }
//        return rankByGenericMetadata(allActions, userPrompt, step4Results).orElse(null);
//    }

//    private List<AgentActionDecision.PlannedActionCall> fallbackCallsFromIntent(
//            List<ActionSchema> allActions,
//            String userPrompt,
//            List<RuleEvaluationResult> step4Results
//    ) {
//        return rankByGenericMetadata(allActions, userPrompt, step4Results)
//                .map(action -> {
//                    RuleEvaluationResult eval = pickDefaultMatchedEvaluation(action, step4Results);
//                    return List.of(new AgentActionDecision.PlannedActionCall(
//                            action.name(),
//                            eval != null ? eval.evaluationId() : null,
//                            Map.of()
//                    ));
//                })
//                .orElse(List.of());
//    }

//    private Optional<ActionDef> rankByGenericMetadata(
//            List<ActionDef> actions,
//            String userPrompt,
//            List<RuleEvaluationResult> step4Results
//    ) {
//        Set<String> promptTokens = tokenize(userPrompt);
//        Set<String> evalTokens = new LinkedHashSet<>();
//        Set<String> matchedRuleIds = new LinkedHashSet<>();
//        Set<String> matchedTargetTypes = new LinkedHashSet<>();
//
//        if (step4Results != null) {
//            for (RuleEvaluationResult r : step4Results) {
//                if (r != null && r.matched()) {
//                    if (r.ruleId() != null) matchedRuleIds.add(r.ruleId());
//                    if (r.targetObjectType() != null) {
//                        matchedTargetTypes.add(r.targetObjectType());
//                        evalTokens.addAll(tokenize(r.targetObjectType()));
//                    }
//                    if (r.derivedProperty() != null) {
//                        evalTokens.addAll(tokenize(r.derivedProperty()));
//                    }
//                }
//            }
//        }
//
//        return actions.stream()
//                .filter(Objects::nonNull)
//                .max(Comparator.comparingInt(a -> {
//                    int score = 0;
//                    if (a.triggerRuleIds() != null && a.triggerRuleIds().stream().anyMatch(matchedRuleIds::contains)) {
//                        score += 20;
//                    }
//                    if (a.targetObjectType() != null && matchedTargetTypes.contains(a.targetObjectType())) {
//                        score += 10;
//                    }
//                    String metaText = String.join(" ",
//                            Objects.toString(a.name(), ""),
//                            Objects.toString(a.displayName(), ""),
//                            Objects.toString(a.description(), ""),
//                            Objects.toString(a.targetObjectType(), "")
//                    );
//                    for (String token : tokenize(metaText)) {
//                        if (promptTokens.contains(token)) {
//                            score += 3;
//                        }
//                        if (evalTokens.contains(token)) {
//                            score += 1;
//                        }
//                    }
//                    return score;
//                }))
//                .filter(best -> {
//                    String metaText = String.join(" ",
//                            Objects.toString(best.name(), ""),
//                            Objects.toString(best.displayName(), ""),
//                            Objects.toString(best.description(), "")
//                    );
//                    Set<String> metaTokens = tokenize(metaText);
//                    boolean hasPromptOverlap = metaTokens.stream().anyMatch(promptTokens::contains);
//                    boolean hasRuleOrTargetMatch = (best.triggerRuleIds() != null
//                            && best.triggerRuleIds().stream().anyMatch(matchedRuleIds::contains))
//                            || (best.targetObjectType() != null && matchedTargetTypes.contains(best.targetObjectType()));
//                    return hasPromptOverlap || hasRuleOrTargetMatch;
//                });
//    }

    private RuleEvaluationResult pickDefaultMatchedEvaluation(ActionSchema actionDef, List<RuleEvaluationResult> step4Results) {
        if (step4Results == null || step4Results.isEmpty()) {
            return null;
        }
//        List<String> triggerRules = actionDef. != null ? actionDef.triggerRuleIds() : List.of();
        return step4Results.stream()
                .filter(Objects::nonNull)
                .filter(RuleEvaluationResult::matched)
//                .filter(r -> triggerRules.isEmpty() || triggerRules.contains(r.ruleId()))
//                .filter(r -> actionDef.targetObjectType() == null
//                        || actionDef.targetObjectType().equalsIgnoreCase(r.targetObjectType()))
                .findFirst()
                .orElseGet(() -> step4Results.stream()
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
        String expandedCamel = text.replaceAll("([a-z])([A-Z])", "$1 $2").toLowerCase(Locale.ROOT);
        return Arrays.stream(TOKEN_SPLIT_PATTERN.split(expandedCamel))
                .map(String::trim)
                .filter(s -> s.length() >= 2)
                .collect(Collectors.toSet());
    }

    private String normalizeIdentifier(String s) {
        return s == null ? "" : s.replaceAll("[_\\-\\s]", "").toLowerCase(Locale.ROOT);
    }
}
