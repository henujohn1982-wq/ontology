package com.item.platform.ontology.service;

import com.item.platform.model.GenericRuleEvaluationOutcome;
import com.item.platform.model.LogicalQueryFactResult;
import com.item.platform.model.LogicalQueryFactResult.*;
import com.item.platform.model.OntologySchema;
import com.item.platform.model.ActionReceipt.ActionExecutionReceipt;
import com.item.platform.model.OntologySchema.ActionSchema;
import com.item.platform.ontology.request.ActionExecuteRequest;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 本体Action服务类
 */
@Service
public class OntologyActionExecutionService extends Baseservice {
    private static final String DEFAULT_REASON = "EquipmentFailure";
    private final AtomicInteger workOrderSeq = new AtomicInteger(1002);

    @Autowired
    private OntologyFactService ontologyFactService;
    @Autowired
    private BusinessSystemService _3rdBusinessSystemService;
    @Autowired
    private ActionPrecheckService actionPrecheckService;

    /**
     * 第五步主入口：消费第四步评估依据 -> 执行前重新核验 -> 幂等控制 -> 执行并产出回执
     */
    public ActionExecutionReceipt executeFromEvaluationBasis(OntologySchema ontologySchema,List<String> userRoles, ActionExecuteRequest actionRequest) {
        actionPrecheckService.recheckBeforeExecution(ontologySchema,userRoles,actionRequest);


        String now = Instant.now().toString();
        String actionName = actionRequest.actionName();
        GenericRuleEvaluationOutcome ruleEvaluationOutcome = getPrimaryOutcome(actionRequest);
        String assigneeId = getStringParameter(actionRequest.parameters(), "assigneeId");
        String reason = getStringParameter(actionRequest.parameters(), "reason");
        reason = (reason != null && !reason.isBlank()) ? reason : DEFAULT_REASON;

        String idemKey = (actionRequest.idempotencyKey() != null && !actionRequest.idempotencyKey().isBlank())
                ? actionRequest.idempotencyKey()
                : "idem-mwo-" + UUID.randomUUID();

        ProvenanceMeta provenance = new ProvenanceMeta(
                "OntologyRuntimeApp",ruleEvaluationOutcome.evaluationId(),now,"FRESH");

//        Map<String, Object> reqParams = new LinkedHashMap<>();
//        reqParams.put("evaluationId", ruleEvaluationOutcome != null ? ruleEvaluationOutcome.evaluationId() : null);
//        reqParams.put("ruleId", ruleEvaluationOutcome != null ? ruleEvaluationOutcome.ruleId() : null);
//        reqParams.put("assigneeId", assigneeId);
//        reqParams.put("reason", reason);
//        reqParams.put("idempotencyKey", idemKey);



        // 3. 核验 Action 契约与操作人角色权限
        ActionSchema actionSchema = actionPrecheckService.getActionSchema(ontologySchema,actionRequest.actionName());
        if (!hasRoleAccess(actionSchema.allowedRoles(), actionRequest.actorRole())) {
            return rejectAndSave(actionName,
                    idemKey, actionRequest.actorUserId(), provenance,
                    "角色 [" + actionRequest.actorRole() + "] 无权执行 Action [" + actionRequest.actionName() + "]", now
            );
        }


        // 5. 审批状态检查（CreateMaintenanceWorkOrder 声明 requiresApproval = true）
        if (actionSchema.requiresApproval() && !Boolean.TRUE.equals(actionRequest.approvalGranted())) {
            ActionExecutionReceipt pending = new ActionExecutionReceipt(
                    actionName,
                    idemKey,
                    actionRequest.actorUserId(),
                    provenance,
                    true,
                    "PENDING",
                    "PENDING_APPROVAL",
                    null,
                    "前置核验通过，需审批角色 [" + actionSchema.approvalRole() + "] 确认后执行",
                    now
            );
            ontologyFactService.saveReceipt(pending);
            return pending;
        }
        //TODO 需要调用垂直业务系统的接口创建维修工单返回Action回执
        // 6. 执行创建维修工单并留存回执（交给第六步继续读取回执与复查目标状态）
        ActionExecutionReceipt succeededReceipt = _3rdBusinessSystemService.mockCreateMaintenanceWorkOrder(actionRequest);
        ontologyFactService.saveReceipt(succeededReceipt);
        return succeededReceipt;
    }

    private ActionExecutionReceipt rejectAndSave(
            String actionName,
            String idemKey,
            String actorUserId,
            ProvenanceMeta provenance,
            String message,
            String now
    ) {
        ActionExecutionReceipt rejected = new ActionExecutionReceipt(
                actionName,
                idemKey,
                actorUserId,
                provenance,
                false,
                "NOT_REQUIRED",
                "REJECTED_BY_PRECHECK",
                null,
                message,
                now
        );
        ontologyFactService.saveReceipt(rejected);
        return rejected;
    }


    private GenericRuleEvaluationOutcome getPrimaryOutcome(ActionExecuteRequest actionRequest) {
        List<GenericRuleEvaluationOutcome> outcomes = actionRequest.evaluationOutcomes();
        return (outcomes == null || outcomes.isEmpty()) ? null : outcomes.getFirst();
    }

    private String getStringParameter(Map<String, Object> parameters, String key) {
        if (parameters == null) {
            return null;
        }
        Object value = parameters.get(key);
        if (value == null) {
            return null;
        }
        String text = String.valueOf(value);
        return text.isBlank() ? null : text;
    }
}
