package com.item.platform.chat.listener;

/**
 * Agent 执行过程的对外可解释进度回调，不包含隐藏思维链或原始参数。
 */
@FunctionalInterface
public interface AgentProgressListener {

    AgentProgressListener NOOP = (type, message) -> { };

    void onProgress(String type, String message);
}
