package com.item.platform.ontology.agent;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.item.platform.model.OntologySchema;
import com.item.platform.model.OntologySchema.*;
import com.item.platform.model.RuleEvaluationResult;
import com.item.platform.model.RuleEvaluationResult.*;
import org.springframework.stereotype.Component;

import java.util.*;
import java.util.stream.Collectors;

/**
 * 将 ActionSchema 列表组装为 Agent Skill 描述
 * 动态读取 OntologySchema.actions()，把支持的 Action 名称、说明、目标对象与参数契约渲染成 Agent 可理解的 Skill 清单：
 */
@Component
public class ActionSkillPromptBuilder {

    private final ObjectMapper objectMapper = new ObjectMapper();
    /**
     * 通用构建 Action Skill 清单：优先将与第四步命中规则/目标对象相关的 Action 排在前面，同时保留全量可选 Action
     */
    public String buildActionListSkillSpec(OntologySchema schema, List<RuleEvaluationResult> step4Results) {
        List<ActionSchema> actions = (schema != null && schema.actions() != null)
                ? schema.actions()
                : List.of();

        Set<String> matchedRuleIds = extractMatchedRuleIds(step4Results);
        Set<String> matchedTargetTypes = extractMatchedTargetTypes(step4Results);

        List<ActionSchema> orderedActions = actions.stream()
                .filter(Objects::nonNull)
                .sorted(Comparator.comparingInt((ActionSchema a) -> relevanceScore(a, matchedRuleIds, matchedTargetTypes)).reversed())
                .toList();

        List<Map<String, Object>> skillDescriptors = new ArrayList<>(orderedActions.size());
        for (ActionSchema action : orderedActions) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("actionName", action.name());
//            item.put("displayName", action.displayName());
            item.put("description", action.description());
//            item.put("targetObjectType", action.targetObjectType());
//            if (action.triggerRuleIds() != null && !action.triggerRuleIds().isEmpty()) {
//                item.put("triggerRuleIds", action.triggerRuleIds());
//            }
            item.put("requiresApproval", action.requiresApprovalOrDefault());

            List<Map<String, Object>> params = new ArrayList<>();
            for (ActionParameterSchema p : action.parametersOrDefault()) {
                Map<String, Object> pMap = new LinkedHashMap<>();
                pMap.put("name", p.name());
                pMap.put("type", p.type());
                pMap.put("required", p.isRequiredOrDefault());
                if (p.allowedValues() != null && !p.allowedValues().isEmpty()) {
                    pMap.put("allowedValues", p.allowedValues());
                }
                if (p.defaultValue() != null) {
                    pMap.put("defaultValue", p.defaultValue());
                }
                if (p.fromBasisPath() != null && !p.fromBasisPath().isBlank()) {
                    pMap.put("fromBasisPath", p.fromBasisPath());
                }
                params.add(pMap);
            }
            item.put("parameters", params);
            skillDescriptors.add(item);
        }

        try {
            return objectMapper.writerWithDefaultPrettyPrinter().writeValueAsString(skillDescriptors);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("序列化 Action Skill 清单失败", e);
        }
    }

    /**
     * 通用序列化第四步评估结果（保留命中状态、派生属性、目标对象与引用事实快照）
     */
    public String buildEvaluationContext(List<RuleEvaluationResult> ruleEvaluationResults) {
        List<RuleEvaluationResult> candidates = (ruleEvaluationResults == null ? List.<RuleEvaluationResult>of() : ruleEvaluationResults)
                .stream()
                .filter(Objects::nonNull)
                .toList();

        List<Map<String, Object>> summaries = new ArrayList<>(candidates.size());
        for (RuleEvaluationResult eval : candidates) {
            Map<String, Object> s = new LinkedHashMap<>();
            s.put("evaluationId", eval.evaluationId());
            s.put("ruleId", eval.ruleId());
            s.put("matched", eval.matched());
            s.put("targetObjectType", eval.targetObjectType());
            s.put("targetCanonicalId", eval.targetCanonicalId());
            s.put("derivedProperty", eval.derivedProperty());
            s.put("derivedValue", eval.derivedValue());

            List<Map<String, Object>> facts = new ArrayList<>();
            if (eval.supportingFacts() != null) {
                for (ReferencedFactSnapshot f : eval.supportingFacts()) {
                    Map<String, Object> fm = new LinkedHashMap<>();
                    fm.put("referencePath", f.referencePath());
                    fm.put("objectType", f.objectType());
                    fm.put("canonicalId", f.canonicalId());
                    fm.put("property", f.property());
                    fm.put("value", f.value());
                    facts.add(fm);
                }
            }
            s.put("referencedFacts", facts);
            summaries.add(s);
        }

        try {
            return objectMapper.writerWithDefaultPrettyPrinter().writeValueAsString(summaries);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("序列化第四步评估上下文失败", e);
        }
    }

    private int relevanceScore(ActionSchema action, Set<String> matchedRuleIds, Set<String> matchedTargetTypes) {
        int score = 0;
//        if (action.triggerRuleIds() != null && action.triggerRuleIds().stream().anyMatch(matchedRuleIds::contains)) {
//            score += 10;
//        }
//        if (action.targetObjectType() != null && matchedTargetTypes.contains(action.targetObjectType())) {
//            score += 5;
//        }
        return score;
    }

    private Set<String> extractMatchedRuleIds(List<RuleEvaluationResult> results) {
        if (results == null) return Set.of();
        return results.stream()
                .filter(r -> r != null && r.matched() && r.ruleId() != null)
                .map(RuleEvaluationResult::ruleId)
                .collect(Collectors.toSet());
    }

    private Set<String> extractMatchedTargetTypes(List<RuleEvaluationResult> results) {
        if (results == null) return Set.of();
        return results.stream()
                .filter(r -> r != null && r.matched() && r.targetObjectType() != null)
                .map(RuleEvaluationResult::targetObjectType)
                .collect(Collectors.toSet());
    }
}