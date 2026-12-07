package com.item.platform.model;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.util.List;

public class OntologyFactModel {
    /**
     * 业务对象关系事实
     * @param domain
     * @param linkName
     * @param fromObjectType
     * @param fromCanonicalId
     * @param toObjectType
     * @param toCanonicalId
     * @param isVerified
     * @param effectiveFrom
     * @param effectiveTo
     * @param sourceSystem
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record LinkInstanceFact(
            String domain,
            String linkName,
            String fromObjectType,
            String fromCanonicalId,
            String toObjectType,
            String toCanonicalId,
            boolean isVerified,
            String effectiveFrom,
            String effectiveTo,
            String sourceSystem
    ) {}

    /**
     * 支撑事实
     * @param objectType
     * @param canonicalId
     * @param property
     * @param value
     * @param sourceSystem
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record SupportingFactItem(
            String objectType,
            String canonicalId,
            String property,
            Object value,
            String sourceSystem
    ) {}

    /**
     * 规则评估留存记录包括：事实和推导结论
     * @param domain
     * @param ruleId
     * @param ruleVersion
     * @param subjectObjectType  业务对象类型
     * @param subjectCanonicalId  业务对象主键
     * @param conclusionField 推导结论字段
     * @param conclusionValue 推导结论值
     * @param supportingFacts 支撑事实
     * @param evaluatedAt 评估时间
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record RuleEvaluationFact(
            String domain,
            String ruleId,
            String ruleVersion,
            String subjectObjectType,
            String subjectCanonicalId,
            String conclusionField,
            Object conclusionValue,
            List<SupportingFactItem> supportingFacts,
            String evaluatedAt
    ) {}
    /**
     * 来源事实
     * @param sourceSystem
     * @param sourceRecordId
     * @param observedAt
     * @param freshnessStatus
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record ProvenanceFact(
            String sourceSystem,
            String sourceRecordId,
            String observedAt,
            String freshnessStatus
    ) {}
}
