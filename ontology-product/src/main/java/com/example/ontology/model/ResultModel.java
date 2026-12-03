package com.example.ontology.model;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.example.ontology.model.FactModel.*;
import java.util.List;
import java.util.Map;

public class ResultModel {
    /**
     * 执行回执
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
    public record CreatedObjectRef(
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
