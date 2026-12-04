package com.item.platform.ontology.request;

import com.item.platform.model.RuleEvaluationResult;
import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * Action执行请求对象
 * @param evaluationOutcome
 * @param assigneeId
 * @param reason
 * @param idempotencyKey
 * @param actorUserId
 * @param actorRole
 * @param approvalGranted
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record ActionExecuteRequest(
        RuleEvaluationResult evaluationOutcome,// 第四步产出的评估结果与支撑依据
        String assigneeId,                      // 指派维修工程师 ID，如 M007
        String reason,                          // 可选，默认 EquipmentFailure
        String idempotencyKey,                  // 幂等键
        String actorUserId,                     // 操作人 ID
        String actorRole,                       // 操作人角色，如 PRODUCTION_SUPERVISOR
        boolean approvalGranted                 // 是否已完成审批（SHIFT_LEADER）
){}

