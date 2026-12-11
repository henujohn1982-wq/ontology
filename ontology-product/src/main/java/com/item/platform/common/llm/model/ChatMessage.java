package com.item.platform.common.llm.model;

/**
 * 发送给问答服务的单条对话消息。
 *
 * @param role 对话角色
 * @param content 消息内容
 */
public record ChatMessage(String role, String content) {
}
