package com.example.ontology.importer;


import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.neo4j.core.Neo4jClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.io.IOException;
import java.util.*;

@Slf4j
@Service
@RequiredArgsConstructor
public class OntologyNeo4jIngestService {

    private static final Map<String, String> ENTITY_ID_FIELD_MAP = Map.of(
            "Equipment", "equipmentId",
            "ProductionLine", "lineId",
            "ProductionOrder", "orderId",
            "MaintenanceEngineer", "engineerId",
            "MaintenanceWorkOrder", "workOrderId"
    );

    private final JsonSchemaValidationService validationService;
    private final OntologyPipelineProperties properties;
    private final Neo4jClient neo4jClient;
    private final TransactionTemplate transactionTemplate;
    private final ObjectMapper objectMapper;

    /**
     * 验证文件并导入
     * @return
     * @throws IOException
     */
    public Map<String, Object> validateAndIngestConfigured() throws IOException {
        return validateAndIngest(
                properties.getOntologySchemaFile(),
                properties.getOntologyDataFile(),
                properties.getFactsSchemaFile(),
                properties.getFactsDataFile()
        );
    }

    public Map<String, Object> validateAndIngest(
            String ontologySchemaLoc,
            String ontologyDataLoc,
            String factsSchemaLoc,
            String factsDataLoc
    ) throws IOException {
        // 1. 先执行两份 JSON Schema 校验（不通过会直接抛异常并阻断落库）
        JsonNode ontologyNode = validationService.loadAndValidate(
                "ontology-manufacturing.json", ontologySchemaLoc, ontologyDataLoc
        );
        JsonNode factsNode = validationService.loadAndValidate(
                "facts-manufacturing.json", factsSchemaLoc, factsDataLoc
        );

        // 2. Schema 修改不能与数据写入处于同一 Neo4j 事务，先独立执行约束初始化。
        createConstraints();

        // 3. 数据写入保持在同一事务中，确保导入过程具备原子性。
        transactionTemplate.executeWithoutResult(status -> {
            importOntology(ontologyNode);
            importFacts(factsNode);
        });

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("status", "VALIDATED_AND_INGESTED");
        result.put("domain", textOrEmpty(ontologyNode.get("domain")));
        result.put("ontologyVersion", textOrEmpty(ontologyNode.get("ontologyVersion")));
        result.put("objectsCount", arraySize(ontologyNode.get("objects")));
        result.put("equipmentsCount", arraySize(factsNode.get("equipments")));
        result.put("productionOrdersCount", arraySize(factsNode.get("productionOrders")));
        result.put("eventsCount", arraySize(factsNode.get("events")));
        log.info("Schema validation succeeded and data ingested into Neo4j: {}", result);
        return result;
    }

    private void createConstraints() {
        List<String> constraints = List.of(
                "CREATE CONSTRAINT IF NOT EXISTS FOR (d:DomainMeta) REQUIRE d.code IS UNIQUE",
                "CREATE CONSTRAINT IF NOT EXISTS FOR (o:ObjectMeta) REQUIRE o.name IS UNIQUE",
                "CREATE CONSTRAINT IF NOT EXISTS FOR (l:ProductionLine) REQUIRE l.lineId IS UNIQUE",
                "CREATE CONSTRAINT IF NOT EXISTS FOR (e:Equipment) REQUIRE e.equipmentId IS UNIQUE",
                "CREATE CONSTRAINT IF NOT EXISTS FOR (o:ProductionOrder) REQUIRE o.orderId IS UNIQUE",
                "CREATE CONSTRAINT IF NOT EXISTS FOR (m:MaintenanceEngineer) REQUIRE m.engineerId IS UNIQUE",
                "CREATE CONSTRAINT IF NOT EXISTS FOR (w:MaintenanceWorkOrder) REQUIRE w.workOrderId IS UNIQUE",
                "CREATE CONSTRAINT IF NOT EXISTS FOR (ev:Event) REQUIRE ev.eventId IS UNIQUE"
        );
        for (String cypher : constraints) {
            neo4jClient.query(cypher).run();
        }
    }

    private void importOntology(JsonNode ontology) {
        String domain = textOrEmpty(ontology.get("domain"));
        String version = textOrEmpty(ontology.get("ontologyVersion"));

        neo4jClient.query("""
                MERGE (d:DomainMeta {code: $domain})
                SET d.version = $version
                """)
                .bind(domain).to("domain")
                .bind(version).to("version")
                .run();

        for (JsonNode obj : arrayNodes(ontology.get("objects"))) {
            String objName = textOrEmpty(obj.get("name"));
            String objDomain = textOrDefault(obj.get("domain"), domain);
            neo4jClient.query("""
                    MATCH (d:DomainMeta {code: $domain})
                    MERGE (o:ObjectMeta {name: $name})
                    SET o.domain = $objDomain,
                        o.description = $description,
                        o.primaryKey = $primaryKey,
                        o.allowedRoles = $allowedRoles
                    MERGE (d)-[:HAS_OBJECT]->(o)
                    """)
                    .bind(domain).to("domain")
                    .bind(objName).to("name")
                    .bind(objDomain).to("objDomain")
                    .bind(textOrEmpty(obj.get("description"))).to("description")
                    .bind(textOrEmpty(obj.get("primaryKey"))).to("primaryKey")
                    .bind(stringListOrDefault(obj.get("allowedRoles"), List.of("*"))).to("allowedRoles")
                    .run();

            for (JsonNode prop : arrayNodes(obj.get("properties"))) {
                neo4jClient.query("""
                        MATCH (o:ObjectMeta {name: $objName})
                        MERGE (p:PropertyMeta {objectName: $objName, name: $propName})
                        SET p.type = $type,
                            p.source = $source,
                            p.description = $description,
                            p.values = $values,
                            p.category = $category,
                            p.allowedRoles = $allowedRoles
                        MERGE (o)-[:HAS_PROPERTY]->(p)
                        """)
                        .bind(objName).to("objName")
                        .bind(textOrEmpty(prop.get("name"))).to("propName")
                        .bind(textOrEmpty(prop.get("type"))).to("type")
                        .bind(textOrEmpty(prop.get("source"))).to("source")
                        .bind(textOrEmpty(prop.get("description"))).to("description")
                        .bind(nullableStringList(prop.get("values"))).to("values")
                        .bind(textOrNull(prop.get("category"))).to("category")
                        .bind(stringListOrDefault(prop.get("allowedRoles"), List.of("*"))).to("allowedRoles")
                        .run();
            }
        }

        for (JsonNode link : arrayNodes(ontology.get("links"))) {
            String linkDomain = textOrDefault(link.get("domain"), domain);
            neo4jClient.query("""
                    MATCH (d:DomainMeta {code: $domain})
                    MATCH (fromObj:ObjectMeta {name: $fromObj})
                    MATCH (toObj:ObjectMeta {name: $toObj})
                    MERGE (l:LinkMeta {name: $name})
                    SET l.domain = $linkDomain,
                        l.cardinality = $cardinality,
                        l.description = $description
                    MERGE (d)-[:HAS_LINK]->(l)
                    MERGE (l)-[:FROM_OBJECT]->(fromObj)
                    MERGE (l)-[:TO_OBJECT]->(toObj)
                    """)
                    .bind(domain).to("domain")
                    .bind(textOrEmpty(link.get("name"))).to("name")
                    .bind(linkDomain).to("linkDomain")
                    .bind(textOrEmpty(link.get("from"))).to("fromObj")
                    .bind(textOrEmpty(link.get("to"))).to("toObj")
                    .bind(textOrEmpty(link.get("cardinality"))).to("cardinality")
                    .bind(textOrEmpty(link.get("description"))).to("description")
                    .run();
        }

        for (JsonNode rule : arrayNodes(ontology.get("rules"))) {
            String ruleDomain = textOrDefault(rule.get("domain"), domain);
            neo4jClient.query("""
                    MATCH (d:DomainMeta {code: $domain})
                    MERGE (r:RuleMeta {ruleId: $ruleId})
                    SET r.domain = $ruleDomain,
                        r.version = $version,
                        r.description = $description
                    MERGE (d)-[:HAS_RULE]->(r)
                    """)
                    .bind(domain).to("domain")
                    .bind(textOrEmpty(rule.get("ruleId"))).to("ruleId")
                    .bind(ruleDomain).to("ruleDomain")
                    .bind(textOrEmpty(rule.get("version"))).to("version")
                    .bind(textOrEmpty(rule.get("description"))).to("description")
                    .run();
        }

        for (JsonNode action : arrayNodes(ontology.get("actions"))) {
            String actionDomain = textOrDefault(action.get("domain"), domain);
            String paramsJson = toJsonString(action.get("parameters"));
            neo4jClient.query("""
                    MATCH (d:DomainMeta {code: $domain})
                    MERGE (a:ActionMeta {name: $name})
                    SET a.domain = $actionDomain,
                        a.description = $description,
                        a.requiresApproval = $requiresApproval,
                        a.approvalRole = $approvalRole,
                        a.allowedRoles = $allowedRoles,
                        a.parametersJson = $parametersJson,
                        a.preconditions = $preconditions
                    MERGE (d)-[:HAS_ACTION]->(a)
                    """)
                    .bind(domain).to("domain")
                    .bind(textOrEmpty(action.get("name"))).to("name")
                    .bind(actionDomain).to("actionDomain")
                    .bind(textOrEmpty(action.get("description"))).to("description")
                    .bind(action.path("requiresApproval").asBoolean(false)).to("requiresApproval")
                    .bind(textOrNull(action.get("approvalRole"))).to("approvalRole")
                    .bind(stringListOrDefault(action.get("allowedRoles"), List.of("*"))).to("allowedRoles")
                    .bind(paramsJson).to("parametersJson")
                    .bind(stringListOrDefault(action.get("preconditions"), List.of())).to("preconditions")
                    .run();
        }
    }

    private void importFacts(JsonNode facts) {
        String defaultDomain = textOrEmpty(facts.path("datasetMeta").get("domain"));

        // 1. 产线
        for (JsonNode line : arrayNodes(facts.get("lines"))) {
            JsonNode prov = line.path("provenance");
            neo4jClient.query("""
                    MERGE (l:ProductionLine {lineId: $lineId})
                    SET l.domain = $domain,
                        l.name = $name,
                        l.workshop = $workshop,
                        l.status = $status,
                        l.sourceSystem = $sourceSystem,
                        l.observedAt = CASE WHEN $observedAt IS NOT NULL THEN datetime($observedAt) ELSE null END,
                        l.freshnessStatus = $freshnessStatus
                    """)
                    .bind(textOrEmpty(line.get("lineId"))).to("lineId")
                    .bind(textOrDefault(line.get("domain"), defaultDomain)).to("domain")
                    .bind(textOrEmpty(line.get("name"))).to("name")
                    .bind(textOrEmpty(line.get("workshop"))).to("workshop")
                    .bind(textOrEmpty(line.get("status"))).to("status")
                    .bind(textOrNull(prov.get("sourceSystem"))).to("sourceSystem")
                    .bind(textOrNull(prov.get("observedAt"))).to("observedAt")
                    .bind(textOrNull(prov.get("freshnessStatus"))).to("freshnessStatus")
                    .run();
        }

        // 2. 设备及跨系统映射
        for (JsonNode eq : arrayNodes(facts.get("equipments"))) {
            JsonNode ext = eq.path("externalIds");
            JsonNode prov = eq.path("provenance");
            neo4jClient.query("""
                    MERGE (e:Equipment {equipmentId: $equipmentId})
                    SET e.domain = $domain,
                        e.name = $name,
                        e.status = $status,
                        e.location = $location,
                        e.requiredCertification = $requiredCertification,
                        e.mesAssetCode = $mesAssetCode,
                        e.erpWorkCenterId = $erpWorkCenterId,
                        e.eamEquipmentNo = $eamEquipmentNo,
                        e.sourceSystem = $sourceSystem,
                        e.observedAt = CASE WHEN $observedAt IS NOT NULL THEN datetime($observedAt) ELSE null END,
                        e.freshnessStatus = $freshnessStatus
                    WITH e
                    OPTIONAL MATCH (l:ProductionLine {lineId: $lineId})
                    FOREACH (_ IN CASE WHEN l IS NOT NULL THEN [1] ELSE [] END |
                        MERGE (e)-[:ASSIGNED_TO_LINE]->(l)
                    )
                    """)
                    .bind(textOrEmpty(eq.get("equipmentId"))).to("equipmentId")
                    .bind(textOrDefault(eq.get("domain"), defaultDomain)).to("domain")
                    .bind(textOrEmpty(eq.get("name"))).to("name")
                    .bind(textOrEmpty(eq.get("status"))).to("status")
                    .bind(textOrEmpty(eq.get("location"))).to("location")
                    .bind(textOrEmpty(eq.get("requiredCertification"))).to("requiredCertification")
                    .bind(textOrNull(ext.get("MES_ASSET_CODE"))).to("mesAssetCode")
                    .bind(textOrNull(ext.get("ERP_WORK_CENTER_ID"))).to("erpWorkCenterId")
                    .bind(textOrNull(ext.get("EAM_EQUIPMENT_NO"))).to("eamEquipmentNo")
                    .bind(textOrNull(prov.get("sourceSystem"))).to("sourceSystem")
                    .bind(textOrNull(prov.get("observedAt"))).to("observedAt")
                    .bind(textOrNull(prov.get("freshnessStatus"))).to("freshnessStatus")
                    .bind(textOrNull(eq.get("lineId"))).to("lineId")
                    .run();
        }

        // 3. 生产订单
        for (JsonNode order : arrayNodes(facts.get("productionOrders"))) {
            JsonNode prov = order.path("provenance");
            neo4jClient.query("""
                    MERGE (o:ProductionOrder {orderId: $orderId})
                    SET o.domain = $domain,
                        o.productId = $productId,
                        o.plannedStartTime = CASE WHEN $plannedStartTime IS NOT NULL THEN datetime($plannedStartTime) ELSE null END,
                        o.status = $status,
                        o.isProductionImpacting = $isProductionImpacting,
                        o.sourceSystem = $sourceSystem,
                        o.observedAt = CASE WHEN $observedAt IS NOT NULL THEN datetime($observedAt) ELSE null END,
                        o.freshnessStatus = $freshnessStatus
                    WITH o
                    OPTIONAL MATCH (e:Equipment {equipmentId: $equipmentId})
                    FOREACH (_ IN CASE WHEN e IS NOT NULL THEN [1] ELSE [] END |
                        MERGE (o)-[:DEPENDS_ON_EQUIPMENT]->(e)
                    )
                    """)
                    .bind(textOrEmpty(order.get("orderId"))).to("orderId")
                    .bind(textOrDefault(order.get("domain"), defaultDomain)).to("domain")
                    .bind(textOrEmpty(order.get("productId"))).to("productId")
                    .bind(textOrNull(order.get("plannedStartTime"))).to("plannedStartTime")
                    .bind(textOrEmpty(order.get("status"))).to("status")
                    .bind(order.path("isProductionImpacting").asBoolean(false)).to("isProductionImpacting")
                    .bind(textOrNull(prov.get("sourceSystem"))).to("sourceSystem")
                    .bind(textOrNull(prov.get("observedAt"))).to("observedAt")
                    .bind(textOrNull(prov.get("freshnessStatus"))).to("freshnessStatus")
                    .bind(textOrNull(order.get("equipmentId"))).to("equipmentId")
                    .run();
        }

        // 4. 维修工程师
        for (JsonNode eng : arrayNodes(facts.get("engineers"))) {
            JsonNode prov = eng.path("provenance");
            neo4jClient.query("""
                    MERGE (m:MaintenanceEngineer {engineerId: $engineerId})
                    SET m.domain = $domain,
                        m.name = $name,
                        m.active = $active,
                        m.certifications = $certifications,
                        m.sourceSystem = $sourceSystem,
                        m.observedAt = CASE WHEN $observedAt IS NOT NULL THEN datetime($observedAt) ELSE null END,
                        m.freshnessStatus = $freshnessStatus
                    """)
                    .bind(textOrEmpty(eng.get("engineerId"))).to("engineerId")
                    .bind(textOrDefault(eng.get("domain"), defaultDomain)).to("domain")
                    .bind(textOrEmpty(eng.get("name"))).to("name")
                    .bind(eng.path("active").asBoolean(false)).to("active")
                    .bind(stringListOrDefault(eng.get("certifications"), List.of())).to("certifications")
                    .bind(textOrNull(prov.get("sourceSystem"))).to("sourceSystem")
                    .bind(textOrNull(prov.get("observedAt"))).to("observedAt")
                    .bind(textOrNull(prov.get("freshnessStatus"))).to("freshnessStatus")
                    .run();
        }

        // 5. 维修工单
        for (JsonNode wo : arrayNodes(facts.get("workOrders"))) {
            JsonNode prov = wo.path("provenance");
            neo4jClient.query("""
                    MERGE (w:MaintenanceWorkOrder {workOrderId: $workOrderId})
                    SET w.domain = $domain,
                        w.reason = $reason,
                        w.status = $status,
                        w.idempotencyKey = $idempotencyKey,
                        w.sourceSystem = $sourceSystem,
                        w.observedAt = CASE WHEN $observedAt IS NOT NULL THEN datetime($observedAt) ELSE null END,
                        w.freshnessStatus = $freshnessStatus
                    WITH w
                    OPTIONAL MATCH (e:Equipment {equipmentId: $equipmentId})
                    OPTIONAL MATCH (o:ProductionOrder {orderId: $orderId})
                    OPTIONAL MATCH (m:MaintenanceEngineer {engineerId: $engineerId})
                    FOREACH (_ IN CASE WHEN e IS NOT NULL THEN [1] ELSE [] END |
                        MERGE (w)-[:TARGETS_EQUIPMENT]->(e)
                    )
                    FOREACH (_ IN CASE WHEN o IS NOT NULL THEN [1] ELSE [] END |
                        MERGE (w)-[:RELATES_TO_ORDER]->(o)
                    )
                    FOREACH (_ IN CASE WHEN m IS NOT NULL THEN [1] ELSE [] END |
                        MERGE (w)-[:ASSIGNED_ENGINEER]->(m)
                    )
                    """)
                    .bind(textOrEmpty(wo.get("workOrderId"))).to("workOrderId")
                    .bind(textOrDefault(wo.get("domain"), defaultDomain)).to("domain")
                    .bind(textOrEmpty(wo.get("reason"))).to("reason")
                    .bind(textOrEmpty(wo.get("status"))).to("status")
                    .bind(textOrEmpty(wo.get("idempotencyKey"))).to("idempotencyKey")
                    .bind(textOrNull(prov.get("sourceSystem"))).to("sourceSystem")
                    .bind(textOrNull(prov.get("observedAt"))).to("observedAt")
                    .bind(textOrNull(prov.get("freshnessStatus"))).to("freshnessStatus")
                    .bind(textOrNull(wo.get("equipmentId"))).to("equipmentId")
                    .bind(textOrNull(wo.get("orderId"))).to("orderId")
                    .bind(textOrNull(wo.get("engineerId"))).to("engineerId")
                    .run();
        }

        // 6. 规则评估审计节点
        List<JsonNode> ruleEvals = arrayNodes(facts.get("ruleEvaluations"));
        for (int i = 0; i < ruleEvals.size(); i++) {
            JsonNode re = ruleEvals.get(i);
            String subjectId = textOrEmpty(re.get("subjectCanonicalId"));
            String evalId = textOrEmpty(re.get("ruleId")) + "-" + subjectId + "-" + (i + 1);
            JsonNode conclusionNode = re.get("conclusionValue");
            Object conclusionVal = (conclusionNode != null && conclusionNode.isBoolean())
                    ? conclusionNode.asBoolean()
                    : textOrNull(conclusionNode);

            neo4jClient.query("""
                    MERGE (r:RuleEvaluation {evalId: $evalId})
                    SET r.domain = $domain,
                        r.ruleId = $ruleId,
                        r.ruleVersion = $ruleVersion,
                        r.subjectObjectType = $subjectObjectType,
                        r.subjectCanonicalId = $subjectCanonicalId,
                        r.conclusionField = $conclusionField,
                        r.conclusionValue = $conclusionValue,
                        r.supportingFactsJson = $supportingFactsJson,
                        r.evaluatedAt = CASE WHEN $evaluatedAt IS NOT NULL THEN datetime($evaluatedAt) ELSE null END
                    """)
                    .bind(evalId).to("evalId")
                    .bind(textOrDefault(re.get("domain"), defaultDomain)).to("domain")
                    .bind(textOrEmpty(re.get("ruleId"))).to("ruleId")
                    .bind(textOrEmpty(re.get("ruleVersion"))).to("ruleVersion")
                    .bind(textOrEmpty(re.get("subjectObjectType"))).to("subjectObjectType")
                    .bind(subjectId).to("subjectCanonicalId")
                    .bind(textOrEmpty(re.get("conclusionField"))).to("conclusionField")
                    .bind(conclusionVal).to("conclusionValue")
                    .bind(toJsonString(re.get("supportingFacts"))).to("supportingFactsJson")
                    .bind(textOrNull(re.get("evaluatedAt"))).to("evaluatedAt")
                    .run();
        }

        // 7. Action 回执记录
        for (JsonNode receipt : arrayNodes(facts.get("actionReceipts"))) {
            JsonNode createdObj = receipt.path("createdObject");
            neo4jClient.query("""
                    MERGE (ar:ActionReceipt {idempotencyKey: $idempotencyKey})
                    SET ar.domain = $domain,
                        ar.actionName = $actionName,
                        ar.actorUserId = $actorUserId,
                        ar.requestParametersJson = $requestParametersJson,
                        ar.precheckPassed = $precheckPassed,
                        ar.approvalStatus = $approvalStatus,
                        ar.executionStatus = $executionStatus,
                        ar.createdObjectType = $createdObjectType,
                        ar.createdCanonicalId = $createdCanonicalId,
                        ar.recordedAt = CASE WHEN $recordedAt IS NOT NULL THEN datetime($recordedAt) ELSE null END
                    """)
                    .bind(textOrEmpty(receipt.get("idempotencyKey"))).to("idempotencyKey")
                    .bind(textOrDefault(receipt.get("domain"), defaultDomain)).to("domain")
                    .bind(textOrEmpty(receipt.get("actionName"))).to("actionName")
                    .bind(textOrEmpty(receipt.get("actorUserId"))).to("actorUserId")
                    .bind(toJsonString(receipt.get("requestParameters"))).to("requestParametersJson")
                    .bind(receipt.path("precheckPassed").asBoolean(false)).to("precheckPassed")
                    .bind(textOrEmpty(receipt.get("approvalStatus"))).to("approvalStatus")
                    .bind(textOrEmpty(receipt.get("executionStatus"))).to("executionStatus")
                    .bind(textOrNull(createdObj.get("objectType"))).to("createdObjectType")
                    .bind(textOrNull(createdObj.get("canonicalId"))).to("createdCanonicalId")
                    .bind(textOrNull(receipt.get("recordedAt"))).to("recordedAt")
                    .run();
        }
        importLinkInstances(facts);
        importEvents(facts);
    }

    /**
     * 导入业务对象之间的关系实例，并将链路校验和生效期等信息写入关系属性。
     * 这里使用 MERGE 兼容 importFacts 已提前创建的基础关系边，避免重复建边。
     */
    private void importLinkInstances(JsonNode facts) {
        String defaultDomain = textOrEmpty(facts.path("datasetMeta").get("domain"));

        for (JsonNode link : arrayNodes(facts.get("linkInstances"))) {
            upsertLinkInstance(link, defaultDomain);
        }
    }

    private void importEvents(JsonNode facts) {
        String defaultDomain = textOrEmpty(facts.path("datasetMeta").get("domain"));

        for (JsonNode ev : arrayNodes(facts.get("events"))) {
            JsonNode prov = ev.path("provenance");
            String eventId = textOrEmpty(ev.get("eventId"));
            neo4jClient.query("""
                    MERGE (event:Event {eventId: $eventId})
                    SET event.domain = $domain,
                        event.eventType = $eventType,
                        event.occurredAt = CASE WHEN $occurredAt IS NOT NULL THEN datetime($occurredAt) ELSE null END,
                        event.payloadJson = $payloadJson,
                        event.sourceSystem = $sourceSystem,
                        event.sourceRecordId = $sourceRecordId,
                        event.observedAt = CASE WHEN $observedAt IS NOT NULL THEN datetime($observedAt) ELSE null END,
                        event.freshnessStatus = $freshnessStatus
                    """)
                    .bind(eventId).to("eventId")
                    .bind(textOrDefault(ev.get("domain"), defaultDomain)).to("domain")
                    .bind(textOrEmpty(ev.get("eventType"))).to("eventType")
                    .bind(textOrNull(ev.get("occurredAt"))).to("occurredAt")
                    .bind(toJsonString(ev.get("payload"))).to("payloadJson")
                    .bind(textOrNull(prov.get("sourceSystem"))).to("sourceSystem")
                    .bind(textOrNull(prov.get("sourceRecordId"))).to("sourceRecordId")
                    .bind(textOrNull(prov.get("observedAt"))).to("observedAt")
                    .bind(textOrNull(prov.get("freshnessStatus"))).to("freshnessStatus")
                    .run();

            JsonNode subj = ev.path("subject");
            linkEventToEntity(eventId, textOrNull(subj.get("objectType")), textOrNull(subj.get("canonicalId")), "EVENT_SUBJECT");

            for (JsonNode rel : arrayNodes(ev.get("relatedObjects"))) {
                linkEventToEntity(eventId, textOrNull(rel.get("objectType")), textOrNull(rel.get("canonicalId")), "EVENT_RELATED_TO");
            }
        }
    }

    /**
     * 根据 linkInstances 记录补齐 Neo4j 关系边及属性。
     */
    private void upsertLinkInstance(JsonNode link, String defaultDomain) {
        String fromObjectType = textOrNull(link.get("fromObjectType"));
        String toObjectType = textOrNull(link.get("toObjectType"));
        String fromIdField = ENTITY_ID_FIELD_MAP.get(fromObjectType);
        String toIdField = ENTITY_ID_FIELD_MAP.get(toObjectType);
        String linkName = textOrNull(link.get("linkName"));
        String fromCanonicalId = textOrNull(link.get("fromCanonicalId"));
        String toCanonicalId = textOrNull(link.get("toCanonicalId"));

        if (isBlank(fromObjectType) || isBlank(toObjectType)
                || isBlank(fromIdField) || isBlank(toIdField)
                || isBlank(linkName) || isBlank(fromCanonicalId) || isBlank(toCanonicalId)) {
            log.warn("跳过无效 linkInstance，缺少必要字段: {}", link);
            return;
        }

        String cypher = """
                MATCH (from:`%s` {`%s`: $fromCanonicalId})
                MATCH (to:`%s` {`%s`: $toCanonicalId})
                MERGE (from)-[r:`%s`]->(to)
                SET r.domain = $domain,
                    r.linkName = $linkName,
                    r.isVerified = $isVerified,
                    r.effectiveFrom = CASE WHEN $effectiveFrom IS NOT NULL THEN datetime($effectiveFrom) ELSE null END,
                    r.effectiveTo = CASE WHEN $effectiveTo IS NOT NULL THEN datetime($effectiveTo) ELSE null END,
                    r.sourceSystem = $sourceSystem
                """.formatted(
                fromObjectType,
                fromIdField,
                toObjectType,
                toIdField,
                toNeo4jRelType(linkName)
        );

        neo4jClient.query(cypher)
                .bind(textOrDefault(link.get("domain"), defaultDomain)).to("domain")
                .bind(linkName).to("linkName")
                .bind(fromCanonicalId).to("fromCanonicalId")
                .bind(toCanonicalId).to("toCanonicalId")
                .bind(link.path("isVerified").asBoolean(false)).to("isVerified")
                .bind(textOrNull(link.get("effectiveFrom"))).to("effectiveFrom")
                .bind(textOrNull(link.get("effectiveTo"))).to("effectiveTo")
                .bind(textOrNull(link.get("sourceSystem"))).to("sourceSystem")
                .run();
    }

    private void linkEventToEntity(String eventId, String objectType, String canonicalId, String relType) {
        String idField = ENTITY_ID_FIELD_MAP.get(objectType);
        if (eventId.isBlank() || objectType == null || canonicalId == null || idField == null) {
            return;
        }
        String cypher = """
                MATCH (event:Event {eventId: $eventId})
                MATCH (target:`%s` {`%s`: $targetId})
                MERGE (event)-[:%s]->(target)
                """.formatted(objectType, idField, relType);

        neo4jClient.query(cypher)
                .bind(eventId).to("eventId")
                .bind(canonicalId).to("targetId")
                .run();
    }

    private String toJsonString(JsonNode node) {
        if (node == null || node.isNull() || node.isMissingNode()) {
            return "{}";
        }
        try {
            return objectMapper.writeValueAsString(node);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("JSON 序列化失败", e);
        }
    }

    private List<JsonNode> arrayNodes(JsonNode node) {
        if (node == null || !node.isArray()) {
            return Collections.emptyList();
        }
        List<JsonNode> list = new ArrayList<>();
        node.forEach(list::add);
        return list;
    }

    private int arraySize(JsonNode node) {
        return (node != null && node.isArray()) ? node.size() : 0;
    }

    private String textOrEmpty(JsonNode node) {
        return (node == null || node.isNull() || node.isMissingNode()) ? "" : node.asText();
    }

    private String textOrNull(JsonNode node) {
        return (node == null || node.isNull() || node.isMissingNode()) ? null : node.asText();
    }

    private String textOrDefault(JsonNode node, String def) {
        String val = textOrNull(node);
        return (val == null || val.isBlank()) ? def : val;
    }

    private String toNeo4jRelType(String linkName) {
        return linkName.replaceAll("([a-z])([A-Z]+)", "$1_$2").toUpperCase();
    }

    private boolean isBlank(String value) {
        return value == null || value.isBlank();
    }

    private List<String> stringListOrDefault(JsonNode node, List<String> def) {
        if (node == null || !node.isArray()) {
            return def;
        }
        List<String> list = new ArrayList<>();
        node.forEach(n -> {
            if (n != null && !n.isNull()) {
                list.add(n.asText());
            }
        });
        return list;
    }

    private List<String> nullableStringList(JsonNode node) {
        if (node == null || node.isNull() || !node.isArray()) {
            return null;
        }
        List<String> list = new ArrayList<>();
        node.forEach(n -> {
            if (n != null && !n.isNull()) {
                list.add(n.asText());
            }
        });
        return list;
    }
}
