package com.item.platform.model;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.item.platform.model.LogicalQueryFactResult.ProvenanceMeta;

import java.util.List;

public class ActionReceiptModel {
    /**
     * 执行回执
     * @param actionName
     * @param idempotencyKey action幂等主键
     * @param actorUserId 操作人信息
     * @param provenance  来源信息
     * @param precheckPassed
     * @param approvalStatus
     * @param executionStatus
     * @param businessObject 业务系统执行结果对象
     * @param detailMessage  详情
     * @param recordedAt 操作时间
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record ActionExecutionReceipt(
            String actionName,
            String idempotencyKey,
            String actorUserId,
//            Map<String, Object> requestParameters,
            ProvenanceMeta provenance,
            boolean precheckPassed,
            String approvalStatus,     // NOT_REQUIRED, PENDING, APPROVED, REJECTED
            String executionStatus,    // SUCCEEDED, IDEMPOTENT_REPLAYED, PENDING_APPROVAL, REJECTED_BY_PRECHECK, FAILED
            BusinessObjectRef businessObject,
            String detailMessage,
            String recordedAt
    ) {}
    /**
     * 回执中业务对象
     */
    public record BusinessObjectRef(
            String objectType,
            String canonicalId
    ) {}

    /**
     * 回执验证结果
     * @param verificationId
     * @param idempotencyKey
     * @param actionName
     * @param receiptStatus
     * @param receiptAuthenticAndSucceeded
     * @param targetVerified
     * @param overallOutcome
     * @param targetAppReceipt 业务系统回执信息
     * @param targetChecks
     * @param findings
     * @param verifiedAt
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record ActionReceiptVerificationResult(
            String verificationId,
            String idempotencyKey,
            String actionName,
            String receiptStatus,
            boolean receiptAuthenticAndSucceeded,
            boolean targetVerified,
            String overallOutcome, // VERIFIED_CLOSED_LOOP | NEEDS_FOLLOW_UP | VERIFICATION_FAILED
            ActionExecutionReceipt targetAppReceipt,
            List<TargetObjectCheckItem> targetChecks,
            List<String> findings,
            String verifiedAt
    ) {}

    /**
     * 目标对象验证结果
     * @param objectType
     * @param canonicalId
     * @param exists
     * @param currentStatus
     * @param sourceSystem
     * @param observedAt
     * @param freshnessStatus
     * @param detail
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record TargetObjectCheckItem(
            String objectType,
            String canonicalId,
            boolean exists,
            String currentStatus,
            String sourceSystem,
            String observedAt,
            String freshnessStatus,
            String detail
    ) {}
}
