package com.item.platform.ontology.repository;

import com.item.platform.model.LogicalQueryFactResult;
import com.item.platform.model.OntologySchema;
import com.item.platform.model.OntologySchema.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.neo4j.core.Neo4jClient;
import org.springframework.stereotype.Repository;

import java.util.*;

import static com.item.platform.util.CollectionUtils.*;
import static com.item.platform.util.Neo4jUtils.toNeo4jRelType;
import static com.item.platform.util.StringUtils.*;

/**
 * Neo4jOntology查询服务
 */
@Slf4j
@Repository
@RequiredArgsConstructor
public class Neo4jOntologyFactRepository extends BaseOntologyRepository {
    private final ObjectMapper objectMapper = new ObjectMapper();
    @Autowired
    private  Neo4jClient neo4jClient;

    /**
     * 添加ontologySchema和fact
     * @param ontologySchema
     * @return
     */
    public LogicalQueryFactResult.FactSnapshot loadFactSnapshotFromNeo4j(OntologySchema ontologySchema) {
        Map<String, Map<String, LogicalQueryFactResult.AssembledBusinessObject>> dbFactStore = new LinkedHashMap<>();
        for (ObjectSchema objectSchema : ontologySchema.objects()){
            dbFactStore.put(objectSchema.name(),loadObjectFactsFromNeo4j(objectSchema.name(),objectSchema.primaryKey()));
        }

//        dbFactStore.put("ProductionOrder", loadObjectFactsFromNeo4j("ProductionOrder", "orderId"));
//        dbFactStore.put("Equipment", loadObjectFactsFromNeo4j("Equipment", "equipmentId"));
//        dbFactStore.put("ProductionLine", loadObjectFactsFromNeo4j("ProductionLine", "lineId"));
//        dbFactStore.put("MaintenanceEngineer", loadObjectFactsFromNeo4j("MaintenanceEngineer", "engineerId"));
//        dbFactStore.put("MaintenanceWorkOrder", loadObjectFactsFromNeo4j("MaintenanceWorkOrder", "workOrderId"));
        return new LogicalQueryFactResult.FactSnapshot(dbFactStore, loadVerifiedLinksFromNeo4j(ontologySchema));
    }

    /**
     * 按现有 AssembledBusinessObject 结构从 Neo4j 节点属性还原业务对象，并补齐 provenance。
     */
    private Map<String, LogicalQueryFactResult.AssembledBusinessObject> loadObjectFactsFromNeo4j(String objectType, String pkField) {
        String cypher = """
                MATCH (n:`%s`)
                RETURN properties(n) AS props
                """.formatted(objectType);
        Collection<Map<String, Object>> rows = neo4jClient.query(cypher).fetch().all();
        Map<String, LogicalQueryFactResult.AssembledBusinessObject> result = new LinkedHashMap<>();
        for (Map<String, Object> row : rows) {
            Map<String, Object> props = toMutableMap(row.get("props"));
            if (props.isEmpty()) {
                continue;
            }
            String canonicalId = textValue(props.get(pkField));
            if (canonicalId == null || canonicalId.isBlank()) {
                continue;
            }

            LogicalQueryFactResult.ProvenanceMeta provenance = extractProvenance(props);
            props.put("provenance", provenance == null ? null : toProvenanceAttributes(provenance));
            result.put(canonicalId, new LogicalQueryFactResult.AssembledBusinessObject(objectType, canonicalId, props, provenance));
        }
        return result;
    }

    /**
     * 加载对象之间的边
     * @param ontologySchema
     * @return
     */
    private List<LogicalQueryFactResult.AssembledLinkRelation> loadVerifiedLinksFromNeo4j(OntologySchema ontologySchema) {
        List<LogicalQueryFactResult.AssembledLinkRelation> linksFromNodes = loadVerifiedLinksFromLinkInstanceNodes();
        if (!linksFromNodes.isEmpty()) {
            return linksFromNodes;
        }
        log.warn("Neo4j 中未读取到 LinkInstance/linkInstances 节点，回退到关系边扫描模式");
        return loadVerifiedLinksFromRelations(ontologySchema);
    }

    /**
     * 优先从 linkInstances 实例节点读取已核验且当前有效的关系事实。
     * 兼容历史上可能存在的 LinkInstance / linkInstances 两种标签命名。
     */
    private List<LogicalQueryFactResult.AssembledLinkRelation> loadVerifiedLinksFromLinkInstanceNodes() {
        String cypher = """
                MATCH (li)
                WHERE li:LinkInstance OR li:linkInstances
                RETURN properties(li) AS props
                """;
        Collection<Map<String, Object>> rows = neo4jClient.query(cypher).fetch().all();
        List<LogicalQueryFactResult.AssembledLinkRelation> links = new ArrayList<>();
        for (Map<String, Object> row : rows) {
            Map<String, Object> props = toMutableMap(row.get("props"));
            boolean verified = Boolean.parseBoolean(String.valueOf(props.getOrDefault("isVerified", "false")));
            String effectiveTo = textValue(props.get("effectiveTo"));
            boolean effective = effectiveTo == null || effectiveTo.isBlank();
            if (!verified || !effective) {
                continue;
            }

            String linkName = textValue(props.get("linkName"));
            String fromObjectType = textValue(props.get("fromObjectType"));
            String fromCanonicalId = textValue(props.get("fromCanonicalId"));
            String toObjectType = textValue(props.get("toObjectType"));
            String toCanonicalId = textValue(props.get("toCanonicalId"));
            if (isBlank(linkName) || isBlank(fromObjectType) || isBlank(fromCanonicalId)
                    || isBlank(toObjectType) || isBlank(toCanonicalId)) {
                log.warn("跳过字段不完整的 linkInstance 节点: {}", props);
                continue;
            }

            links.add(new LogicalQueryFactResult.AssembledLinkRelation(
                    linkName,
                    fromObjectType,
                    fromCanonicalId,
                    toObjectType,
                    toCanonicalId,
                    true,
                    textValue(props.get("sourceSystem")) == null ? "UNKNOWN" : textValue(props.get("sourceSystem"))
            ));
        }
        return links;
    }
    /**
     * 查询对象之间的关系
     * 兼容旧库中只有关系边、没有 linkInstances 节点的情况。
     */
    private List<LogicalQueryFactResult.AssembledLinkRelation> loadVerifiedLinksFromRelations(OntologySchema ontology) {
        List<LogicalQueryFactResult.AssembledLinkRelation> links = new ArrayList<>();
        for (LinkSchema linkDef : safeList(ontology.links())) {
            String fromPk = OBJECT_ID_FIELD_MAP.get(linkDef.from());
            String toPk = OBJECT_ID_FIELD_MAP.get(linkDef.to());
            if (fromPk == null || toPk == null) {
                continue;
            }

            String cypher = """
                    MATCH (from:`%s`)-[r:`%s`]->(to:`%s`)
                    RETURN $linkName AS linkName,
                           from.`%s` AS fromCanonicalId,
                           to.`%s` AS toCanonicalId,
                           coalesce(r.isVerified, true) AS isVerified,
                           CASE WHEN r.effectiveTo IS NULL THEN null ELSE toString(r.effectiveTo) END AS effectiveTo,
                           coalesce(r.sourceSystem, 'UNKNOWN') AS sourceSystem
                    """.formatted(linkDef.from(), toNeo4jRelType(linkDef.name()), linkDef.to(), fromPk, toPk);

            Collection<Map<String, Object>> rows = neo4jClient.query(cypher)
                    .bind(linkDef.name()).to("linkName")
                    .fetch()
                    .all();

            for (Map<String, Object> row : rows) {
                boolean verified = Boolean.TRUE.equals(row.get("isVerified"));
                String effectiveTo = textValue(row.get("effectiveTo"));
                boolean effective = effectiveTo == null || effectiveTo.isBlank();
                if (!verified || !effective) {
                    continue;
                }
                links.add(new LogicalQueryFactResult.AssembledLinkRelation(
                        linkDef.name(),
                        linkDef.from(),
                        textValue(row.get("fromCanonicalId")),
                        linkDef.to(),
                        textValue(row.get("toCanonicalId")),
                        true,
                        textValue(row.get("sourceSystem")) == null ? "UNKNOWN" : textValue(row.get("sourceSystem"))
                ));
            }
        }
        return links;
    }
}
