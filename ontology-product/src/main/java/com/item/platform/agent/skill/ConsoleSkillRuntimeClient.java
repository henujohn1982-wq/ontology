package com.item.platform.agent.skill;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.item.platform.agent.model.AgentDefinition.RuntimeSkill;
import com.item.platform.agent.model.AgentToolSpecification;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.List;


/** 通过 Feign 加载并短暂缓存已发布 Skill。 */
@Slf4j
@Component
public class ConsoleSkillRuntimeClient implements SkillRuntimeClient {

    private final ConsoleSkillFeignClient feignClient;
    private final Cache<String, List<RuntimeSkill>> cache;

    public ConsoleSkillRuntimeClient(ConsoleSkillFeignClient feignClient) {
        this.feignClient = feignClient;
        this.cache = Caffeine.newBuilder()
                .expireAfterWrite(Duration.ofMinutes(1))
                .maximumSize(500)
                .build();
    }

    @Override
    public List<RuntimeSkill> listPublished(String agentId) {
        List<RuntimeSkill> cached = cache.getIfPresent(agentId);
        if (cached != null) {
            log.info("Skill 缓存命中, agentId={}, skillCount={}, skillCodes={}",
                    agentId, cached.size(), skillCodes(cached));
            return cached;
        }
        log.info("Skill 缓存未命中，开始调用 Console, agentId={}", agentId);
        return cache.get(agentId, this::loadPublished);
    }

    @Override
    public void invalidate(String agentId) {
        cache.invalidate(agentId);
    }

    private List<RuntimeSkill> loadPublished(String agentId) {
        try {
            List<RuntimeSkill> skills = feignClient.listPublished(agentId);
            List<RuntimeSkill> result = skills == null ? List.of() : skills.stream()
                    .map(skill -> new RuntimeSkill(skill.skillId(), skill.agentCode(), skill.skillCode(),
                            skill.name(), skill.description(), skill.versionId(), skill.version(),
                            skill.systemPrompt(), skill.workSpace(), skill.toolCodes(), skill.tools()))
                    .toList();
            log.info("Console Skill 加载成功, agentId={}, skillCount={}, skillCodes={}",
                    agentId, result.size(), skillCodes(result));
            log.info("Console Skill Tool 权限加载完成, agentId={}, approvalToolCodes={}", agentId,
                    result.stream().flatMap(skill -> skill.tools().stream())
                            .filter(tool -> "REQUIRES_APPROVAL".equalsIgnoreCase(tool.getSecurityType()))
                            .map(AgentToolSpecification::getToolCode)
                            .distinct().collect(java.util.stream.Collectors.toList()));
            return result;
        } catch (RuntimeException exception) {
            log.warn("Console Skill 加载失败，降级为无 Skill, agentId={}, exceptionType={}, message={}",
                    agentId, exception.getClass().getSimpleName(), exception.getMessage(), exception);
            return List.of();
        }
    }

    private List<String> skillCodes(List<RuntimeSkill> skills) {
        return skills.stream().map(RuntimeSkill::skillCode).toList();
    }
}