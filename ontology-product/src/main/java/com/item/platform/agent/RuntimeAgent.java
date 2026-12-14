package com.item.platform.agent;

import com.item.platform.agent.model.AgentDefinition;

import java.util.List;

/** Console 返回的逻辑 Agent 目录项。 */
public record RuntimeAgent(
        String agentId,
        String name,
        String description,
        String prompt,
        List<AgentDefinition.RuntimeSkill> skills) {

    public RuntimeAgent(String agentId, String name, String description, List<AgentDefinition.RuntimeSkill> skills) {
        this(agentId, name, description, null, skills);
    }

    public RuntimeAgent {
        skills = skills == null ? List.of() : List.copyOf(skills);
    }
}