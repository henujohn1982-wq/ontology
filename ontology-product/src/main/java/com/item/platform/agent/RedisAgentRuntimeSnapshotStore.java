package com.item.platform.agent;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.item.platform.agent.model.AgentDefinition.RuntimeSkill;
import com.item.platform.agent.model.AgentToolSpecification;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.List;

/** 从 Redis 分离 Key 读取 Agent/Skill 关系和 Tool 详情。 */
@Component
@Slf4j
public class RedisAgentRuntimeSnapshotStore {

    private static final String AGENT_KEY = "platform:nlp:agent-runtime:v1:agents";
    private static final String TOOL_KEY_PREFIX = "platform:nlp:tool-runtime:v1:spec:";
    private static final String VERSION_KEY = "platform:nlp:runtime:v1:version";

    private final StringRedisTemplate redisTemplate;
    private final ObjectMapper objectMapper;

    public RedisAgentRuntimeSnapshotStore(StringRedisTemplate redisTemplate, ObjectMapper objectMapper) {
        this.redisTemplate = redisTemplate;
        this.objectMapper = objectMapper;
    }

    public long version() {
        try {
            String value = redisTemplate.opsForValue().get(VERSION_KEY);
            return StringUtils.hasText(value) ? Long.parseLong(value) : 0L;
        } catch (RuntimeException exception) {
            log.warn("读取 Agent Redis 版本失败, key={}", VERSION_KEY, exception);
            return 0L;
        }
    }

    public List<RuntimeAgent> snapshot() {
        try {
            String value = redisTemplate.opsForValue().get(AGENT_KEY);
            if (!StringUtils.hasText(value)) {
                return List.of();
            }
            RuntimeAgent[] agents = objectMapper.readValue(value, RuntimeAgent[].class);
            List<RuntimeAgent> result = new ArrayList<>();
            if (agents != null) {
                for (RuntimeAgent agent : agents) {
                    result.add(withToolSpecifications(agent));
                }
            }
            return result;
        } catch (Exception exception) {
            log.warn("读取 Agent Redis 快照失败, key={}", AGENT_KEY, exception);
            return List.of();
        }
    }

    private RuntimeAgent withToolSpecifications(RuntimeAgent agent) {
        List<RuntimeSkill> skills = new ArrayList<>();
        for (RuntimeSkill skill : agent.skills()) {
            List<AgentToolSpecification> tools = new ArrayList<>();
            for (String code : skill.toolCodes()) {
                try {
                    String value = redisTemplate.opsForValue().get(TOOL_KEY_PREFIX + code);
                    if (StringUtils.hasText(value)) {
                        tools.add(objectMapper.readValue(value, AgentToolSpecification.class));
                    } else {
                        log.warn("Redis 中未找到 Tool 详情, toolCode={}", code);
                    }
                } catch (Exception exception) {
                    log.warn("读取 Redis Tool 详情失败, toolCode={}", code, exception);
                }
            }
            skills.add(new RuntimeSkill(skill.skillId(), skill.agentCode(), skill.skillCode(),
                    skill.name(), skill.description(), skill.versionId(), skill.version(),
                    skill.systemPrompt(), skill.workSpace(), skill.toolCodes(), tools));
        }
        return new RuntimeAgent(agent.agentId(), agent.name(), agent.description(), agent.prompt(), skills);
    }
}
