package com.example.ontology.ontology.service;

import com.example.ontology.dto.logical.RuleEvaluationOutcome.*;
import com.example.ontology.model.ResultModel.*;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * 垂直业务系统代理类
 * 通过代理类与垂直业务系统交互
 */
@Service
@Slf4j
public class BusinessSystemService {
    private final Map<String, ActionExecutionReceipt> receiptStore = new ConcurrentHashMap<>();
    private final List<RuleEvaluationRecord> ruleEvaluationStore = new CopyOnWriteArrayList<>();
    public void saveRuleEvaluation(RuleEvaluationRecord record) {
        if (record != null) {
            ruleEvaluationStore.add(record);
        }
    }

    public Optional<ActionExecutionReceipt> findReceiptByIdempotencyKey(String idempotencyKey) {
        if (idempotencyKey == null || idempotencyKey.isBlank()) {
            return Optional.empty();
        }
        return Optional.ofNullable(receiptStore.get(idempotencyKey));
    }
}
