package com.item.platform.ontology.service;

import com.item.platform.model.RuleEvaluationResult;
import com.item.platform.model.LogicalQueryFactResult;
import com.item.platform.model.LogicalQueryFactResult.*;
import com.item.platform.model.OntologySchema;
import com.item.platform.model.OntologySchema.*;
import com.item.platform.ontology.spel.SpELRuleMatcher;
import com.item.platform.ontology.spel.SpelConditionEvaluator;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import com.item.platform.ontology.service.GenericConditionEvaluator.*;
import com.item.platform.ontology.service.ConditionEvaluator.*;

import java.time.Instant;
import java.util.*;

/**
 * 规则评估与留存服务
 * 评估 EquipmentOutageImpact，回填派生属性 isProductionImpacting，并将依据持久化到可插拔的 ManufacturingFactDataSource：
 */
@Service
public class RuleEvaluationService {
    private static final String RULE_ID = "EquipmentOutageImpact";
    private static final String DERIVED_PROPERTY = "isProductionImpacting";
    @Autowired
    private GenericRuleMatcher genericRuleMatcher;
    @Autowired
    private SpELRuleMatcher spelRuleMatcher;
    @Autowired
    private GenericConditionEvaluator conditionEvaluator;
    @Autowired
    private SpelConditionEvaluator spelConditionEvaluator;
    @Autowired
    private OntologyFactService  ontologyFactService;
    /**
     * 生成规则计算派生属性，评估结果包含事实依据
     * 通用第四步入口：自动匹配适用的规则 -> 派生属性动态求值 -> 留存评估依据 -> 返回评估结果
     */
    public List<RuleEvaluationResult> excuteRuleEvaluate(
            OntologySchema ontologySchema,
            List<LogicalQueryFactResult> assembledResults
    ) {
        if (ontologySchema == null || assembledResults == null || assembledResults.isEmpty()) {
            return List.of();
        }
        String domain = ontologySchema.domain();
        List<RuleEvaluationResult> results = new ArrayList<>();

        for (LogicalQueryFactResult assembled : assembledResults) {
            if (assembled == null || assembled.primaryObject() == null) {
                continue;
            }

            // 1. 通用匹配当前主对象 + 关联对象 + 关系边适用的规则列表（支持从简写表达式自动识别依赖）
            List<RuleSchema> matchedRules = spelRuleMatcher.matchRules(ontologySchema, assembled);
            if (matchedRules.isEmpty()) {
                continue;
            }

            EvaluationContext ctx = EvaluationContext.from(assembled);
            AssembledBusinessObject workingPrimary = assembled.primaryObject();

            // 2. 逐条评估匹配到的规则并留存依据（底层使用 SpelConditionEvaluator 执行沙箱求值与读取追踪）
            for (RuleSchema rule : matchedRules) {
                ExpressionEvalResult eval = spelConditionEvaluator.evaluate(rule.conditionExpression(), ctx);

                String derivedProp = rule.derivedProperty(); // 派生属性
                Object derivedVal = resolveDerivedValue(rule, eval.matched()); // 派生属性值

                Map<String, Object> updatedAttrs = new LinkedHashMap<>(
                        workingPrimary.attributes() != null ? workingPrimary.attributes() : Map.of()
                );
                if (derivedProp != null && !derivedProp.isBlank() && derivedVal != null) {
                    updatedAttrs.put(derivedProp, derivedVal);
                }

                AssembledBusinessObject enrichedPrimary = new AssembledBusinessObject(
                        workingPrimary.objectType(),
                        workingPrimary.canonicalId(),
                        updatedAttrs,
                        workingPrimary.provenance()
                );

                // 同一对象多条规则顺序执行时，后续规则可见前序规则推导出的属性
                workingPrimary = enrichedPrimary;
                ctx = new EvaluationContext(
                        workingPrimary,
                        ctx.relatedObjects(),
                        ctx.links(),
                        ctx.relatedByType()
                );

                List<AssembledLinkRelation> relevantLinks = filterRelevantLinks(rule, ctx.links());
                String now = Instant.now().toString();
                String evalId = "EVAL-" + workingPrimary.canonicalId() + "-"
                        + UUID.randomUUID().toString().substring(0, 8);

                String explanation = String.format(
                        "规则 [%s %s] (%s) 作用于 %s:%s，条件 [%s] -> matched=%s，派生属性 [%s] = %s",
                        rule.ruleId(),
                        rule.version(),
                        rule.ruleType() != null ? rule.ruleType() : "RULE",
                        workingPrimary.objectType(),
                        workingPrimary.canonicalId(),
                        rule.conditionExpression(),
                        eval.matched(),
                        derivedProp,
                        derivedVal
                );

                RuleEvaluationResult outcome = new RuleEvaluationResult(
                        evalId,
                        rule.ruleId(),
                        rule.version(),
                        rule.domain() != null ? rule.domain() : domain,
                        rule.ruleType(),
                        workingPrimary.objectType(),
                        workingPrimary.canonicalId(),
                        derivedProp,
                        derivedVal,
                        eval.matched(),
                        rule.conditionExpression(),
                        explanation,
                        eval.usedFacts(),
                        relevantLinks,
                        enrichedPrimary, // 更新后的主对象
                        now
                );

                // 3. 留存依据到数据源
                Map<String, Object> flatSupportingFacts = buildFlatSupportingFacts(
                        outcome, eval.usedFacts(), relevantLinks
                );
                ontologyFactService.saveRuleEvaluation(outcome.toPersistenceRecord(flatSupportingFacts));
                results.add(outcome);
            }
        }

        return results;
    }

    private Object resolveDerivedValue(RuleSchema rule, boolean matched) {
        if (matched) {
            return rule.onTrueValue() != null ? rule.onTrueValue() : Boolean.TRUE;
        }
        return rule.onFalseValue() != null ? rule.onFalseValue() : Boolean.FALSE;
    }

    private List<AssembledLinkRelation> filterRelevantLinks(RuleSchema rule, List<AssembledLinkRelation> allLinks) {
        if (allLinks == null || allLinks.isEmpty()) {
            return List.of();
        }
        List<String> reqLinks = rule.requiredLinksOrDefault();
        if (reqLinks.isEmpty()) {
            return allLinks;
        }
        return allLinks.stream()
                .filter(l -> reqLinks.contains(l.linkName()))
                .toList();
    }

    private Map<String, Object> buildFlatSupportingFacts(
            RuleEvaluationResult outcome,
            List<RuleEvaluationResult.ReferencedFactSnapshot> usedFacts,
            List<AssembledLinkRelation> relevantLinks
    ) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("targetObjectType", outcome.targetObjectType());
        map.put("targetCanonicalId", outcome.targetCanonicalId());
        map.put("conditionExpression", outcome.explanation());//TODO 待确认
        map.put("matched", outcome.matched());
        map.put("derivedProperty", outcome.derivedProperty());
        map.put("derivedValue", outcome.derivedValue());
        map.put("referencedFacts", usedFacts);
        map.put("supportingLinks", relevantLinks);
        return map;
    }
    private record MatchedEquipmentContext(
            AssembledBusinessObject businessObject,
            AssembledLinkRelation link
    ) {}

}
