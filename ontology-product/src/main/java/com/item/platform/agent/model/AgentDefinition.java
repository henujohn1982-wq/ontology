package com.item.platform.agent.model;

import com.item.platform.agent.tool.AgentToolRegistration;

import java.util.List;
import java.util.Map;
import java.util.Set;

public record AgentDefinition(
        String agentId,
        String systemPrompt,
        List<RuntimeSkill> skills,
        Map<String, AgentToolRegistration> tools,
        Set<String> builtInToolNames,
        Map<String, String> skillWorkSpaces,
        String displayName) {
    public AgentDefinition(String agentId, String systemPrompt, List<RuntimeSkill> skills,
                           Map<String, AgentToolRegistration> tools, Set<String> builtInToolNames,
                           Map<String, String> skillWorkSpaces) {
        this(agentId, systemPrompt, skills, tools, builtInToolNames, skillWorkSpaces, agentId);
    }
    public record RuntimeSkill(
            Long skillId,
            String agentCode,
            String skillCode,
            String name,
            String description,
            Long versionId,
            Integer version,
            String systemPrompt,
            String workSpace,
            List<String> toolCodes,
            List<AgentToolSpecification> tools) {

        public RuntimeSkill(Long skillId, String agentCode, String skillCode, String name,
                            String description, Long versionId, Integer version,
                            String systemPrompt, String workSpace) {
            this(skillId, agentCode, skillCode, name, description, versionId, version,
                    systemPrompt, workSpace, List.of(), List.of());
        }

        public RuntimeSkill(Long skillId, String agentCode, String skillCode, String name,
                            String description, Long versionId, Integer version,
                            String systemPrompt, String workSpace, List<String> toolCodes) {
            this(skillId, agentCode, skillCode, name, description, versionId, version,
                    systemPrompt, workSpace, toolCodes, List.of());
        }

        public RuntimeSkill {
            toolCodes = toolCodes == null ? List.of() : List.copyOf(toolCodes);
            tools = tools == null ? List.of() : List.copyOf(tools);
        }
    }
    /** 用于展示的 Tool 基本信息。 */
    public record AgentToolInfo(String name, String description) {
    }
}
