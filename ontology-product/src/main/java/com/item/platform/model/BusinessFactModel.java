package com.item.platform.model;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.util.List;
import java.util.Map;

public class BusinessFactModel {
    /**
     * 产品线事实
     * @param domain
     * @param lineId
     * @param name
     * @param workshop
     * @param status
     * @param provenance
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record ProductionLineFact(
            String domain,
            String lineId,
            String name,
            String workshop,
            String status,
            OntologyFactModel.ProvenanceFact provenance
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
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public  record EquipmentFact(
            String domain,
            String equipmentId,
            String name,
            String status,
            String location,
            String lineId,
            String requiredCertification,
            Map<String, String> externalIds,
            OntologyFactModel.ProvenanceFact provenance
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
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public  record ProductionOrderFact(
            String domain,
            String orderId,
            String productId,
            String plannedStartTime,
            String status,
            boolean isProductionImpacting,
            String equipmentId,
            String lineId,
            OntologyFactModel.ProvenanceFact provenance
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
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record MaintenanceEngineerFact(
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
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public  record CandidateEngineer(
            String engineerId,
            String name,
            boolean active,
            String requiredCertification,
            boolean qualified
    ) {}
}
