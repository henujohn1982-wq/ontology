package com.item.platform.model;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.item.platform.model.LogicalQueryFactResult.*;

import java.util.List;
import java.util.Map;

/**
 * 规则评估结果
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record RuleEvaluationResult(
        /**
         * 评估ID
         */
        String evaluationId,
        String ruleId,
        String ruleVersion,
//        String domain,
//        String ruleType,
        String targetObjectType,
        String targetCanonicalId,
        /**
         * 衍生属性
         */
        String derivedProperty,
        /**
         * 衍生属性值
         */
        Object derivedValue,
        boolean matched,
//        String expressionUsed,
        /**
         * 说明
         */
        String explanation,
        List<SupportingFactEvidence> supportingFacts,//referencedFacts
        LogicalQueryFactResult.AssembledLinkRelation verifiedLink,
        AssembledBusinessObject enrichedPrimaryObject,
        String evaluatedAt
) {
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record RuleEvaluationRecord(
            String evaluationId,
            String ruleId,
            String ruleVersion,
            String targetObjectType,
            String targetCanonicalId,
            String derivedProperty,
            Object derivedValue,
            boolean matched,
            Map<String, Object> supportingFacts,
            String evaluatedAt
    ) {}
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record SupportingFactEvidence(
//            String referencePath,       // 如 primary.status、related.Equipment.status
            String objectType,
            String canonicalId,
            Map<String, Object> observedAttributes,
            String sourceSystem,
            String observedAt,
            String freshnessStatus
    ) {}

    public RuleEvaluationRecord toPersistenceRecord(Map<String, Object> flatSupportingFacts) {
        return new RuleEvaluationRecord(
                evaluationId,
                ruleId,
                ruleVersion,
                targetObjectType,
                targetCanonicalId,
                derivedProperty,
                derivedValue,
                matched,
                flatSupportingFacts,
                evaluatedAt
        );
    }
}
