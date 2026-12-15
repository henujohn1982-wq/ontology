package com.item.platform.agent.model;

import java.time.Instant;

/** NLP 内存中已经创建完成并可执行的 Agent。 */
public record LoadedAgent(
        AgentCatalogItem info,
        AgentDefinition definition,
        Instant loadedAt) {
}