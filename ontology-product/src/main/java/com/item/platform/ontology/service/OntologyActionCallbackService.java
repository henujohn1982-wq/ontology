package com.item.platform.ontology.service;

import com.item.platform.model.LogicalQueryFactResult.*;
import com.item.platform.model.OntologySchema;
import com.item.platform.ontology.repository.BaseOntologyRepository;
import com.item.platform.model.ActionReceipt.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.*;

/**
 * 业务系统回执Callback服务类
 */
@Service
public class OntologyActionCallbackService {
    @Autowired
    private OntologyFactService ontologyFactService;
    @Autowired
    private BusinessSystemService _3rdBusinessSystemService;

    /**
     * 第六步主入口：读取真实回执 -> 校验回执状态与一致性 -> 复查目标对象与关联关系状态
     */
    public ActionReceiptVerificationResult verifyReceipt(OntologySchema ontologySchema, List<String> userRoles, ActionExecutionReceipt receipt) {
        String now = Instant.now().toString();
        String verificationId = "VER-" + UUID.randomUUID().toString().substring(0, 8);

        String idemKey = resolveIdempotencyKey(receipt);
        if (idemKey == null || idemKey.isBlank()) {
            return new ActionReceiptVerificationResult(
                    verificationId,
                    null,
                    null,
                    "MISSING_KEY",
                    false,
                    false,
                    "VERIFICATION_FAILED",
                    null,
                    List.of(),
                    List.of("缺少 idempotencyKey 或有效的第五步执行回执，无法定位真实回执"),
                    now
            );
        }

        // 1. 从事实数据源读取权威回执（不直接盲信请求体中的临时回执）
        Optional<ActionExecutionReceipt> storedReceiptOpt = _3rdBusinessSystemService.findReceiptByIdempotencyKey(idemKey);
        if (storedReceiptOpt.isEmpty()) {
            return new ActionReceiptVerificationResult(
                    verificationId,
                    idemKey,
                    receipt != null ? receipt.actionName() : null,
                    "NOT_FOUND",
                    false,
                    false,
                    "VERIFICATION_FAILED",
                    null,
                    List.of(),
                    List.of("事实数据源中未找到幂等键 [" + idemKey + "] 对应的真实执行回执"),
                    now
            );
        }

        ActionExecutionReceipt authoritativeReceipt = storedReceiptOpt.get();
        List<String> findings = new ArrayList<>();

        // 若调用方同时传了 receipt，核对关键字段是否与数据源一致
        if (receipt != null) {
            if (!Objects.equals(receipt.idempotencyKey(), authoritativeReceipt.idempotencyKey())
                    || !Objects.equals(receipt.executionStatus(), authoritativeReceipt.executionStatus())) {
                findings.add("传入回执与存储权威回执存在差异，已以数据源权威回执为准进行核验");
            }
        }

        boolean receiptSucceeded = "SUCCEEDED".equals(authoritativeReceipt.executionStatus())
                || "IDEMPOTENT_REPLAYED".equals(authoritativeReceipt.executionStatus());

        if (!receiptSucceeded) {
            findings.add("回执执行状态为 [" + authoritativeReceipt.executionStatus() + "]，未处于成功闭环状态");
            return new ActionReceiptVerificationResult(
                    verificationId,
                    idemKey,
                    authoritativeReceipt.actionName(),
                    authoritativeReceipt.executionStatus(),
                    false,
                    false,
                    "NEEDS_FOLLOW_UP",
                    authoritativeReceipt,
                    List.of(),
                    findings,
                    now
            );
        }
        List<TargetObjectCheckItem> targetChecks = new ArrayList<>();
        boolean allTargetsHealthy = true;

        // 2.1 核查新建目标对象（如 MaintenanceWorkOrder）
        BusinessObject createdRef = authoritativeReceipt.createdObject();
        if (createdRef != null && createdRef.canonicalId() != null && !createdRef.canonicalId().isBlank()) {
            Optional<AssembledBusinessObject> createdObjOpt =
                    ontologyFactService.findObject(ontologySchema,createdRef.objectType(), createdRef.canonicalId());
            if (createdObjOpt.isPresent()) {
                AssembledBusinessObject  assembledBusinessObject= createdObjOpt.get();
                String assembledBusinessObjectStatus = String.valueOf(assembledBusinessObject.attributes().getOrDefault("status", "UNKNOWN"));
                targetChecks.add(toCheckItem(assembledBusinessObject, assembledBusinessObjectStatus, "已查到新建目标实例，当前工单状态: " + assembledBusinessObjectStatus));
            } else {
                targetChecks.add(new TargetObjectCheckItem(
                        createdRef.objectType(),
                        createdRef.canonicalId(),
                        false,
                        "NOT_IN_FACT_STORE",
                        null,
                        null,
                        null,
                        "回执已记录生成标识，但事实库中暂未检索到对应实例记录"
                ));
            }
        } else {
            allTargetsHealthy = false;
            findings.add("成功回执中缺少 createdObject 目标对象标识");
        }


        boolean targetVerified = receiptSucceeded && allTargetsHealthy;
        String overallOutcome;
        if (targetVerified && findings.isEmpty()) {
            overallOutcome = "VERIFIED_CLOSED_LOOP";
            findings.add("回执真实有效，目标对象及关联状态核验通过，闭环完成");
        } else if (targetVerified) {
            overallOutcome = "VERIFIED_WITH_NOTES";
        } else {
            overallOutcome = "VERIFICATION_FAILED";
        }

        return new ActionReceiptVerificationResult(
                verificationId,
                idemKey,
                authoritativeReceipt.actionName(),
                authoritativeReceipt.executionStatus(),
                receiptSucceeded,
                targetVerified,
                overallOutcome,
                authoritativeReceipt,
                targetChecks,
                findings,
                now
        );
    }

    private String resolveIdempotencyKey(ActionExecutionReceipt actionReceipt) {
        if (actionReceipt == null) {
            return null;
        }
        if (actionReceipt.idempotencyKey() != null && !actionReceipt.idempotencyKey().isBlank()) {
            return actionReceipt.idempotencyKey();
        }
        return null;
    }

    private TargetObjectCheckItem toCheckItem(AssembledBusinessObject obj, String status, String detail) {
        return new TargetObjectCheckItem(
                obj.objectType(),
                obj.canonicalId(),
                true,
                status,
                obj.provenance() != null ? obj.provenance().sourceSystem() : null,
                obj.provenance() != null ? obj.provenance().observedAt() : null,
                obj.provenance() != null ? obj.provenance().freshnessStatus() : null,
                detail
        );
    }
}
