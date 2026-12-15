package com.item.platform.agent.model;

import com.item.platform.agent.model.AgentDefinition.RuntimeSkill;
import com.item.platform.agent.model.AgentDefinition.AgentToolInfo;
import java.util.List;

/** 可供用户选择的逻辑 Agent 目录项。 */
public record AgentCatalogItem(
        String agentId,
        String name,
        String description,
        String prompt,
        List<RuntimeSkill> skills,
        List<AgentToolInfo> tools) {

    public AgentCatalogItem {
        skills = skills == null ? List.of() : List.copyOf(skills);
        tools = tools == null ? List.of() : List.copyOf(tools);
    }
}