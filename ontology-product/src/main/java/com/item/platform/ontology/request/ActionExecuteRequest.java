package com.item.platform.ontology.request;

import com.item.platform.model.RuleEvaluationResult;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.item.platform.request.UserRequest;

import java.util.List;
import java.util.Map;

/**
 * Action执行请求对象
 * @param actionName
 * @param idempotencyKey Action唯一主键
 * @param principal 操作人信息
 * @param approvalGranted 是否批准已授予
 * @param parameters 业务操作参数
 * @param evaluationResults 评估结果
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record ActionExecuteRequest(
        String actionName,
        String idempotencyKey,
        UserRequest.Principal principal,
        Boolean approvalGranted,
        Map<String, Object> parameters,
        List<RuleEvaluationResult> evaluationResults // 第四步返回的评估结果列表
){
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record PrecheckCheckDetail(
            String code,
            String category,   // ROLE | PARAMETER | BASIS | LINK | PRECONDITION | APPROVAL | IDEMPOTENCY
            boolean passed,
            boolean blocking,
            String message
    ) {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record ActionPrecheckReport(
            String precheckId,
            String domain,
            String actionName,
            String idempotencyKey,
            String sourceEvaluationId,
            boolean readyToExecute,
            String decision,         // READY | PENDING_APPROVAL | REJECTED | IDEMPOTENT_ALREADY_EXECUTED
            String approvalStatus,   // NOT_REQUIRED | PENDING | APPROVED
            Map<String, Object> resolvedParameters,
            List<PrecheckCheckDetail> checks,
            List<String> blockingReasons,
            List<String> warnings,
            String checkedAt
    ) {}
}

