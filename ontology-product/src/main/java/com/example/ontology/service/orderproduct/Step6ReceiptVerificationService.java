package com.example.ontology.service.orderproduct;
import com.example.ontology.model.ResultModel.*;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.annotation.PostConstruct;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.io.InputStream;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 接收第五步的 ActionExecutionReceipt，映射 MaintenanceWorkOrder 与三条 Link（targetsEquipment、
 * relatesToOrder、assignedEngineer），并核验设备与订单的真实当前状态
 */
@Service
public class Step6ReceiptVerificationService {

    private final ObjectMapper objectMapper;
    private final Map<String, String> equipmentStatusMap = new ConcurrentHashMap<>();
    private final Map<String, String> orderStatusMap = new ConcurrentHashMap<>();
    private final Map<String, MappedWorkOrder> workOrderStore = new ConcurrentHashMap<>();

    public Step6ReceiptVerificationService(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    @PostConstruct
    public void loadInitialFacts() throws IOException {
        try (InputStream in = new ClassPathResource("ontology/facts-manufacturing.json").getInputStream()) {
            JsonNode root = objectMapper.readTree(in);
            if (root.has("equipments") && root.get("equipments").isArray()) {
                for (JsonNode eq : root.get("equipments")) {
                    equipmentStatusMap.put(eq.path("equipmentId").asText(), eq.path("status").asText());
                }
            }
            if (root.has("productionOrders") && root.get("productionOrders").isArray()) {
                for (JsonNode ord : root.get("productionOrders")) {
                    orderStatusMap.put(ord.path("orderId").asText(), ord.path("status").asText());
                }
            }
            if (root.has("workOrders") && root.get("workOrders").isArray()) {
                for (JsonNode wo : root.get("workOrders")) {
                    MappedWorkOrder mapped = new MappedWorkOrder(
                            wo.path("workOrderId").asText(),
                            wo.path("reason").asText(),
                            wo.path("status").asText(),
                            wo.path("equipmentId").asText(null),
                            wo.path("orderId").asText(null),
                            wo.path("engineerId").asText(null),
                            wo.path("idempotencyKey").asText(null),
                            wo.path("provenance").path("sourceSystem").asText("MAINTENANCE_SYS")
                    );
                    workOrderStore.put(mapped.workOrderId(), mapped);
                }
            }
        }
    }

    /**
     * 第六步：读取第五步回执 -> 映射 MaintenanceWorkOrder 与 Link -> 核验设备与订单真实状态
     */
    public Step6VerificationReport verifyReceipt(ActionExecutionReceipt receipt) {
        String eqId = strParam(receipt, "equipmentId");
        String orderId = strParam(receipt, "productionOrderId");
        String assigneeId = strParam(receipt, "assigneeId");
        String reason = strParam(receipt, "reason");

        String eqStatus = eqId != null ? equipmentStatusMap.getOrDefault(eqId, "UNKNOWN") : "UNKNOWN";
        String ordStatus = orderId != null ? orderStatusMap.getOrDefault(orderId, "UNKNOWN") : "UNKNOWN";

        // 明确区分：工单创建/派单 != 设备故障已排除 != 生产订单已恢复
        boolean faultCleared = "运行中".equals(eqStatus);
        boolean productionResumed = "已完成".equals(ordStatus) && "运行中".equals(eqStatus);

        TargetSystemStateSnapshot stateSnapshot = new TargetSystemStateSnapshot(
                eqId, eqStatus, orderId, ordStatus, faultCleared, productionResumed
        );

        String execStatus = receipt.executionStatus();
        if ("SUCCEEDED".equals(execStatus) || "IDEMPOTENT_REPLAYED".equals(execStatus)) {
            String woId = receipt.createdObject() != null ? receipt.createdObject().canonicalId() : null;
            MappedWorkOrder mappedWo = workOrderStore.computeIfAbsent(woId, id -> new MappedWorkOrder(
                    id,
                    reason != null ? reason : "EquipmentFailure",
                    "已派单",
                    eqId,
                    orderId,
                    assigneeId,
                    receipt.idempotencyKey(),
                    "MAINTENANCE_SYS"
            ));

            List<CreatedLinkSummary> links = new ArrayList<>();
            if (eqId != null && woId != null) {
                links.add(new CreatedLinkSummary("targetsEquipment", "MaintenanceWorkOrder", woId, "Equipment", eqId, true));
            }
            if (orderId != null && woId != null) {
                links.add(new CreatedLinkSummary("relatesToOrder", "MaintenanceWorkOrder", woId, "ProductionOrder", orderId, true));
            }
            if (assigneeId != null && woId != null) {
                links.add(new CreatedLinkSummary("assignedEngineer", "MaintenanceWorkOrder", woId, "MaintenanceEngineer", assigneeId, true));
            }

            String outcome = "IDEMPOTENT_REPLAYED".equals(execStatus) ? "IDEMPOTENT_REPLAYED" : "CREATED";
            String summary = String.format(
                    "%s工单 %s（关联设备 %s、订单 %s、负责人 %s）。当前权威状态：设备 %s 状态为【%s】（故障%s），订单 %s 状态为【%s】（生产%s）。",
                    "IDEMPOTENT_REPLAYED".equals(execStatus) ? "已存在/幂等复用" : "已创建",
                    woId, eqId, orderId, assigneeId,
                    eqId, eqStatus, faultCleared ? "已排除" : "尚未排除",
                    orderId, ordStatus, productionResumed ? "已恢复" : "尚未恢复"
            );

            return new Step6VerificationReport(
                    receipt.idempotencyKey(),
                    outcome,
                    execStatus,
                    receipt.approvalStatus(),
                    mappedWo,
                    links,
                    stateSnapshot,
                    summary
            );
        }

        if ("PENDING_APPROVAL".equals(execStatus)) {
            String summary = String.format(
                    "工单尚未创建（状态：待审批），需班组长确认后执行。当前设备 %s 状态为【%s】，订单 %s 状态为【%s】。",
                    eqId, eqStatus, orderId, ordStatus
            );
            return new Step6VerificationReport(
                    receipt.idempotencyKey(),
                    "PENDING_APPROVAL",
                    execStatus,
                    receipt.approvalStatus(),
                    null,
                    List.of(),
                    stateSnapshot,
                    summary
            );
        }

        String summary = String.format(
                "工单未创建（状态：%s，原因：%s）。当前设备 %s 状态为【%s】，订单 %s 状态为【%s】。",
                execStatus,
                receipt.detailMessage(),
                eqId,
                eqStatus,
                orderId,
                ordStatus
        );
        return new Step6VerificationReport(
                receipt.idempotencyKey(),
                "NOT_CREATED",
                execStatus,
                receipt.approvalStatus(),
                null,
                List.of(),
                stateSnapshot,
                summary
        );
    }

    private String strParam(ActionExecutionReceipt receipt, String key) {
        if (receipt.requestParameters() == null) return null;
        Object val = receipt.requestParameters().get(key);
        return val != null ? String.valueOf(val) : null;
    }
}
