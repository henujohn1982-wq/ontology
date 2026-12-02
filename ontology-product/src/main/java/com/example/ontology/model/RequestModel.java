package com.example.ontology.model;

import java.util.List;

public class RequestModel {
    public static record ProvenanceInfo(
            String sourceSystem,
            String sourceRecordId,
            String observedAt,
            String freshnessStatus
    ) {}

    /**
     * 创建维修订单请求
     * @param equipmentId
     * @param productionOrderId
     * @param assigneeId
     * @param reason
     * @param idempotencyKey
     * @param actorUserId
     * @param actorRole
     */
    public static record CreateMaintenanceWorkOrderRequest(
            String equipmentId,
            String productionOrderId,
            String assigneeId,
            String reason,
            String idempotencyKey,
            String actorUserId,
            String actorRole,
            boolean approvalGranted
    ) {}

    public static record PrecheckViolation(
            String code,
            String message
    ) {}

    public static record PrecheckResult(
            boolean passed,
            boolean requiresApproval,
            String approvalRole,
            String equipmentId,
            String productionOrderId,
            String assigneeId,
            List<PrecheckViolation> violations
    ) {}
}
