package com.item.platform.model;


import com.fasterxml.jackson.annotation.JsonInclude;

import java.util.List;
import java.util.Map;



/**
 * 业务查询意图结果事实
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record LogicalQueryFactResult(
        AssembledBusinessObject primaryObject,
        List<AssembledBusinessObject> relatedObjects,
        List<AssembledLinkRelation> links
) {
    /**
     * 来源信息
     * @param sourceSystem
     * @param sourceRecordId
     * @param observedAt
     * @param freshnessStatus
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public  record ProvenanceMeta(
            String sourceSystem,
            String sourceRecordId,
            String observedAt,
            String freshnessStatus
    ) {}

    /**
     * 业务对象
     * @param objectType
     * @param canonicalId
     * @param attributes
     * @param provenance
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public  record AssembledBusinessObject(
            String objectType,
            String canonicalId,
            Map<String, Object> attributes,
            ProvenanceMeta provenance
    ) {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public  record AssembledLinkRelation(
            String linkName,
            String fromObjectType,
            String fromCanonicalId,
            String toObjectType,
            String toCanonicalId,
            boolean isVerified,
            String sourceSystem
    ) {}
    public record FactSnapshot(
            Map<String, Map<String, AssembledBusinessObject>> factStore,
            List<AssembledLinkRelation> verifiedLinks
    ) {}
}