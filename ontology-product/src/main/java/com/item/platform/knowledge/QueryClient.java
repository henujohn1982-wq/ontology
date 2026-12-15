package com.item.platform.knowledge;


import com.item.platform.common.llm.model.ChatMessage;

import java.util.List;

/**
 * 定义基于当前问题和有界会话历史生成知识答案的能力。
 */
public interface QueryClient {

    /**
     * 查询知识库并生成完整答案。
     *
     * @param workspace 当前数据集 code
     * @param messages 最后一条为当前问题的有界会话消息
     * @return 非空答案
     */
    String query(String workspace, List<ChatMessage> messages);
}
