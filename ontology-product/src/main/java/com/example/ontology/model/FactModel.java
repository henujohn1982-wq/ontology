package com.example.ontology.model;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.util.List;
import java.util.Map;

public class FactModel {
    /**
     * 来源事实
     * @param sourceSystem
     * @param sourceRecordId
     * @param observedAt
     * @param freshnessStatus
     */
    public static record ProvenanceFact(
            String sourceSystem,
            String sourceRecordId,
            String observedAt,
            String freshnessStatus
    ) {}

    /**
     * 产品线事实
     * @param domain
     * @param lineId
     * @param name
     * @param workshop
     * @param status
     * @param provenance
     */
    public static record ProductionLineFact(
            String domain,
            String lineId,
            String name,
            String workshop,
            String status,
            ProvenanceFact provenance
    ) {}

    /**
     * 设备事实
     * @param domain
     * @param equipmentId
     * @param name
     * @param status
     * @param location
     * @param lineId
     * @param requiredCertification
     * @param externalIds
     * @param provenance
     */
    public static record EquipmentFact(
            String domain,
            String equipmentId,
            String name,
            String status,
            String location,
            String lineId,
            String requiredCertification,
            Map<String, String> externalIds,
            ProvenanceFact provenance
    ) {}

    /**
     * 生产订单
     * @param domain
     * @param orderId
     * @param productId
     * @param plannedStartTime
     * @param status
     * @param isProductionImpacting
     * @param equipmentId
     * @param lineId
     * @param provenance
     */
    public static record ProductionOrderFact(
            String domain,
            String orderId,
            String productId,
            String plannedStartTime,
            String status,
            boolean isProductionImpacting,
            String equipmentId,
            String lineId,
            ProvenanceFact provenance
    ) {}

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
    public static record LinkInstanceFact(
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
    public static record SupportingFactItem(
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
    public static record RuleEvaluationFact(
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
     * 维护工程师事实
     * @param domain
     * @param engineerId
     * @param name
     * @param active
     * @param certifications
     * @param provenance
     */
    public static record MaintenanceEngineerFact(
            String domain,
            String engineerId,
            String name,
            boolean active,
            List<String> certifications,
            Object provenance
    ) {}

    /**
     * 候选工程师
     * @param engineerId
     * @param name
     * @param active
     * @param requiredCertification
     * @param qualified
     */
    public static record CandidateEngineer(
            String engineerId,
            String name,
            boolean active,
            String requiredCertification,
            boolean qualified
    ) {}

    public static record FactsDataset(
            Map<String, Object> datasetMeta,
            List<ProductionLineFact> lines,
            List<EquipmentFact> equipments,
            List<ProductionOrderFact> productionOrders,
            List<LinkInstanceFact> linkInstances,
            List<RuleEvaluationFact> ruleEvaluations
    ) {}

    /**
     * 业务查询意图依据事实及推导结果
     * @param order
     * @param equipment
     * @param productionLine
     * @param ruleEvaluation
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public static record EnrichedOrderResult(
            ProductionOrderFact order,
            EquipmentFact equipment,
            ProductionLineFact productionLine,
            RuleEvaluationFact ruleEvaluation
    ) {}



}
