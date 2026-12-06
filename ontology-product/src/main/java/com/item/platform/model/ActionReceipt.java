package com.item.platform.model;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.util.List;
import java.util.Map;

public class ActionReceipt {
    /**
     * 执行回执
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record ActionExecutionReceipt(
            String actionName,
            String idempotencyKey,
            String actorUserId,
//            Map<String, Object> requestParameters,
            LogicalQueryFactResult.ProvenanceMeta provenance,
            boolean precheckPassed,
            String approvalStatus,     // NOT_REQUIRED, PENDING, APPROVED, REJECTED
            String executionStatus,    // SUCCEEDED, IDEMPOTENT_REPLAYED, PENDING_APPROVAL, REJECTED_BY_PRECHECK, FAILED
            BusinessObject createdObject,
            String detailMessage,
            String recordedAt
    ) {}
    public record BusinessObject(
            String objectType,
            String canonicalId
    ) {}
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record ActionReceiptVerificationResult(
            String verificationId,
            String idempotencyKey,
            String actionName,
            String receiptStatus,
            boolean receiptAuthenticAndSucceeded,
            boolean targetVerified,
            String overallOutcome, // VERIFIED_CLOSED_LOOP | NEEDS_FOLLOW_UP | VERIFICATION_FAILED
            ActionExecutionReceipt authoritativeReceipt,
            List<TargetObjectCheckItem> targetChecks,
            List<String> findings,
            String verifiedAt
    ) {}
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
