package com.item.platform.agent;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.item.platform.agent.model.AgentCatalogItem;
import com.item.platform.agent.model.AgentDefinition.AgentToolInfo;
import com.item.platform.agent.skill.ConsoleSkillFeignClient;
import com.item.platform.agent.tool.ToolRegistry;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.util.List;
import java.util.Optional;

/** 加载并短暂缓存可供用户选择的 Agent 目录。 */
@Slf4j
@Service
public class AgentCatalogService {

    private static final String CATALOG_KEY = "all";
    private final ConsoleSkillFeignClient feignClient;
    private final ToolRegistry toolRegistry;
    private final Cache<String, List<AgentCatalogItem>> cache = Caffeine.newBuilder()
            .expireAfterWrite(Duration.ofMinutes(1))
            .maximumSize(1)
            .build();

    public AgentCatalogService(ConsoleSkillFeignClient feignClient, ToolRegistry toolRegistry) {
        this.feignClient = feignClient;
        this.toolRegistry = toolRegistry;
    }

    public List<AgentCatalogItem> list() {
        return cache.get(CATALOG_KEY, key -> load());
    }

    public Optional<AgentCatalogItem> find(String agentId) {
        return list().stream().filter(agent -> agent.agentId().equals(agentId)).findFirst();
    }

    public void invalidate() {
        cache.invalidateAll();
    }

    private List<AgentCatalogItem> load() {
        try {
            List<RuntimeAgent> agents = feignClient.listAgents();
            List<AgentToolInfo> tools = toolRegistry.all().stream()
                    .map(handler -> new AgentToolInfo(
                            handler.specification().name(), handler.specification().description()))
                    .toList();
            List<AgentCatalogItem> result = (agents == null ? List.<RuntimeAgent>of() : agents).stream()
                    .map(agent -> new AgentCatalogItem(
                            agent.agentId(), agent.name(), agent.description(), agent.prompt(), agent.skills(), tools))
                    .toList();
            log.info("Agent 目录加载成功, agentCount={}, agentIds={}, toolNames={}",
                    result.size(), result.stream().map(AgentCatalogItem::agentId).toList(),
                    tools.stream().map(AgentToolInfo::name).toList());
            return result;
        } catch (RuntimeException exception) {
            log.warn("Agent 目录加载失败, exceptionType={}, message={}",
                    exception.getClass().getSimpleName(), exception.getMessage(), exception);
            return List.of();
        }
    }
}