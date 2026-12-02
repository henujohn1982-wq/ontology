package com.example.ontology.manufacturing.service;

import com.example.ontology.dto.logical.LogicalQueryFactResult;
import com.example.ontology.dto.logical.LogicalQueryFactResult.*;
import com.example.ontology.dto.logical.RuleEvaluationOutcome;
import com.example.ontology.dto.logical.RuleEvaluationOutcome.*;
import com.example.ontology.model.OntologySchema;
import com.example.ontology.model.OntologySchema.*;
import org.springframework.stereotype.Service;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.*;
/**
 * 规则评估与留存服务
 * 评估 EquipmentOutageImpact，回填派生属性 isProductionImpacting，并将依据持久化到可插拔的 ManufacturingFactDataSource：
 */
@Service
public class RuleEvaluationService {
    private static final String RULE_ID = "EquipmentOutageImpact";
    private static final String DERIVED_PROPERTY = "isProductionImpacting";



    /**
     * 第四步主入口：基于第三步组装结果执行规则评估、留存依据并返回评估结果
     */
    public List<RuleEvaluationOutcome> evaluateAndRetain(OntologySchema ontologySchema, List<LogicalQueryFactResult> assembledResults) {
        if (assembledResults == null || assembledResults.isEmpty()) {
            return List.of();
        }
        //TODO 先写死
        RuleSchema ruleSchema = ontologySchema.rules().getFirst();

        List<RuleEvaluationOutcome> outcomes = new ArrayList<>();

        for (LogicalQueryFactResult item : assembledResults) {
            AssembledBusinessObject primary = item.primaryObject();
            if (primary == null || !"ProductionOrder".equals(primary.objectType())) {
                continue;
            }

            // 找到通过 dependsOnEquipment 关联且已核验的设备对象与关系边
            MatchedEquipmentContext matchedEquipmentContext = findLinkedEquipment(item);

            Object orderStatusObj = primary.attributes().get("status");
            String orderStatus = orderStatusObj != null ? String.valueOf(orderStatusObj) : null;

            String eqStatus = matchedEquipmentContext.businessObject != null
                    ? String.valueOf(matchedEquipmentContext.businessObject().attributes().get("status"))
                    : null;

            boolean orderNotCompleted = orderStatus != null && !"已完成".equals(orderStatus);
            boolean equipmentDown = matchedEquipmentContext.link() != null
                    && matchedEquipmentContext.link().isVerified()
                    && "故障停机".equals(eqStatus);

            boolean impacting = orderNotCompleted && equipmentDown;
            String now = Instant.now().toString();
            String evalId = "EVAL-" + primary.canonicalId() + "-" + UUID.randomUUID().toString().substring(0, 8);

            // 组装支撑事实依据列表
            List<SupportingFactEvidence> evidences = new ArrayList<>();
            evidences.add(toEvidence(primary, List.of("orderId", "status", "productId", "plannedStartTime")));
            if (matchedEquipmentContext.businessObject() != null) {
                evidences.add(toEvidence(
                        matchedEquipmentContext.businessObject(),
                        List.of("equipmentId", "name", "status", "location", "requiredCertification")
                ));
            }

            // 拍平为 supportingFacts Map 便于审计存储与检索
            Map<String, Object> flatFacts = new LinkedHashMap<>();
            flatFacts.put("orderId", primary.canonicalId());
            flatFacts.put("orderStatus", orderStatus);
            flatFacts.put("orderSourceSystem", primary.provenance() != null ? primary.provenance().sourceSystem() : null);
            flatFacts.put("orderObservedAt", primary.provenance() != null ? primary.provenance().observedAt() : null);
            flatFacts.put("orderFreshnessStatus", primary.provenance() != null ? primary.provenance().freshnessStatus() : null);

            if (matchedEquipmentContext.businessObject() != null) {
                flatFacts.put("equipmentId", matchedEquipmentContext.businessObject().canonicalId());
                flatFacts.put("equipmentName", matchedEquipmentContext.businessObject().attributes().get("name"));
                flatFacts.put("equipmentStatus", eqStatus);
                flatFacts.put("requiredCertification", matchedEquipmentContext.businessObject().attributes().get("requiredCertification"));
                flatFacts.put("equipmentSourceSystem",
                        matchedEquipmentContext.businessObject().provenance() != null ? matchedEquipmentContext.businessObject().provenance().sourceSystem() : null);
                flatFacts.put("equipmentObservedAt",
                        matchedEquipmentContext.businessObject().provenance() != null ? matchedEquipmentContext.businessObject().provenance().observedAt() : null);
                flatFacts.put("equipmentFreshnessStatus",
                        matchedEquipmentContext.businessObject().provenance() != null ? matchedEquipmentContext.businessObject().provenance().freshnessStatus() : null);
            }
            if (matchedEquipmentContext.link() != null) {
                flatFacts.put("linkName", matchedEquipmentContext.link().linkName());
                flatFacts.put("linkVerified", matchedEquipmentContext.link().isVerified());
                flatFacts.put("linkSourceSystem", matchedEquipmentContext.link().sourceSystem());
            }

            // 回填派生属性到主对象副本，供下游第五步/展示使用
            Map<String, Object> updatedAttrs = new LinkedHashMap<>(primary.attributes());
            updatedAttrs.put(DERIVED_PROPERTY, impacting);
            AssembledBusinessObject enrichedOrder = new AssembledBusinessObject(
                    primary.objectType(),
                    primary.canonicalId(),
                    updatedAttrs,
                    primary.provenance()
            );

            String explanation = impacting
                    ? String.format(
                    "规则 [%s %s] 命中：关联设备 %s（%s）当前状态为【%s】（已核验关系 %s），且生产订单 %s 当前状态为【%s】（未完成），判定 %s = true。",
                    ruleSchema.ruleId(), ruleSchema.version(),
                    matchedEquipmentContext.businessObject().canonicalId(), matchedEquipmentContext.businessObject().attributes().get("name"),
                    eqStatus, matchedEquipmentContext.link().linkName(),
                    primary.canonicalId(), orderStatus, DERIVED_PROPERTY
            )
                    : String.format(
                    "规则 [%s %s] 未命中：订单 %s 状态【%s】或关联设备状态【%s】不满足停机影响条件，判定 %s = false。",
                    ruleSchema.ruleId(), ruleSchema.version(),
                    primary.canonicalId(), orderStatus, eqStatus, DERIVED_PROPERTY
            );

            RuleEvaluationOutcome outcome = new RuleEvaluationOutcome(
                    evalId,
                    ruleSchema.ruleId(),
                    ruleSchema.version(),
                    primary.objectType(),
                    primary.canonicalId(),
                    DERIVED_PROPERTY,
                    impacting,
                    impacting,
                    explanation,
                    evidences,
                    matchedEquipmentContext.link(),
                    enrichedOrder,
                    now
            );

            // 留存规则评估记录到数据源
            RuleEvaluationRecord record = outcome.toPersistenceRecord(flatFacts);
            //TODO 持久化规则评估记录
//            factDataSource.saveRuleEvaluation(record);
            outcomes.add(outcome);
        }

        return outcomes;
    }

    private MatchedEquipmentContext findLinkedEquipment(LogicalQueryFactResult item) {
        AssembledLinkRelation matchedLink = null;
        if (item.links() != null) {
            matchedLink = item.links().stream()
                    .filter(l -> "dependsOnEquipment".equals(l.linkName())
                            && item.primaryObject().objectType().equals(l.fromObjectType())
                            && item.primaryObject().canonicalId().equals(l.fromCanonicalId())
                            && "Equipment".equals(l.toObjectType())
                            && l.isVerified())
                    .findFirst()
                    .orElse(null);
        }

        AssembledBusinessObject matchedEq = null;
        if (item.relatedObjects() != null) {
            final String targetEqId = matchedLink != null ? matchedLink.toCanonicalId() : null;
            matchedEq = item.relatedObjects().stream()
                    .filter(obj -> "Equipment".equals(obj.objectType())
                            && (targetEqId == null || targetEqId.equals(obj.canonicalId())))
                    .findFirst()
                    .orElse(null);
        }

        return new MatchedEquipmentContext(matchedEq, matchedLink);
    }

    private SupportingFactEvidence toEvidence(AssembledBusinessObject obj, List<String> keys) {
        Map<String, Object> snapshot = new LinkedHashMap<>();
        for (String key : keys) {
            if (obj.attributes().containsKey(key)) {
                snapshot.put(key, obj.attributes().get(key));
            }
        }
        return new SupportingFactEvidence(
                obj.objectType(),
                obj.canonicalId(),
                snapshot,
                obj.provenance() != null ? obj.provenance().sourceSystem() : null,
                obj.provenance() != null ? obj.provenance().observedAt() : null,
                obj.provenance() != null ? obj.provenance().freshnessStatus() : null
        );
    }

    private record MatchedEquipmentContext(
            AssembledBusinessObject businessObject,
            AssembledLinkRelation link
    ) {}

}
