package com.item.platform.common.llm;

import dev.langchain4j.agent.tool.ToolExecutionRequest;

import java.util.List;

/** 一轮模型输出，可能是最终文本，也可能包含 LangChain4j 工具调用。 */
public record LlmTurn(String content, List<ToolExecutionRequest> toolCalls) {

    public LlmTurn {
        toolCalls = toolCalls == null ? List.of() : List.copyOf(toolCalls);
    }
}
