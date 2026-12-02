package com.example.ontology.service.orderproduct;

import com.example.ontology.model.FactModel.*;
import com.example.ontology.model.OntologySchema.*;
import com.example.ontology.model.OntologySchema;
import com.example.ontology.model.RequestModel.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.annotation.PostConstruct;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.io.InputStream;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

@Service
public class WorkOrderPrecheckService {

    private final ObjectMapper objectMapper;
    private OntologySchema ontology;
    private ActionSchema createWorkOrderAction;
    private final Map<String, EquipmentFact> equipmentMap = new ConcurrentHashMap<>();
    private final Map<String, ProductionOrderFact> orderMap = new ConcurrentHashMap<>();
    private final Map<String, MaintenanceEngineerFact> engineerMap = new ConcurrentHashMap<>();
    private List<LinkInstanceFact> linkInstances = new ArrayList<>();

    public WorkOrderPrecheckService(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    /** 加载工单预检所需的本体定义和事实数据。 */
    @PostConstruct
    public void init() throws IOException {
        try (InputStream ontoIn = new ClassPathResource("ontology/ontology-manufacturing.json").getInputStream();
             InputStream factsIn = new ClassPathResource("ontology/facts-manufacturing.json").getInputStream()) {

            this.ontology = objectMapper.readValue(ontoIn, OntologySchema.class);
            this.createWorkOrderAction = this.ontology.actions().stream()
                    .filter(a -> "CreateMaintenanceWorkOrder".equals(a.name()))
                    .findFirst()
                    .orElseThrow(() -> new IllegalStateException("未找到 CreateMaintenanceWorkOrder Action 定义"));

            var rootNode = objectMapper.readTree(factsIn);
            FactsDataset facts = objectMapper.treeToValue(rootNode, FactsDataset.class);
            if (facts.equipments() != null) {
                facts.equipments().forEach(e -> equipmentMap.put(e.equipmentId(), e));
            }
            if (facts.productionOrders() != null) {
                facts.productionOrders().forEach(o -> orderMap.put(o.orderId(), o));
            }
            if (facts.linkInstances() != null) {
                this.linkInstances = new ArrayList<>(facts.linkInstances());
            }

            if (rootNode.has("engineers") && rootNode.get("engineers").isArray()) {
                for (var engNode : rootNode.get("engineers")) {
                    MaintenanceEngineerFact eng = objectMapper.treeToValue(engNode, MaintenanceEngineerFact.class);
                    engineerMap.put(eng.engineerId(), eng);
                }
            }
        }
    }

    /**
     * 按 CreateMaintenanceWorkOrder 前置条件校验：
     * 1. 操作人角色权限
     * 2. ProductionOrder 与 Equipment 是否通过已核验且有效的 dependsOnEquipment 关联
     * 3. Equipment.status 是否为 "故障停机"
     * 4. MaintenanceEngineer 是否存在、在岗（active=true）且具备 requiredCertification
     */
    public PrecheckResult precheck(CreateMaintenanceWorkOrderRequest req) {
        List<PrecheckViolation> violations = new ArrayList<>();

        // 0. 基础参数非空校验
        if (req == null) {
            return fail(null, null, null, List.of(new PrecheckViolation("INVALID_REQUEST", "请求体不能为空")));
        }

        // 1. 角色权限校验
        List<String> allowedRoles = createWorkOrderAction.allowedRoles();
        if (allowedRoles != null && !allowedRoles.isEmpty() && !allowedRoles.contains("*")) {
            if (req.actorRole() == null || !allowedRoles.contains(req.actorRole())) {
                violations.add(new PrecheckViolation(
                        "ROLE_FORBIDDEN",
                        "当前角色 [" + req.actorRole() + "] 无权执行 CreateMaintenanceWorkOrder，允许角色: " + allowedRoles
                ));
            }
        }

        // 2. 校验生产订单与设备存在性及 dependsOnEquipment 关系
        ProductionOrderFact order = orderMap.get(req.productionOrderId());
        if (order == null) {
            violations.add(new PrecheckViolation(
                    "ORDER_NOT_FOUND",
                    "生产订单不存在: " + req.productionOrderId()
            ));
        }

        EquipmentFact equipment = equipmentMap.get(req.equipmentId());
        if (equipment == null) {
            violations.add(new PrecheckViolation(
                    "EQUIPMENT_NOT_FOUND",
                    "目标设备不存在: " + req.equipmentId()
            ));
        }

        if (order != null && equipment != null) {
            boolean linked = hasActiveVerifiedLink(
                    "dependsOnEquipment",
                    "ProductionOrder",
                    order.orderId(),
                    "Equipment",
                    equipment.equipmentId()
            );
            if (!linked) {
                violations.add(new PrecheckViolation(
                        "MISSING_DEPENDS_ON_EQUIPMENT_LINK",
                        "生产订单 [" + order.orderId() + "] 未通过有效且已核验的 dependsOnEquipment 关联设备 [" + equipment.equipmentId() + "]"
                ));
            }
        }

        // 3. 校验 Equipment.status 当前必须为 "故障停机"
        if (equipment != null && !"故障停机".equals(equipment.status())) {
            violations.add(new PrecheckViolation(
                    "EQUIPMENT_NOT_DOWN",
                    "设备 [" + equipment.equipmentId() + "] 当前状态为 [" + equipment.status() + "]，不满足故障停机前置条件"
            ));
        }

        // 4. 校验工程师存在性、在岗状态与维修资质
        MaintenanceEngineerFact engineer = engineerMap.get(req.assigneeId());
        if (engineer == null) {
            violations.add(new PrecheckViolation(
                    "ENGINEER_NOT_FOUND",
                    "指派维修人员不存在: " + req.assigneeId()
            ));
        } else {
            if (!engineer.active()) {
                violations.add(new PrecheckViolation(
                        "ENGINEER_INACTIVE",
                        "维修人员 [" + engineer.engineerId() + " - " + engineer.name() + "] 当前不在岗（active=false）"
                ));
            }

            String requiredCert = equipment != null ? equipment.requiredCertification() : null;
            if (requiredCert != null && !requiredCert.isBlank()) {
                List<String> certs = engineer.certifications() != null ? engineer.certifications() : List.of();
                if (!certs.contains(requiredCert)) {
                    violations.add(new PrecheckViolation(
                            "ENGINEER_MISSING_CERTIFICATION",
                            "维修人员 [" + engineer.engineerId() + " - " + engineer.name() + "] 缺少设备 ["
                                    + equipment.equipmentId() + "] 所需资质 [" + requiredCert + "]"
                    ));
                }
            }
        }

        boolean passed = violations.isEmpty();
        return new PrecheckResult(
                passed,
                createWorkOrderAction.requiresApproval(),
                createWorkOrderAction.approvalRole(),
                req.equipmentId(),
                req.productionOrderId(),
                req.assigneeId(),
                violations
        );
    }

    private boolean hasActiveVerifiedLink(
            String linkName,
            String fromType,
            String fromId,
            String toType,
            String toId
    ) {
        return linkInstances.stream().anyMatch(link ->
                linkName.equals(link.linkName())
                        && fromType.equals(link.fromObjectType())
                        && fromId.equals(link.fromCanonicalId())
                        && toType.equals(link.toObjectType())
                        && toId.equals(link.toCanonicalId())
                        && link.isVerified()
                        && link.effectiveTo() == null
        );
    }

    private PrecheckResult fail(
            String eqId,
            String orderId,
            String assigneeId,
            List<PrecheckViolation> violations
    ) {
        return new PrecheckResult(
                false,
                createWorkOrderAction.requiresApproval(),
                createWorkOrderAction.approvalRole(),
                eqId,
                orderId,
                assigneeId,
                violations
        );
    }
}
