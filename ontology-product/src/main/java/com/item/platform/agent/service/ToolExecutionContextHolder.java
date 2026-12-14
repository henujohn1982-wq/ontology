package com.item.platform.agent.service;

import com.item.platform.agent.model.ToolContext;

/** 将当前 Agent 执行上下文传给 LangChain4j ToolExecutor。 */
public final class ToolExecutionContextHolder {

    private static final ThreadLocal<ToolContext> CURRENT = new ThreadLocal<>();

    private ToolExecutionContextHolder() {
    }

    public static void set(ToolContext context) {
        CURRENT.set(context);
    }

    public static ToolContext current() {
        ToolContext context = CURRENT.get();
        if (context == null) {
            throw new IllegalStateException("当前没有 Agent ToolExecutionContext");
        }
        return context;
    }

    public static void clear() {
        CURRENT.remove();
    }
}