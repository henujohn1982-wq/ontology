package com.item.platform.ontology.service;

import com.item.platform.model.ActionReceipt.*;
import com.item.platform.model.GenericRuleEvaluationOutcome;
import com.item.platform.model.LogicalQueryFactResult;
import com.item.platform.ontology.request.ActionExecuteRequest;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 垂直业务系统代理类
 * 通过代理类与垂直业务系统交互
 */
@Service
@Slf4j
public class BusinessSystemService {
    private static final String DEFAULT_ACTION_NAME = "CreateMaintenanceWorkOrder";
    private final AtomicInteger workOrderSeq = new AtomicInteger(1002);
    private final Map<String, ActionExecutionReceipt> receiptStore = new ConcurrentHashMap<>();
    public Optional<ActionExecutionReceipt> findReceiptByIdempotencyKey(String idempotencyKey) {
        if (idempotencyKey == null || idempotencyKey.isBlank()) {
            return Optional.empty();
        }
        return Optional.ofNullable(receiptStore.get(idempotencyKey));
    }
    private void saveReceipt(ActionExecutionReceipt receipt) {
        if (receipt != null) {
            receiptStore.put(receipt.idempotencyKey(), receipt);//本体运行时事实数据层存一份回执
        }
    }

    /**
     * 模拟创建维修工单并返回执行回执。
     */
    public ActionExecutionReceipt mockCreateMaintenanceWorkOrder(ActionExecuteRequest actionRequest) {
        //TODO 需要调用垂直业务系统的接口创建维修工单返回Action回执
        // 6. 执行创建维修工单并留存回执（交给第六步继续读取回执与复查目标状态）
        String now = Instant.now().toString();
        String createdWorkOrderId = "MWO-" + workOrderSeq.getAndIncrement();
        String actionName = actionRequest.actionName();
        String idemKey = actionRequest.idempotencyKey();
        GenericRuleEvaluationOutcome ruleEvaluationOutcome = actionRequest.evaluationOutcomes().getFirst();
        LogicalQueryFactResult.ProvenanceMeta provenance = new LogicalQueryFactResult.ProvenanceMeta(
                "MAINTENANCE_SYS",ruleEvaluationOutcome.evaluationId(),now,"FRESH");

        BusinessObject createdObject = new BusinessObject("MaintenanceWorkOrder",createdWorkOrderId);

        ActionExecutionReceipt succeededReceipt = new ActionExecutionReceipt(
                actionName,
                idemKey,
                actionRequest.actorUserId(),
                provenance,
                true,
                Boolean.TRUE.equals(actionRequest.approvalGranted()) ? "APPROVED" : "NOT_REQUIRED",
                "SUCCEEDED",
                createdObject,
                "模拟创建维修工单 " + createdWorkOrderId,
                now
        );
        saveReceipt(succeededReceipt);
        return succeededReceipt;
    }

}
