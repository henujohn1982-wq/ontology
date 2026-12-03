package com.item.platform.ontology.service;

import com.item.platform.model.ActionReceipt.*;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 垂直业务系统代理类
 * 通过代理类与垂直业务系统交互
 */
@Service
@Slf4j
public class BusinessSystemService {
    private final Map<String, ActionExecutionReceipt> receiptStore = new ConcurrentHashMap<>();
    public Optional<ActionExecutionReceipt> findReceiptByIdempotencyKey(String idempotencyKey) {
        if (idempotencyKey == null || idempotencyKey.isBlank()) {
            return Optional.empty();
        }
        return Optional.ofNullable(receiptStore.get(idempotencyKey));
    }
    public void saveReceipt(ActionExecutionReceipt receipt) {
        if (receipt != null) {
            receiptStore.put(receipt.idempotencyKey(), receipt);//本体运行时事实数据层存一份回执
        }
    }
}
