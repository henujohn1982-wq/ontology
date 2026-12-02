package com.example.ontology.model;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.example.ontology.model.FactModel.*;
import java.util.List;
import java.util.Map;

public class ResultModel {

    /**
     * 第四步输出结构：严格区分【事实】与【结论】，并附带评估依据与候选负责人
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record OrderImpactEvaluationResult(
            ProductionOrderFact updatedOrder,
            EquipmentFact linkedEquipment,
            ProductionLineFact linkedLine,
            RuleEvaluationFact evaluation,
            List<FactModel.CandidateEngineer> qualifiedCandidates
    ) {}


    public record CreatedObjectRef(
            String objectType,
            String canonicalId
    ) {}

    /**
     * 执行回执：幂等记录，用于审计、解释和防重放
     * 第五步产出、第六步消费的核心过渡载体（对齐 facts-schema.json 的 ActionReceiptFact）
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record ActionExecutionReceipt(
            String domain,
            String actionName,
            String idempotencyKey,
            String actorUserId,
            Map<String, Object> requestParameters,
            boolean precheckPassed,
            String approvalStatus,     // NOT_REQUIRED, PENDING, APPROVED, REJECTED
            String executionStatus,    // SUCCEEDED, IDEMPOTENT_REPLAYED, PENDING_APPROVAL, REJECTED_BY_PRECHECK, FAILED
            CreatedObjectRef createdObject,
            String detailMessage,
            String recordedAt
    ) {}
    public record MappedWorkOrder(
            String workOrderId,
            String reason,
            String status,
            String equipmentId,
            String orderId,
            String engineerId,
            String idempotencyKey,
            String sourceSystem
    ) {}

    public record CreatedLinkSummary(
            String linkName,
            String fromObjectType,
            String fromCanonicalId,
            String toObjectType,
            String toCanonicalId,
            boolean isVerified
    ) {}

    public record TargetSystemStateSnapshot(
            String equipmentId,
            String equipmentStatus,
            String orderId,
            String orderStatus,
            boolean faultCleared,
            boolean productionResumed
    ) {}

    /**
     * 第六步最终核验输出：明确工单状态与权威系统真实状态，防止把“派单成功”等同于“故障已排除”
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Step6VerificationReport(
            String idempotencyKey,
            String outcomeCategory, // CREATED, IDEMPOTENT_REPLAYED, PENDING_APPROVAL, NOT_CREATED
            String executionStatus,
            String approvalStatus,
            MappedWorkOrder workOrder,
            List<CreatedLinkSummary> establishedLinks,
            TargetSystemStateSnapshot targetState,
            String userSummary
    ) {}

    public record TransitionResponse(
            ActionExecutionReceipt step5Receipt,
            Step6VerificationReport step6Report
    ) {}
}
