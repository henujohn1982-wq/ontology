package com.item.platform.agent;

import com.item.platform.agent.model.AgentDefinition;
import com.item.platform.agent.model.AgentDefinition.RuntimeSkill;
import com.item.platform.agent.model.ToolRegistration;
import com.item.platform.agent.model.ToolSpecification;
import com.item.platform.agent.skill.SkillRuntimeClient;
import com.item.platform.agent.tool.ToolRegistry;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.util.*;

/** 根据通用 agentId 的多个已发布 Skill 动态组装逻辑 Agent。 */
@Slf4j
@Component
public class AgentFactory {

    private final SkillRuntimeClient skillRuntimeClient;
    private final ToolRegistry toolRegistry;
    private final RuntimeRemoteToolFactory runtimeRemoteToolFactory;

    public AgentFactory(SkillRuntimeClient skillRuntimeClient, ToolRegistry toolRegistry) {
        this(skillRuntimeClient, toolRegistry, null);
    }

    @Autowired
    public AgentFactory(SkillRuntimeClient skillRuntimeClient, ToolRegistry toolRegistry,
                        RuntimeRemoteToolFactory runtimeRemoteToolFactory) {
        this.skillRuntimeClient = skillRuntimeClient;
        this.toolRegistry = toolRegistry;
        this.runtimeRemoteToolFactory = runtimeRemoteToolFactory;
    }

    public Optional<AgentDefinition> create(String agentCode) {
        List<AgentDefinition.RuntimeSkill> skills = skillRuntimeClient.listPublished(agentCode);
        return create(agentCode, skills, null, agentCode);
    }

    public Optional<AgentDefinition> create(RuntimeAgent runtimeAgent) {
        return create(runtimeAgent.agentId(), runtimeAgent.skills(), runtimeAgent.prompt(), runtimeAgent.name());
    }

    private Optional<AgentDefinition> create(String agentCode, List<AgentDefinition.RuntimeSkill> skills, String agentPrompt, String agentName) {
        long startedAt = System.nanoTime();
        log.info("开始创建逻辑 Agent, agentCode={}", agentCode);
        if (skills.isEmpty()) {
            log.info("逻辑 Agent 创建跳过：没有可用 Skill, agentCode={}, elapsedMs={}",
                    agentCode, elapsedMillis(startedAt));
            return Optional.empty();
        }
        Map<String, ToolRegistration> tools = new LinkedHashMap<>(toolRegistry.builtInByName());
        Set<String> builtInToolNames = Set.copyOf(tools.keySet());
        StringBuilder prompt = new StringBuilder();
        if (StringUtils.hasText(agentPrompt)) {
            prompt.append(agentPrompt.trim()).append('\n');
        } else {
            // 只有 Console 未配置 Agent Prompt 时才使用兼容性回退。
            prompt.append("你是企业内部智能助手。请按照当前任务上下文执行。\n");
        }
        // AgentDefinition 只保存已注册工具；本轮执行时再按 Discovery 结果过滤。
        for (AgentDefinition.RuntimeSkill skill : skills) {
            for (String toolCode : skill.toolCodes()) {
                String normalizedToolCode = toolCode == null ? "" : toolCode.trim();
                if (normalizedToolCode.isEmpty()) {
                    continue;
                }
                ToolRegistration registration = findConfiguredTool(skill, normalizedToolCode);
                if (registration != null) {
                    tools.putIfAbsent(normalizedToolCode, registration);
                }
            }
        }
        //构建当前agent runtime
        Map<String, String> skillWorkSpaces = new LinkedHashMap<>();
        for (AgentDefinition.RuntimeSkill skill : skills) {
            String workSpace = StringUtils.hasText(skill.workSpace()) ? skill.workSpace().trim() : "";
            if (skillWorkSpaces.putIfAbsent(skill.skillCode(), workSpace) != null) {
                throw new IllegalStateException("同一 Agent 下存在重复 skillCode: " + skill.skillCode());
            }
        }
        AgentDefinition definition = new AgentDefinition(
                agentCode, prompt.toString(), List.copyOf(skills), Map.copyOf(tools),
                builtInToolNames, Map.copyOf(skillWorkSpaces), agentName);
        log.info("逻辑 Agent 创建完成, agentId={}, skillCount={}, skillCodes={}, toolCount={}, toolNames={}, "
                        + "promptChars={}, elapsedMs={}",
                agentCode, skills.size(), skills.stream().map(RuntimeSkill::skillCode).toList(),
                tools.size(), tools.keySet(), prompt.length(), elapsedMillis(startedAt));
        return Optional.of(definition);
    }

    private ToolRegistration findConfiguredTool(RuntimeSkill skill, String toolCode) {
        if (runtimeRemoteToolFactory != null) {
            for (com.item.platform.agent.model.ToolSpecification tool : skill.tools()) {
                if (toolCode.equals(tool.getToolCode())) {
                    return runtimeRemoteToolFactory.create(tool);
                }
            }
        }
        return toolRegistry.require(toolCode);
    }

    private long elapsedMillis(long startedAt) {
        return java.util.concurrent.TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedAt);
    }
}
