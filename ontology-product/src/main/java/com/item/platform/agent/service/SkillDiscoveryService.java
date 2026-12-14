package com.item.platform.agent.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.item.platform.agent.model.AgentDefinition;
import com.item.platform.common.llm.LlmTurn;
import com.item.platform.common.llm.ToolCallingLlmClient;
import com.item.platform.common.llm.model.AgentMessage;
import com.item.platform.common.llm.model.ChatMessage;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

@Slf4j
@Service
public class SkillDiscoveryService {
    private final ObjectMapper objectMapper = new ObjectMapper();
    @Autowired
    private ToolCallingLlmClient llmClient;

    public List<AgentDefinition.RuntimeSkill> discover(AgentDefinition agent, List<ChatMessage> messages) {
        if (agent.skills().isEmpty() || messages.isEmpty()) {
            return List.of();
        }
        String catalog = agent.skills().stream()
                .map(this::catalogLine)
                .collect(Collectors.joining("\n"));
        String selectorPrompt = """
                你是 Skill 路由器，不负责回答用户问题，也不能调用任何业务 Tool。
                请根据用户消息，从给定的 Skill 目录中选择完成任务所需的一个或多个 Skill。
                只能选择目录中存在的 skillCode；如果没有合适的 Skill，返回空数组。
                按业务意图及同义词匹配，不要求用户复述目录原词；接口耗时、响应时延、P95、Cost 等按目录中实际业务含义判断。
                日期、环境、对象等业务参数缺失或使用相对时间，不等于没有能力，应选择相应 Skill，由后续动态表单收集参数。
                用户同时请求多个目录内能力时选择全部所需 Skill；方法咨询不得用实际创建、申请等写工具代替。
                必须只返回 JSON，不要 Markdown 或其他文字，格式为：
                {"skillCodes":["skill_code_1","skill_code_2"]}

                当前 Skill 目录：
                """ + catalog;
        List<AgentMessage> selectorMessages = messages.stream()
                .map(message -> AgentMessage.text(message.role(), message.content()))
                .toList();
        LlmTurn turn = llmClient.complete(selectorPrompt, selectorMessages, List.of());
        Set<String> requestedCodes = parseSkillCodes(turn.content());
        List<AgentDefinition.RuntimeSkill> selected = agent.skills().stream()
                .filter(skill -> requestedCodes.contains(skill.skillCode()))
                .toList();
        log.info("Skill Discovery 完成, agentId={}, requestedSkillCodes={}, selectedSkillCodes={}",
                agent.agentId(), requestedCodes, selected.stream().map(AgentDefinition.RuntimeSkill::skillCode).toList());
        return selected;
    }
    private String catalogLine(AgentDefinition.RuntimeSkill skill) {
        StringBuilder line = new StringBuilder("- skillCode=").append(skill.skillCode())
                .append(", name=").append(nullToEmpty(skill.name()));
        if (StringUtils.hasText(skill.description())) {
            line.append(", description=").append(skill.description().trim());
        }
        return line.toString();
    }

    private Set<String> parseSkillCodes(String content) {
        if (!StringUtils.hasText(content)) {
            return Set.of();
        }
        try {
            String json = content.trim();
            int start = json.indexOf('{');
            int end = json.lastIndexOf('}');
            if (start >= 0 && end > start) {
                json = json.substring(start, end + 1);
            }
            JsonNode codes = objectMapper.readTree(json).path("skillCodes");
            if (!codes.isArray()) {
                return Set.of();
            }
            Set<String> result = new LinkedHashSet<>();
            for (JsonNode code : codes) {
                if (code.isTextual() && StringUtils.hasText(code.asText())) {
                    result.add(code.asText().trim());
                }
            }
            return result;
        } catch (Exception exception) {
            log.warn("Skill Discovery 返回内容不是有效 JSON，放弃本次 Skill 选择, content={}", content, exception);
            return Set.of();
        }
    }
    private String nullToEmpty(String value) {
        return value == null ? "" : value;
    }
}
