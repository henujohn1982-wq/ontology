package com.item.platform.common.llm;

import com.item.platform.common.llm.model.AgentMessage;

import java.util.List;

/** 支持 OpenAI Function Calling 的模型能力。 */
public interface ToolCallingLlmClient {

    LlmTurn complete(String systemPrompt, List<AgentMessage> messages, List<?> tools);
}
