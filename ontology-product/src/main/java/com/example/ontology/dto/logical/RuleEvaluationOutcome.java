package com.example.ontology.dto.logical;
import com.fasterxml.jackson.annotation.JsonInclude;

import java.util.List;
import java.util.Map;

@JsonInclude(JsonInclude.Include.NON_NULL)
public record RuleEvaluationOutcome(
        String evaluationId,
        String ruleId,
        String ruleVersion,
        String targetObjectType,
        String targetCanonicalId,
        String derivedProperty,
        Object derivedValue,
        boolean matched,
        String explanation,
        List<SupportingFactEvidence> supportingFacts,
        LogicalQueryFactResult.AssembledLinkRelation verifiedLink,
        LogicalQueryFactResult.AssembledBusinessObject enrichedPrimaryObject,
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
