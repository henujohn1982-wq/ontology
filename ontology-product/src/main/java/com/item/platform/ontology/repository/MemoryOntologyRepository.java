package com.item.platform.ontology.repository;

import com.item.platform.model.LogicalQueryFactResult;
import com.item.platform.model.OntologySchema;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Repository;

import java.io.IOException;
import java.io.InputStream;
import java.util.*;
import java.util.stream.Collectors;

@Slf4j
@Repository
public class MemoryOntologyRepository extends BaseOntologyRepository {
    private final ObjectMapper objectMapper = new ObjectMapper();
    /**
     * 默认从本地 JSON 初始化本体定义，兼容当前启动行为。
     */
    public OntologySchema loadOntologySchema(String targetDomain,List<String> userRoles) throws IOException {
        try (InputStream ontoIn = new ClassPathResource("ontology/ontology-manufacturing.json").getInputStream()) {
            OntologySchema ontologySchema = objectMapper.readValue(ontoIn, OntologySchema.class);
            List<OntologySchema.ObjectSchema> visibleObjects = ontologySchema.objects().stream()
                    .filter(obj -> obj.domain().equalsIgnoreCase(targetDomain))
                    .filter(obj -> hasPermission(userRoles, obj.allowedRoles()))
                    .map(obj -> filterObjectProperties(obj, userRoles))
                    .collect(Collectors.toList());

            Set<String> visibleObjectNames = visibleObjects.stream()
                    .map(OntologySchema.ObjectSchema::name)
                    .collect(Collectors.toSet());

            List<OntologySchema.LinkSchema> visibleLinks = ontologySchema.links().stream()
                    .filter(link -> link.domain().equalsIgnoreCase(targetDomain))
                    .filter(link -> visibleObjectNames.contains(link.from()) && visibleObjectNames.contains(link.to()))
                    .collect(Collectors.toList());

            List<OntologySchema.RuleSchema> activeRules = ontologySchema.rules().stream()
                    .filter(rule -> rule.domain().equalsIgnoreCase(targetDomain))
                    .collect(Collectors.toList());

            List<OntologySchema.ActionSchema> allowedActions = ontologySchema.actions().stream()
                    .filter(action -> action.domain().equalsIgnoreCase(targetDomain))
                    .filter(action -> hasPermission(userRoles, action.allowedRoles()))
                    .collect(Collectors.toList());

            return OntologySchema.builder()
                    .ontologyVersion("v2.4.0")
                    .domain(targetDomain)
                    .objects(visibleObjects)
                    .links(visibleLinks)
                    .rules(activeRules)
                    .actions(allowedActions)
                    .build();
        }
    }
    private OntologySchema.ObjectSchema filterObjectProperties(OntologySchema.ObjectSchema original, List<String> userRoles) {
        List<OntologySchema.PropertySchema> filteredProps = original.properties().stream()
                .filter(prop -> hasPermission(userRoles, prop.allowedRoles()))
                .collect(Collectors.toList());

        return OntologySchema.ObjectSchema.builder()
                .name(original.name())
                .domain(original.domain())
                .description(original.description())
                .primaryKey(original.primaryKey())
                .properties(filteredProps)
                .build();
    }
    public LogicalQueryFactResult.FactSnapshot loadFactSnapshot(OntologySchema ontologySchema) throws  IOException{
        try (InputStream factsIn = new ClassPathResource("ontology/facts-manufacturing.json").getInputStream()) {
            JsonNode factsRoot = objectMapper.readTree(factsIn);
            Map<String, Map<String, LogicalQueryFactResult.AssembledBusinessObject>> dbFactStore = new LinkedHashMap<>();
            dbFactStore.put("ProductionOrder", loadObjectFacts(factsRoot, "productionOrders", "ProductionOrder", "orderId"));
            dbFactStore.put("Equipment", loadObjectFacts(factsRoot, "equipments", "Equipment", "equipmentId"));
            dbFactStore.put("ProductionLine", loadObjectFacts(factsRoot, "lines", "ProductionLine", "lineId"));
            dbFactStore.put("MaintenanceEngineer", loadObjectFacts(factsRoot, "engineers", "MaintenanceEngineer", "engineerId"));
            dbFactStore.put("MaintenanceWorkOrder", loadObjectFacts(factsRoot, "workOrders", "MaintenanceWorkOrder", "workOrderId"));
            return new LogicalQueryFactResult.FactSnapshot(dbFactStore, loadVerifiedLinks(factsRoot));

        }
    }
    public Map<String,LogicalQueryFactResult.AssembledBusinessObject> loadObjectFacts(OntologySchema ontologySchema,String objectType, String pkField){
        try {
            LogicalQueryFactResult.FactSnapshot   factSnapshot  = loadFactSnapshot(ontologySchema);
            Map<String, Map<String, LogicalQueryFactResult.AssembledBusinessObject>> factStore = factSnapshot.factStore();
            Map<String, LogicalQueryFactResult.AssembledBusinessObject>  assembledBusinessObject = factStore.get(objectType);
            return assembledBusinessObject;
        } catch (IOException e) {
            log.error(e.getMessage(),e);
        }
        return Map.of();
    }

    @SuppressWarnings("unchecked")
    private Map<String, LogicalQueryFactResult.AssembledBusinessObject> loadObjectFacts(JsonNode factsRoot, String arrayField, String objectType, String pkField) {
        Map<String, LogicalQueryFactResult.AssembledBusinessObject> map = new LinkedHashMap<>();
        if (factsRoot.has(arrayField) && factsRoot.get(arrayField).isArray()) {
            for (JsonNode item : factsRoot.get(arrayField)) {
                Map<String, Object> attrs = objectMapper.convertValue(item, Map.class);
                String pkVal = item.path(pkField).asText(null);
                if (pkVal != null && !pkVal.isBlank()) {
                    LogicalQueryFactResult.ProvenanceMeta prov = parseProvenance(item.get("provenance"));
                    map.put(pkVal, new LogicalQueryFactResult.AssembledBusinessObject(objectType, pkVal, attrs, prov));
                }
            }
        }
        return map;
//        factStore.put(objectType, map);
    }
    public List<LogicalQueryFactResult.AssembledLinkRelation> loadVerifiedLinks (JsonNode factsRoot){
        List<LogicalQueryFactResult.AssembledLinkRelation> verifiedLinks = new ArrayList<>();
        if (factsRoot.has("linkInstances") && factsRoot.get("linkInstances").isArray()) {
            for (JsonNode linkNode : factsRoot.get("linkInstances")) {
                boolean verified = linkNode.path("isVerified").asBoolean(false);
                boolean effective = linkNode.path("effectiveTo").isNull() || linkNode.path("effectiveTo").asText().isBlank();
                if (verified && effective) {
                    verifiedLinks.add(new LogicalQueryFactResult.AssembledLinkRelation(
                            linkNode.path("linkName").asText(),
                            linkNode.path("fromObjectType").asText(),
                            linkNode.path("fromCanonicalId").asText(),
                            linkNode.path("toObjectType").asText(),
                            linkNode.path("toCanonicalId").asText(),
                            true,
                            linkNode.path("sourceSystem").asText("UNKNOWN")
                    ));
                }
            }
        }
        return verifiedLinks;
    }
    private LogicalQueryFactResult.ProvenanceMeta parseProvenance(JsonNode provNode) {
        if (provNode == null || provNode.isMissingNode() || provNode.isNull()) {
            return null;
        }
        return new LogicalQueryFactResult.ProvenanceMeta(
                provNode.path("sourceSystem").asText(null),
                provNode.path("sourceRecordId").asText(null),
                provNode.path("observedAt").asText(null),
                provNode.path("freshnessStatus").asText(null)
        );
    }

}
