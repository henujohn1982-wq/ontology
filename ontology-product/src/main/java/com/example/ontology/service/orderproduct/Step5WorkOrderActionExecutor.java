package com.example.ontology.service.orderproduct;

import com.example.ontology.model.RequestModel.*;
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
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 负责重新核验前置条件与审批状态、按 idempotencyKey 防重放，并生成传递给第六步的 ActionExecutionReceipt
 */
@Service
public class Step5WorkOrderActionExecutor {

    private static final String DOMAIN = "ManufacturingMaintenance";
    private static final String ACTION_NAME = "CreateMaintenanceWorkOrder";

    private final ObjectMapper objectMapper;
    private final WorkOrderPrecheckService precheckService;

    private final Map<String, ActionExecutionReceipt> receiptByIdempotencyKey = new ConcurrentHashMap<>();
    private final Map<String, String> existingWorkOrderByOrderAndEq = new ConcurrentHashMap<>();
    private final AtomicInteger seqCounter = new AtomicInteger(1002);

    public Step5WorkOrderActionExecutor(ObjectMapper objectMapper, WorkOrderPrecheckService precheckService) {
        this.objectMapper = objectMapper;
        this.precheckService = precheckService;
    }

    @PostConstruct
    public void initFromFacts() throws IOException {
        try (InputStream in = new ClassPathResource("ontology/facts-manufacturing.json").getInputStream()) {
            JsonNode root = objectMapper.readTree(in);
            if (root.has("actionReceipts") && root.get("actionReceipts").isArray()) {
                for (JsonNode node : root.get("actionReceipts")) {
                    ActionExecutionReceipt rec = objectMapper.convertValue(node, ActionExecutionReceipt.class);
                    if (rec.idempotencyKey() != null) {
                        receiptByIdempotencyKey.put(rec.idempotencyKey(), rec);
                    }
                    if (rec.createdObject() != null && rec.requestParameters() != null) {
                        Object orderId = rec.requestParameters().get("productionOrderId");
                        Object eqId = rec.requestParameters().get("equipmentId");
                        if (orderId != null && eqId != null) {
                            existingWorkOrderByOrderAndEq.put(orderId + ":" + eqId, rec.createdObject().canonicalId());
                        }
                    }
                }
            }
            if (root.has("workOrders") && root.get("workOrders").isArray()) {
                for (JsonNode wo : root.get("workOrders")) {
                    String orderId = wo.path("orderId").asText(null);
                    String eqId = wo.path("equipmentId").asText(null);
                    String woId = wo.path("workOrderId").asText(null);
                    if (orderId != null && eqId != null && woId != null) {
                        existingWorkOrderByOrderAndEq.putIfAbsent(orderId + ":" + eqId, woId);
                    }
                }
            }
        }
    }

    /**
     * 第五步：执行前重新核验 + 幂等处理 + 产出过渡到第六步的 ActionExecutionReceipt
     */
    public ActionExecutionReceipt executeWithPrecheck(CreateMaintenanceWorkOrderRequest cmd) {
        String now = Instant.now().toString();
        String idemKey = (cmd.idempotencyKey() != null && !cmd.idempotencyKey().isBlank())
                ? cmd.idempotencyKey()
                : "idem-mwo-" + cmd.productionOrderId() + "-" + cmd.equipmentId();

        // 1. 幂等键命中直接返回已有回执（防止超时重试产生重复工单）
        ActionExecutionReceipt cached = receiptByIdempotencyKey.get(idemKey);
        if (cached != null) {
            ActionExecutionReceipt replayed = new ActionExecutionReceipt(
                    cached.domain(),
                    cached.actionName(),
                    cached.idempotencyKey(),
                    cached.actorUserId(),
                    cached.requestParameters(),
                    cached.precheckPassed(),
                    cached.approvalStatus(),
                    "IDEMPOTENT_REPLAYED",
                    cached.createdObject(),
                    "命中幂等键，复用已有执行回执",
                    now
            );
            return replayed;
        }

        Map<String, Object> reqParams = new LinkedHashMap<>();
        reqParams.put("equipmentId", cmd.equipmentId());
        reqParams.put("productionOrderId", cmd.productionOrderId());
        reqParams.put("assigneeId", cmd.assigneeId());
        reqParams.put("reason", cmd.reason());
        reqParams.put("idempotencyKey", idemKey);

        // 2. 执行前重新核验关系、权限、设备最新状态与工程师资质
        CreateMaintenanceWorkOrderRequest precheckReq = new CreateMaintenanceWorkOrderRequest(
                cmd.equipmentId(),
                cmd.productionOrderId(),
                cmd.assigneeId(),
                cmd.reason(),
                idemKey,
                cmd.actorUserId(),
                cmd.actorRole(),
                false
        );
        PrecheckResult precheck = precheckService.precheck(precheckReq);
        if (!precheck.passed()) {
            String reasonMsg = precheck.violations().stream()
                    .map(v -> v.code() + ":" + v.message())
                    .reduce((a, b) -> a + "; " + b)
                    .orElse("前置核验未通过");
            ActionExecutionReceipt rejected = new ActionExecutionReceipt(
                    DOMAIN, ACTION_NAME, idemKey, cmd.actorUserId(), reqParams,
                    false, "NOT_REQUIRED", "REJECTED_BY_PRECHECK", null, reasonMsg, now
            );
            receiptByIdempotencyKey.put(idemKey, rejected);
            return rejected;
        }

        // 3. 审批状态判断（CreateMaintenanceWorkOrder 声明 requiresApproval=true, approvalRole=SHIFT_LEADER）
        if (precheck.requiresApproval() && !cmd.approvalGranted()) {
            ActionExecutionReceipt pendingApproval = new ActionExecutionReceipt(
                    DOMAIN, ACTION_NAME, idemKey, cmd.actorUserId(), reqParams,
                    true, "PENDING", "PENDING_APPROVAL", null,
                    "需审批角色 [" + precheck.approvalRole() + "] 确认后方可创建工单", now
            );
            receiptByIdempotencyKey.put(idemKey, pendingApproval);
            return pendingApproval;
        }

        // 4. 模拟调用维修管理系统领域接口（若同订单同设备已有有效工单则复用）
        String pairKey = cmd.productionOrderId() + ":" + cmd.equipmentId();
        String existingWoId = existingWorkOrderByOrderAndEq.get(pairKey);
        String workOrderId = (existingWoId != null)
                ? existingWoId
                : "MWO-" + seqCounter.getAndIncrement();
        existingWorkOrderByOrderAndEq.putIfAbsent(pairKey, workOrderId);

        String execStatus = (existingWoId != null) ? "IDEMPOTENT_REPLAYED" : "SUCCEEDED";
        ActionExecutionReceipt succeeded = new ActionExecutionReceipt(
                DOMAIN,
                ACTION_NAME,
                idemKey,
                cmd.actorUserId(),
                reqParams,
                true,
                precheck.requiresApproval() ? "APPROVED" : "NOT_REQUIRED",
                execStatus,
                new CreatedObjectRef("MaintenanceWorkOrder", workOrderId),
                "维修管理系统已登记工单 " + workOrderId,
                now
        );
        receiptByIdempotencyKey.put(idemKey, succeeded);
        return succeeded;
    }
}