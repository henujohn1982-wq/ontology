package com.item.platform.ontology.service;

import com.item.platform.dto.logical.LogicalQueryFactResult.*;
import com.item.platform.ontology.repository.BaseOntologyRepository;
import com.item.platform.model.OntologySchema;
import com.item.platform.model.ResultModel.*;
import com.item.platform.util.JsonUtils;
import com.fasterxml.jackson.databind.JsonNode;
import jakarta.annotation.PostConstruct;
import lombok.Getter;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 本体事实服务类
 * 垂直业务系统数据的快照
 */
@Slf4j
@Service
@Getter
public class OntologyFactService {
    @Autowired
    private OntologyQueryService ontologyQueryService;
    private BaseOntologyRepository.FactSnapshot factSnapshot;
    private Map<String, Map<String, AssembledBusinessObject>> activeFactStore;
    private List<AssembledLinkRelation> activeVerifiedLinks;
    private final Map<String, ActionExecutionReceipt> receiptStore = new ConcurrentHashMap<>();

    @PostConstruct
    public  void loadSnapshot(){
        String domain = Baseservice.DEFAULT_DOMAIN;
        List<String> userRoles =List.of("PRODUCTION_SUPERVISOR");
        OntologySchema ontologySchema = ontologyQueryService.queryAvailableDefinitions(domain,userRoles);
        factSnapshot = ontologyQueryService.loadFactSnapshotFromNeo4j(ontologySchema);
        activeFactStore = factSnapshot.factStore();
        activeVerifiedLinks = factSnapshot.verifiedLinks();
    }
    public Optional<AssembledBusinessObject> findObject(String objectType, String canonicalId) {
        if (objectType == null || canonicalId == null) {
            return Optional.empty();
        }
        Map<String, Map<String, AssembledBusinessObject>> activeFactStore = factSnapshot.factStore();
        return Optional.ofNullable(activeFactStore.getOrDefault(objectType, Map.of()).get(canonicalId));
    }
    public void upsertObject(AssembledBusinessObject obj) {
        if (obj != null && obj.objectType() != null && obj.canonicalId() != null) {
            activeFactStore.computeIfAbsent(obj.objectType(), k -> new ConcurrentHashMap<>())
                    .put(obj.canonicalId(), obj);
        }
    }
    public void saveReceipt(ActionExecutionReceipt receipt) {
        if (receipt != null) {
            //TODO 后续需要持久化到数据库
            log.info("保存回执，用于审计、解释和防重放，回执信息：\n {}", JsonUtils.toJson(receipt));
            receiptStore.put(receipt.idempotencyKey(), receipt);//本体运行时事实数据层存一份回执
        }
    }


    private ProvenanceMeta parseProvenance(JsonNode provNode) {
        if (provNode == null || provNode.isMissingNode() || provNode.isNull()) {
            return null;
        }
        return new ProvenanceMeta(
                provNode.path("sourceSystem").asText(null),
                provNode.path("sourceRecordId").asText(null),
                provNode.path("observedAt").asText(null),
                provNode.path("freshnessStatus").asText(null)
        );
    }


}
