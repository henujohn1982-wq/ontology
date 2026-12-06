package com.item.platform.ontology.service;

import com.item.platform.model.GenericRuleEvaluationOutcome;
import com.item.platform.model.LogicalQueryFactResult;
import com.item.platform.model.LogicalQueryFactResult.*;
import com.item.platform.model.RuleEvaluationResult;
import com.item.platform.model.RuleEvaluationResult.*;
import com.item.platform.model.OntologySchema;
import com.item.platform.model.OntologySchema.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import com.item.platform.ontology.service.GenericConditionEvaluator.*;

import java.time.Instant;
import java.util.*;
import java.util.stream.Collectors;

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
    private GenericConditionEvaluator conditionEvaluator;
    @Autowired
    private OntologyFactService  ontologyFactService;
    /**
     * 生成规则评估结果包含事实依据
     * 通用第四步入口：自动匹配适用的规则 -> 动态求值 -> 留存评估依据 -> 返回评估结果
     */
    public List<GenericRuleEvaluationOutcome> ruleEvaluate(OntologySchema ontologySchema,
            List<LogicalQueryFactResult> assembledResults
    ) {
        if (assembledResults == null || assembledResults.isEmpty()) {
            return List.of();
        }

        List<RuleSchema> allRules = ontologySchema.rules();
        Collection<ObjectSchema> objectDefs = ontologySchema.objects();
        Collection<LinkSchema> linkDefs = ontologySchema.links();
        String domain = ontologySchema.domain();
        List<GenericRuleEvaluationOutcome> outcomes = new ArrayList<>();

        for (LogicalQueryFactResult assembled : assembledResults) {
            if (assembled == null || assembled.primaryObject() == null) {
                continue;
            }

            // 1. 通用匹配当前主对象 + 关联对象 + 关系边适用的规则列表
            List<RuleSchema> matchedRules = genericRuleMatcher.matchRules(ontologySchema,assembled);
            if (matchedRules.isEmpty()) {
                continue;
            }

            EvaluationContext ctx = EvaluationContext.from(assembled);
            AssembledBusinessObject workingPrimary = assembled.primaryObject();

            // 2. 逐条评估匹配到的规则并留存依据
            for (RuleSchema rule : matchedRules) {
                ExpressionEvalResult eval = conditionEvaluator.evaluate(rule.conditionExpression(), ctx);

                Object derivedVal = resolveDerivedValue(rule, eval.matched());
                String derivedProp = rule.derivedProperty();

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
                GenericRuleEvaluationOutcome outcome = new GenericRuleEvaluationOutcome(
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
                        enrichedPrimary,
                        now
                );

                // 3. 留存依据到数据源
                Map<String, Object> flatSupportingFacts = buildFlatSupportingFacts(
                        outcome, eval.usedFacts(), relevantLinks
                );
                ontologyFactService.saveRuleEvaluation(outcome.toPersistenceRecord(flatSupportingFacts));
                outcomes.add(outcome);
            }
        }

        return outcomes;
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
            GenericRuleEvaluationOutcome outcome,
            List<GenericRuleEvaluationOutcome.ReferencedFactSnapshot> usedFacts,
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
