package com.item.platform.common.llm.model;

/**
 *
 * 继承langchain4j的langchain4j，扩展属性
 *
 * @param role 对话角色
 * @param content 消息内容
 */
public record ChatMessage(
        String role,
        String content) {
}
