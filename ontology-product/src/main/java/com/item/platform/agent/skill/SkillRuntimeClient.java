package com.item.platform.agent.skill;

import com.item.platform.agent.model.AgentDefinition;

import java.util.List;

/** 加载指定 Agent 当前已发布的 Skill。 */
public interface SkillRuntimeClient {

    List<AgentDefinition.RuntimeSkill> listPublished(String agentId);

    default void invalidate(String agentId) {
        // Implementations without a cache do not need to do anything.
    }
}