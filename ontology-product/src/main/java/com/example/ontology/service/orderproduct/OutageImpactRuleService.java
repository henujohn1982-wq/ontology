package com.example.ontology.service.orderproduct;

import com.example.ontology.model.FactModel.*;
import com.example.ontology.model.ResultModel.*;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.annotation.PostConstruct;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.io.InputStream;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

@Service
public class OutageImpactRuleService {

    private static final String DOMAIN = "ManufacturingMaintenance";
    private static final String RULE_ID = "EquipmentOutageImpact";
    private static final String DEFAULT_RULE_VERSION = "v2.3.1";

    private final ObjectMapper objectMapper;

    private String ruleVersion = DEFAULT_RULE_VERSION;
    private final Map<String, ProductionLineFact> lines = new ConcurrentHashMap<>();
    private final Map<String, EquipmentFact> equipments = new ConcurrentHashMap<>();
    private final Map<String, ProductionOrderFact> orders = new ConcurrentHashMap<>();
    private final Map<String, MaintenanceEngineerFact> engineers = new ConcurrentHashMap<>();
    private final List<LinkInstanceFact> links = new ArrayList<>();
    private final Map<String, RuleEvaluationFact> evaluationStore = new ConcurrentHashMap<>();

    public OutageImpactRuleService(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    @PostConstruct
    public void loadFacts() throws IOException {
        try (InputStream in = new ClassPathResource("ontology/facts-manufacturing.json").getInputStream()) {
            JsonNode root = objectMapper.readTree(in);
            this.ruleVersion = root.path("datasetMeta").path("ruleVersion").asText(DEFAULT_RULE_VERSION);

            readArray(root, "lines", ProductionLineFact.class).forEach(l -> lines.put(l.lineId(), l));
            readArray(root, "equipments", EquipmentFact.class).forEach(e -> equipments.put(e.equipmentId(), e));
            readArray(root, "productionOrders", ProductionOrderFact.class).forEach(o -> orders.put(o.orderId(), o));
            readArray(root, "engineers", MaintenanceEngineerFact.class).forEach(eng -> engineers.put(eng.engineerId(), eng));
            links.addAll(readArray(root, "linkInstances", LinkInstanceFact.class));

            for (RuleEvaluationFact rec : readArray(root, "ruleEvaluations", RuleEvaluationFact.class)) {
                evaluationStore.put(rec.subjectCanonicalId(), rec);
            }
        }
    }

    /**
     * 对指定生产订单执行 EquipmentOutageImpact 规则判断并留存依据
     */
    public OrderImpactEvaluationResult evaluateOrder(String orderId) {
        ProductionOrderFact order = orders.get(orderId);
        if (order == null) {
            throw new NoSuchElementException("未找到生产订单: " + orderId);
        }

        EquipmentFact equipment = resolveEquipment(order);
        ProductionLineFact line = resolveLine(equipment, order);

        // 事实提取
        String equipmentStatus = equipment != null ? equipment.status() : null;
        String orderStatus = order.status();

        // 规则判断：Equipment.status == "故障停机" 且 ProductionOrder.status != "已完成"
        boolean isImpacting = "故障停机".equals(equipmentStatus) && !"已完成".equals(orderStatus);

        // 更新订单派生属性 isProductionImpacting
        ProductionOrderFact updatedOrder = new ProductionOrderFact(
                order.domain(),
                order.orderId(),
                order.productId(),
                order.plannedStartTime(),
                order.status(),
                isImpacting,
                equipment != null ? equipment.equipmentId() : order.equipmentId(),
                line != null ? line.lineId() : order.lineId(),
                order.provenance()
        );
        orders.put(order.orderId(), updatedOrder);

        // 组装支撑事实（supportingFacts）
        List<SupportingFactItem> supportingFacts = new ArrayList<>();
        if (equipment != null) {
            supportingFacts.add(new SupportingFactItem(
                    "Equipment",
                    equipment.equipmentId(),
                    "status",
                    equipment.status(),
                    equipment.provenance() != null ? equipment.provenance().sourceSystem() : "MES_REALTIME"
            ));
        }
        supportingFacts.add(new SupportingFactItem(
                "ProductionOrder",
                updatedOrder.orderId(),
                "status",
                updatedOrder.status(),
                updatedOrder.provenance() != null ? updatedOrder.provenance().sourceSystem() : "ERP"
        ));

        String evaluatedAt = Instant.now().toString();
        RuleEvaluationFact evaluation = new RuleEvaluationFact(
                DOMAIN,
                RULE_ID,
                ruleVersion,
                "ProductionOrder",
                updatedOrder.orderId(),
                "isProductionImpacting",
                isImpacting,
                supportingFacts,
                evaluatedAt
        );
        evaluationStore.put(updatedOrder.orderId(), evaluation);

        // 识别符合在岗与资质要求的候选维修人员
        List<CandidateEngineer> candidates = findCandidateEngineers(equipment);

        return new OrderImpactEvaluationResult(
                updatedOrder,
                equipment,
                line,
                evaluation,
                candidates
        );
    }

    /**
     * 对全部生产订单执行规则评估
     */
    public List<OrderImpactEvaluationResult> evaluateAllOrders() {
        return orders.keySet().stream()
                .sorted()
                .map(this::evaluateOrder)
                .toList();
    }

    /**
     * 查询已留存的规则评估记录
     */
    public Optional<RuleEvaluationFact> getSavedEvaluation(String orderId) {
        return Optional.ofNullable(evaluationStore.get(orderId));
    }

    private EquipmentFact resolveEquipment(ProductionOrderFact order) {
        Optional<String> linkedEqId = links.stream()
                .filter(l -> "dependsOnEquipment".equals(l.linkName()))
                .filter(l -> "ProductionOrder".equals(l.fromObjectType()))
                .filter(l -> order.orderId().equals(l.fromCanonicalId()))
                .filter(l -> "Equipment".equals(l.toObjectType()))
                .filter(l -> l.isVerified() && l.effectiveTo() == null)
                .map(LinkInstanceFact::toCanonicalId)
                .findFirst();

        String eqId = linkedEqId.orElse(order.equipmentId());
        return eqId != null ? equipments.get(eqId) : null;
    }

    private ProductionLineFact resolveLine(EquipmentFact equipment, ProductionOrderFact order) {
        String lineId = null;
        if (equipment != null) {
            lineId = links.stream()
                    .filter(l -> "assignedToLine".equals(l.linkName()))
                    .filter(l -> "Equipment".equals(l.fromObjectType()))
                    .filter(l -> equipment.equipmentId().equals(l.fromCanonicalId()))
                    .filter(l -> "ProductionLine".equals(l.toObjectType()))
                    .filter(l -> l.isVerified() && l.effectiveTo() == null)
                    .map(LinkInstanceFact::toCanonicalId)
                    .findFirst()
                    .orElse(equipment.lineId());
        }
        if (lineId == null) {
            lineId = order.lineId();
        }
        return lineId != null ? lines.get(lineId) : null;
    }

    private List<CandidateEngineer> findCandidateEngineers(EquipmentFact equipment) {
        String requiredCert = equipment != null ? equipment.requiredCertification() : null;
        return engineers.values().stream()
                .sorted(Comparator.comparing(MaintenanceEngineerFact::engineerId))
                .map(eng -> {
                    boolean hasCert = requiredCert == null || requiredCert.isBlank()
                            || (eng.certifications() != null && eng.certifications().contains(requiredCert));
                    boolean qualified = eng.active() && hasCert;
                    return new CandidateEngineer(
                            eng.engineerId(),
                            eng.name(),
                            eng.active(),
                            requiredCert,
                            qualified
                    );
                })
                .toList();
    }

    private <T> List<T> readArray(JsonNode root, String field, Class<T> clazz) {
        JsonNode arr = root.get(field);
        if (arr == null || !arr.isArray()) {
            return List.of();
        }
        List<T> list = new ArrayList<>();
        for (JsonNode item : arr) {
            list.add(objectMapper.convertValue(item, clazz));
        }
        return list;
    }
}
