package com.example.ontology.service.orderproduct;

import com.example.ontology.dto.logical.LogicalQuery;
import com.example.ontology.model.FactModel.*;
import com.fasterxml.jackson.databind.DeserializationFeature;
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
public class OntologyQueryAndRuleService {

    private static final String DOMAIN = "ManufacturingMaintenance";
    private static final String RULE_ID = "EquipmentOutageImpact";
    private static final String DEFAULT_RULE_VERSION = "v2.3.1";

    private final ObjectMapper objectMapper = new ObjectMapper();

    private String ruleVersion = DEFAULT_RULE_VERSION;
    private Map<String, ProductionLineFact> lineMap = new ConcurrentHashMap<>();
    private Map<String, EquipmentFact> equipmentMap = new ConcurrentHashMap<>();
    private Map<String, ProductionOrderFact> orderMap = new ConcurrentHashMap<>();
    private List<LinkInstanceFact> linkInstances = new ArrayList<>();
    private final Map<String, RuleEvaluationFact> evaluationStore = new ConcurrentHashMap<>();

    @PostConstruct
    public void loadFacts() throws IOException {
        try (InputStream in = new ClassPathResource("ontology/facts-manufacturing.json").getInputStream()) {
            // 事实文件由多个模块共用，此服务只读取规则评估所需的字段。
            FactsDataset dataset = objectMapper.readerFor(FactsDataset.class)
                    .without(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
                    .readValue(in);

            if (dataset.datasetMeta() != null && dataset.datasetMeta().get("ruleVersion") != null) {
                this.ruleVersion = String.valueOf(dataset.datasetMeta().get("ruleVersion"));
            }

            if (dataset.lines() != null) {
                dataset.lines().forEach(l -> lineMap.put(l.lineId(), l));
            }
            if (dataset.equipments() != null) {
                dataset.equipments().forEach(e -> equipmentMap.put(e.equipmentId(), e));
            }
            if (dataset.productionOrders() != null) {
                dataset.productionOrders().forEach(o -> orderMap.put(o.orderId(), o));
            }
            if (dataset.linkInstances() != null) {
                this.linkInstances = new ArrayList<>(dataset.linkInstances());
            }
            if (dataset.ruleEvaluations() != null) {
                dataset.ruleEvaluations().forEach(ev ->
                        evaluationStore.put(evaluationKey(ev.subjectObjectType(), ev.subjectCanonicalId(), ev.ruleId()), ev)
                );
            }
        }
    }

    /**
     * 第四步：评估 EquipmentOutageImpact 规则，更新派生结论，并保留完整事实与规则评估依据
     */
    public List<RuleEvaluationFact> evaluateOutageImpactRules() {
        String evaluatedAt = Instant.now().toString();
        List<RuleEvaluationFact> evaluations = new ArrayList<>();

        for (ProductionOrderFact order : orderMap.values()) {
            EquipmentFact linkedEquipment = resolveLinkedEquipment(order);

            boolean equipmentDown = linkedEquipment != null && "故障停机".equals(linkedEquipment.status());
            boolean orderNotCompleted = !"已完成".equals(order.status());
            boolean impacting = equipmentDown && orderNotCompleted;

            // 回写订单派生结论（DERIVED）
            ProductionOrderFact updatedOrder = new ProductionOrderFact(
                    order.domain(),
                    order.orderId(),
                    order.productId(),
                    order.plannedStartTime(),
                    order.status(),
                    impacting,
                    linkedEquipment != null ? linkedEquipment.equipmentId() : order.equipmentId(),
                    order.lineId(),
                    order.provenance()
            );
            orderMap.put(order.orderId(), updatedOrder);

            // 收集支撑事实（supportingFacts）
            List<SupportingFactItem> supportingFacts = new ArrayList<>();
            if (linkedEquipment != null) {
                supportingFacts.add(new SupportingFactItem(
                        "Equipment",
                        linkedEquipment.equipmentId(),
                        "status",
                        linkedEquipment.status(),
                        linkedEquipment.provenance() != null ? linkedEquipment.provenance().sourceSystem() : "MES_REALTIME"
                ));
            }
            supportingFacts.add(new SupportingFactItem(
                    "ProductionOrder",
                    updatedOrder.orderId(),
                    "status",
                    updatedOrder.status(),
                    updatedOrder.provenance() != null ? updatedOrder.provenance().sourceSystem() : "ERP"
            ));

            RuleEvaluationFact evalFact = new RuleEvaluationFact(
                    DOMAIN,
                    RULE_ID,
                    ruleVersion,
                    "ProductionOrder",
                    updatedOrder.orderId(),
                    "isProductionImpacting",
                    impacting,
                    supportingFacts,
                    evaluatedAt
            );

            evaluationStore.put(evaluationKey("ProductionOrder", updatedOrder.orderId(), RULE_ID), evalFact);
            evaluations.add(evalFact);
        }

        return evaluations.stream()
                .sorted(Comparator.comparing(RuleEvaluationFact::subjectCanonicalId))
                .toList();
    }

    /**
     * 第三步：基于逻辑查询请求检索事实数据，并附带关联对象与规则评估依据
     */
    public List<EnrichedOrderResult> executeLogicalQuery(LogicalQuery query) {
        if (!"ProductionOrder".equals(query.objectType())) {
            throw new IllegalArgumentException("当前查询执行器仅支持 objectType=ProductionOrder，实际为: " + query.objectType());
        }

        // 先确保规则评估与事实依据已生成/刷新
        evaluateOutageImpactRules();

        List<LogicalQuery.FilterCondition> andConditions =
                (query.filter() != null && query.filter().and() != null) ? query.filter().and() : List.of();
        List<LogicalQuery.FilterCondition> orConditions =
                (query.filter() != null && query.filter().or() != null) ? query.filter().or() : List.of();

        Set<String> includes = query.include() != null ? new HashSet<>(query.include()) : Set.of();

        return orderMap.values().stream()
                .filter(order -> matchesFilterGroups(order, andConditions, orConditions))
                .map(order -> enrichOrder(order, includes))
                .sorted(Comparator.comparing(res -> res.order().orderId()))
                .toList();
    }

    public Map<String, RuleEvaluationFact> getAllEvaluations() {
        return Collections.unmodifiableMap(evaluationStore);
    }

    private EnrichedOrderResult enrichOrder(ProductionOrderFact order, Set<String> includes) {
        EquipmentFact eq = includes.contains("dependsOnEquipment") ? resolveLinkedEquipment(order) : null;
        ProductionLineFact line = null;
        if (includes.contains("assignedToLine")) {
            EquipmentFact targetEq = eq != null ? eq : resolveLinkedEquipment(order);
            String lineId = targetEq != null && targetEq.lineId() != null ? targetEq.lineId() : order.lineId();
            if (lineId != null) {
                line = lineMap.get(lineId);
            }
        }
        RuleEvaluationFact eval = evaluationStore.get(evaluationKey("ProductionOrder", order.orderId(), RULE_ID));
        return new EnrichedOrderResult(order, eq, line, eval);
    }

    /**
     * 优先通过 linkInstances 中有效且已核验的 dependsOnEquipment 关联设备，回退到订单上的 equipmentId
     */
    private EquipmentFact resolveLinkedEquipment(ProductionOrderFact order) {
        Optional<String> linkedEqId = linkInstances.stream()
                .filter(link -> "dependsOnEquipment".equals(link.linkName()))
                .filter(link -> "ProductionOrder".equals(link.fromObjectType()))
                .filter(link -> order.orderId().equals(link.fromCanonicalId()))
                .filter(link -> "Equipment".equals(link.toObjectType()))
                .filter(link -> link.isVerified() && link.effectiveTo() == null)
                .map(LinkInstanceFact::toCanonicalId)
                .findFirst();

        String eqId = linkedEqId.orElse(order.equipmentId());
        return eqId != null ? equipmentMap.get(eqId) : null;
    }

    private boolean matchesFilterGroups(
            ProductionOrderFact order,
            List<LogicalQuery.FilterCondition> andConditions,
            List<LogicalQuery.FilterCondition> orConditions
    ) {
        boolean andMatch = andConditions.stream().allMatch(cond -> matchesCondition(order, cond));
        if (!andMatch) {
            return false;
        }
        if (orConditions.isEmpty()) {
            return true;
        }
        return orConditions.stream().anyMatch(cond -> matchesCondition(order, cond));
    }

    private boolean matchesCondition(ProductionOrderFact order, LogicalQuery.FilterCondition cond) {
        Object actualValue = extractPropertyValue(order, cond.link(), cond.property());
        return applyOperator(actualValue, cond.operator(), cond.value());
    }

    private Object extractPropertyValue(ProductionOrderFact order, String link, String property) {
        if (link == null || link.isBlank()) {
            return switch (property) {
                case "orderId" -> order.orderId();
                case "productId" -> order.productId();
                case "plannedStartTime" -> order.plannedStartTime();
                case "status" -> order.status();
                case "isProductionImpacting" -> order.isProductionImpacting();
                case "equipmentId" -> order.equipmentId();
                case "lineId" -> order.lineId();
                default -> throw new IllegalArgumentException("不支持的 ProductionOrder 属性: " + property);
            };
        }

        if ("dependsOnEquipment".equals(link)) {
            EquipmentFact eq = resolveLinkedEquipment(order);
            if (eq == null) return null;
            return switch (property) {
                case "equipmentId" -> eq.equipmentId();
                case "name" -> eq.name();
                case "status" -> eq.status();
                case "location" -> eq.location();
                case "lineId" -> eq.lineId();
                case "requiredCertification" -> eq.requiredCertification();
                default -> throw new IllegalArgumentException("不支持的 Equipment 属性: " + property);
            };
        }

        throw new IllegalArgumentException("暂不支持的关联查询 link: " + link);
    }

    private boolean applyOperator(Object actual, String operator, Object expected) {
        return switch (operator) {
            case "eq" -> Objects.equals(actual, expected);
            case "neq" -> !Objects.equals(actual, expected);
            case "in" -> {
                if (expected instanceof Collection<?> col) {
                    yield col.contains(actual);
                }
                yield false;
            }
            default -> throw new IllegalArgumentException("不支持的操作符: " + operator);
        };
    }

    private String evaluationKey(String objectType, String canonicalId, String ruleId) {
        return objectType + ":" + canonicalId + ":" + ruleId;
    }
}
