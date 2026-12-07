package com.item.platform.model;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.item.platform.model.LogicalQueryFactResult.*;

import java.util.List;
import java.util.Map;

@JsonInclude(JsonInclude.Include.NON_NULL)
public record RuleEvaluationResult(
        String evaluationId,
        String ruleId,
        String ruleVersion,
        String domain,
        String ruleType,
        String targetObjectType,
        String targetCanonicalId,
        String derivedProperty,
        Object derivedValue,
        boolean matched,
        String expressionUsed,
        String explanation,
        List<ReferencedFactSnapshot> supportingFacts,
        List<AssembledLinkRelation> supportingLinks,
        AssembledBusinessObject enrichedPrimaryObject,
        String evaluatedAt
) {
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
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record ReferencedFactSnapshot(
            String referencePath,       // 如 primary.status、related.Equipment.status
            String objectType,
            String canonicalId,
            String property,
            Object value,
            String sourceSystem,
            String observedAt,
            String freshnessStatus
    ) {}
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

}

