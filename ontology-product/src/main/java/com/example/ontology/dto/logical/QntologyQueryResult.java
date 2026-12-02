package com.example.ontology.dto.logical;
import com.fasterxml.jackson.annotation.JsonInclude;

import java.util.List;
import java.util.Map;
/**
 * 业务语义逻辑查询结果模型
 */
public class QntologyQueryResult {
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record RelatedInstanceNode(
            String objectType,
            String canonicalId,
            int depth,
            Map<String, Object> attributes
    ) {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record RelatedLinkEdge(
            String linkName,
            String fromObjectType,
            String fromCanonicalId,
            String toObjectType,
            String toCanonicalId,
            boolean isVerified,
            String sourceSystem
    ) {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record GenericQueryItemResult(
            String rootObjectType,
            String rootCanonicalId,
            Map<String, Object> rootAttributes,
            List<RelatedInstanceNode> relatedInstances, // 所有关联上的实例（如 Equipment、ProductionLine）
            List<RelatedLinkEdge> links                 // 对应的关系边（如 dependsOnEquipment、assignedToLine）
    ) {}
}
