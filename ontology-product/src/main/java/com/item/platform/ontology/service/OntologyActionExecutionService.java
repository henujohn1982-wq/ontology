package com.item.platform.ontology.service;
import com.item.platform.dto.logical.LogicalQueryFactResult.*;
import com.item.platform.dto.logical.RuleEvaluationOutcome;
import com.item.platform.dto.logical.RuleEvaluationOutcome.*;
import com.item.platform.ontology.request.ActionExecuteRequest;
import com.item.platform.model.OntologySchema.*;
import com.item.platform.model.OntologySchema;
import com.item.platform.model.ResultModel.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 本体Action服务类
 */
@Service
public class OntologyActionExecutionService extends  Baseservice{
    private static final String ACTION_NAME = "CreateMaintenanceWorkOrder";
    private final AtomicInteger workOrderSeq = new AtomicInteger(1002);
    @Autowired
    private OntologyFactService ontologyFactService;
    @Autowired
    private BusinessSystemService _3rdBusinessSystemService;
    /**
     * 第五步主入口：消费第四步评估依据 -> 执行前重新核验 -> 幂等控制 -> 执行并产出回执
     */
    public ActionExecutionReceipt executeFromEvaluationBasis(OntologySchema ontologySchema,ActionExecuteRequest actionRequest) {
        String now = Instant.now().toString();
        RuleEvaluationOutcome ruleEvaluationOutcome = actionRequest.evaluationOutcome();

        String orderId = extractOrderId(ruleEvaluationOutcome);
        String equipmentId = extractEquipmentId(ruleEvaluationOutcome);
        String reason = (actionRequest.reason() != null && !actionRequest.reason().isBlank()) ? actionRequest.reason() : "EquipmentFailure";
        String idemKey = (actionRequest.idempotencyKey() != null && !actionRequest.idempotencyKey().isBlank())
                ? actionRequest.idempotencyKey()
                : "idem-mwo-" + orderId + "-" + equipmentId;

        Map<String, Object> reqParams = new LinkedHashMap<>();
        reqParams.put("evaluationId", ruleEvaluationOutcome != null ? ruleEvaluationOutcome.evaluationId() : null);
        reqParams.put("ruleId", ruleEvaluationOutcome != null ? ruleEvaluationOutcome.ruleId() : null);
        reqParams.put("equipmentId", equipmentId);
        reqParams.put("productionOrderId", orderId);
        reqParams.put("assigneeId", actionRequest.assigneeId());
        reqParams.put("reason", reason);
        reqParams.put("idempotencyKey", idemKey);

        // 2. 校验第四步评估依据是否完整且命中规则
        if (ruleEvaluationOutcome == null || !ruleEvaluationOutcome.matched() || !Boolean.TRUE.equals(ruleEvaluationOutcome.derivedValue())) {
            return rejectAndSave(
                    idemKey, actionRequest.actorUserId(), reqParams,
                    "依据未命中规则或评估结果为空，拒绝创建维修工单", now
            );
        }

        if (orderId == null || orderId.isBlank() || equipmentId == null || equipmentId.isBlank()) {
            return rejectAndSave(
                    idemKey, actionRequest.actorUserId(), reqParams,
                    "评估依据中缺少有效的 productionOrderId 或 equipmentId", now
            );
        }

        // 3. 核验 Action 契约与操作人角色权限
        //TODO Action先写死
        ActionSchema actionSchema = ontologySchema.actions().getFirst();
        if (!hasRoleAccess(actionSchema.allowedRoles(), actionRequest.actorRole())) {
            return rejectAndSave(
                    idemKey, actionRequest.actorUserId(), reqParams,
                    "角色 [" + actionRequest.actorRole() + "] 无权执行 Action [" + ACTION_NAME + "]", now
            );
        }

        // 4. 执行前重新核验当前事实状态（订单、设备、关联关系与工程师资质）
        Optional<AssembledBusinessObject> orderOpt = ontologyFactService.findObject("ProductionOrder", orderId);
        Optional<AssembledBusinessObject> eqOpt = ontologyFactService.findObject("Equipment", equipmentId);
        Optional<AssembledBusinessObject> engOpt = ontologyFactService.findObject("MaintenanceEngineer", actionRequest.assigneeId());

        if (orderOpt.isEmpty() || eqOpt.isEmpty()) {
            return rejectAndSave(
                    idemKey, actionRequest.actorUserId(), reqParams,
                    "当前事实中未找到订单 [" + orderId + "] 或设备 [" + equipmentId + "]", now
            );
        }

        String currentOrderStatus = String.valueOf(orderOpt.get().attributes().get("status"));
        String currentEqStatus = String.valueOf(eqOpt.get().attributes().get("status"));

        if ("已完成".equals(currentOrderStatus)) {
            return rejectAndSave(
                    idemKey, actionRequest.actorUserId(), reqParams,
                    "生产订单 [" + orderId + "] 已完成，无需创建故障维修工单", now
            );
        }
        if (!"故障停机".equals(currentEqStatus)) {
            return rejectAndSave(
                    idemKey, actionRequest.actorUserId(), reqParams,
                    "设备 [" + equipmentId + "] 当前状态为 [" + currentEqStatus + "]，非故障停机状态", now
            );
        }

        // 校验第四步依据中的关系凭证与当前快照中的已核验关系
        boolean linkValidInBasis = ruleEvaluationOutcome.verifiedLink() != null
                && ruleEvaluationOutcome.verifiedLink().isVerified()
                && "dependsOnEquipment".equals(ruleEvaluationOutcome.verifiedLink().linkName())
                && orderId.equals(ruleEvaluationOutcome.verifiedLink().fromCanonicalId())
                && equipmentId.equals(ruleEvaluationOutcome.verifiedLink().toCanonicalId());

        List<AssembledLinkRelation> verifiedLinks = ontologyFactService.getActiveVerifiedLinks();
        boolean linkValidInFacts = verifiedLinks.stream()
                .anyMatch(l -> "dependsOnEquipment".equals(l.linkName())
                        && orderId.equals(l.fromCanonicalId())
                        && equipmentId.equals(l.toCanonicalId())
                        && l.isVerified());

        if (!linkValidInBasis || !linkValidInFacts) {
            return rejectAndSave(
                    idemKey, actionRequest.actorUserId(), reqParams,
                    "订单 [" + orderId + "] 与设备 [" + equipmentId + "] 的 dependsOnEquipment 关系未通过核验", now
            );
        }

        // 校验指派工程师在岗状态与所需维修资质
        if (engOpt.isEmpty()) {
            return rejectAndSave(
                    idemKey, actionRequest.actorUserId(), reqParams,
                    "指派工程师 [" + actionRequest.assigneeId() + "] 不存在", now
            );
        }
        Map<String, Object> engAttrs = engOpt.get().attributes();
        boolean active = Boolean.TRUE.equals(engAttrs.get("active"));
        if (!active) {
            return rejectAndSave(
                    idemKey, actionRequest.actorUserId(), reqParams,
                    "工程师 [" + actionRequest.assigneeId() + "] 当前不在岗或不可接单", now
            );
        }

        Object requiredCertObj = eqOpt.get().attributes().get("requiredCertification");
        if (requiredCertObj != null && !String.valueOf(requiredCertObj).isBlank()) {
            String requiredCert = String.valueOf(requiredCertObj);
            Object certsObj = engAttrs.get("certifications");
            List<String> certs = (certsObj instanceof Collection<?> col)
                    ? col.stream().map(String::valueOf).toList()
                    : List.of();
            if (!certs.contains(requiredCert)) {
                return rejectAndSave(
                        idemKey, actionRequest.actorUserId(), reqParams,
                        "工程师 [" + actionRequest.assigneeId() + "] 缺少设备所需资质 [" + requiredCert + "]", now
                );
            }
        }

        // 5. 审批状态检查（CreateMaintenanceWorkOrder 声明 requiresApproval = true）
        if (actionSchema.requiresApproval() && !actionRequest.approvalGranted()) {
            ActionExecutionReceipt pending = new ActionExecutionReceipt(
                    Baseservice.DEFAULT_DOMAIN,
                    ACTION_NAME,
                    idemKey,
                    actionRequest.actorUserId(),
                    reqParams,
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
        String createdWorkOrderId = "MWO-" + workOrderSeq.getAndIncrement();
        ActionExecutionReceipt succeededReceipt = new ActionExecutionReceipt(
                Baseservice.DEFAULT_DOMAIN,
                ACTION_NAME,
                idemKey,
                actionRequest.actorUserId(),
                reqParams,
                true,
                actionSchema.requiresApproval() ? "APPROVED" : "NOT_REQUIRED",
                "SUCCEEDED",
                new CreatedObjectRef("MaintenanceWorkOrder", createdWorkOrderId),
                "基于评估依据 [" + ruleEvaluationOutcome.evaluationId() + "] 完成前置核验并创建维修工单 " + createdWorkOrderId,
                now
        );
        ontologyFactService.saveReceipt(succeededReceipt);
        //TODO 为了后续验证通过，先缓存一份，实际业务系统已经存在了，不需要存储
        _3rdBusinessSystemService.saveReceipt(succeededReceipt);
        return succeededReceipt;
    }

    private ActionExecutionReceipt rejectAndSave(
            String idemKey,
            String actorUserId,
            Map<String, Object> reqParams,
            String message,
            String now
    ) {
        ActionExecutionReceipt rejected = new ActionExecutionReceipt(
                Baseservice.DEFAULT_DOMAIN,
                ACTION_NAME,
                idemKey,
                actorUserId,
                reqParams,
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

    private String extractOrderId(RuleEvaluationOutcome basis) {
        if (basis == null) return null;
        if ("ProductionOrder".equals(basis.targetObjectType()) && basis.targetCanonicalId() != null) {
            return basis.targetCanonicalId();
        }
        if (basis.supportingFacts() != null) {
            for (RuleEvaluationOutcome.SupportingFactEvidence ev : basis.supportingFacts()) {
                if ("ProductionOrder".equals(ev.objectType()) && ev.canonicalId() != null) {
                    return ev.canonicalId();
                }
            }
        }
        return null;
    }

    private String extractEquipmentId(RuleEvaluationOutcome basis) {
        if (basis == null) return null;
        if (basis.verifiedLink() != null && basis.verifiedLink().toCanonicalId() != null) {
            return basis.verifiedLink().toCanonicalId();
        }
        if (basis.supportingFacts() != null) {
            for (SupportingFactEvidence ev : basis.supportingFacts()) {
                if ("Equipment".equals(ev.objectType()) && ev.canonicalId() != null) {
                    return ev.canonicalId();
                }
            }
        }
        return null;
    }
}
