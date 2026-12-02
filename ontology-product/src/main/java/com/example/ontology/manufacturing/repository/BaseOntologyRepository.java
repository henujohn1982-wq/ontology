package com.example.ontology.manufacturing.repository;

import com.example.ontology.dto.logical.LogicalQueryFactResult;
import org.springframework.stereotype.Repository;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static com.example.ontology.util.StringUtils.removeTextValue;

@Repository
public class BaseOntologyRepository {
    public static final Map<String, String> OBJECT_ID_FIELD_MAP = Map.of(
            "ProductionOrder", "orderId",
            "Equipment", "equipmentId",
            "ProductionLine", "lineId",
            "MaintenanceEngineer", "engineerId",
            "MaintenanceWorkOrder", "workOrderId"
    );
    public boolean hasPermission(List<String> userRoles, List<String> allowedRoles) {
        if (allowedRoles == null || allowedRoles.isEmpty()) {
            return false;
        }
        if (allowedRoles.contains("*")) {
            return true;
        }
        return userRoles.stream().anyMatch(allowedRoles::contains);
    }
    public Map<String, Object> toProvenanceAttributes(LogicalQueryFactResult.ProvenanceMeta provenance) {
        Map<String, Object> attributes = new LinkedHashMap<>();
        attributes.put("sourceSystem", provenance.sourceSystem());
        attributes.put("sourceRecordId", provenance.sourceRecordId());
        attributes.put("observedAt", provenance.observedAt());
        attributes.put("freshnessStatus", provenance.freshnessStatus());
        return attributes;
    }
    public LogicalQueryFactResult.ProvenanceMeta extractProvenance(Map<String, Object> props) {
        String sourceSystem = removeTextValue(props, "sourceSystem");
        String observedAt = removeTextValue(props, "observedAt");
        String freshnessStatus = removeTextValue(props, "freshnessStatus");
        String sourceRecordId = removeTextValue(props, "sourceRecordId");
        if (sourceSystem == null && observedAt == null && freshnessStatus == null && sourceRecordId == null) {
            return null;
        }
        return new LogicalQueryFactResult.ProvenanceMeta(sourceSystem, sourceRecordId, observedAt, freshnessStatus);
    }
    public record FactSnapshot(
            Map<String, Map<String, LogicalQueryFactResult.AssembledBusinessObject>> factStore,
            List<LogicalQueryFactResult.AssembledLinkRelation> verifiedLinks
    ) {}
}
