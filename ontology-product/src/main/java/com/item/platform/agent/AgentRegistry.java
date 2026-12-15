package com.item.platform.agent;

import com.item.platform.agent.model.AgentCatalogItem;
import com.item.platform.agent.model.AgentDefinition;
import com.item.platform.agent.model.AgentDefinition.AgentToolInfo;
import com.item.platform.agent.model.LoadedAgent;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.*;

/** 保存当前 NLP 进程中已经创建完成的逻辑 Agent。 */
@Slf4j
@Component
public class AgentRegistry {

    private final AgentFactory agentFactory;
    private final AgentCatalogService catalogService;
    private final RedisAgentRuntimeSnapshotStore snapshotStore;
    private volatile Map<String, LoadedAgent> agents = Map.of();
    private volatile long loadedVersion = -1L;

    public AgentRegistry(AgentFactory agentFactory, AgentCatalogService catalogService) {
        this(agentFactory, catalogService, null);
    }

    @Autowired
    public AgentRegistry(AgentFactory agentFactory, AgentCatalogService catalogService,
                         RedisAgentRuntimeSnapshotStore snapshotStore) {
        this.agentFactory = agentFactory;
        this.catalogService = catalogService;
        this.snapshotStore = snapshotStore;
    }

    public synchronized void loadAll() {
        List<AgentCatalogItem> catalog;
        if (snapshotStore != null) {
            catalog = snapshotStore.snapshot().stream()
                    .map(agent -> new AgentCatalogItem(agent.agentId(), agent.name(), agent.description(),
                            agent.prompt(), agent.skills(), List.of()))
                    .toList();
            loadedVersion = snapshotStore.version();
        } else {
            catalogService.invalidate();
            catalog = catalogService.list();
        }
        if (catalog.isEmpty() && !agents.isEmpty()) {
            log.warn("Redis 返回空 Agent 配置，保留现有内存 Agent 快照");
            return;
        }
        Map<String, LoadedAgent> loaded = new LinkedHashMap<>();
        for (AgentCatalogItem item : catalog) {
            Optional<AgentDefinition> definition = agentFactory.create(
                    new RuntimeAgent(
                            item.agentId(), item.name(), item.description(), item.prompt(), item.skills()));
            if (definition.isPresent()) {
                AgentDefinition loadedDefinition = definition.get();
                AgentCatalogItem displayItem = withConfiguredTools(item, loadedDefinition);
                loaded.put(item.agentId(), new LoadedAgent(displayItem, loadedDefinition, Instant.now()));
            } else {
                log.warn("Agent 构建失败，未加入内存, agentCode={}", item.agentId());
            }
        }
        agents = Map.copyOf(loaded);
        log.info("全部 Agent 启动加载完成, configuredCount={}, loadedCount={}, agentCodes={}",
                catalog.size(), agents.size(), list().stream().map(agent -> agent.info().agentId()).toList());
    }

    private AgentCatalogItem withConfiguredTools(AgentCatalogItem item, AgentDefinition definition) {
        Map<String, AgentDefinition.AgentToolInfo> tools = new LinkedHashMap<>();
        definition.skills().stream()
                .flatMap(skill -> skill.toolCodes().stream())
                .map(String::trim)
                .filter(code -> !code.isEmpty())
                .distinct()
                .map(definition.tools()::get)
                .filter(java.util.Objects::nonNull)
                .forEach(tool -> tools.putIfAbsent(tool.specification().name(),
                        new AgentToolInfo(tool.specification().name(), tool.specification().description())));
        definition.skills().stream()
                .flatMap(skill -> skill.tools().stream())
                .forEach(tool -> tools.putIfAbsent(tool.getToolCode(),
                        new AgentToolInfo(tool.getToolCode(), tool.getDescription())));
        return new AgentCatalogItem(item.agentId(), item.name(), item.description(), item.prompt(),
                item.skills(), List.copyOf(tools.values()));
    }

    /** 请求进入前检查 Redis 版本，变化时仅刷新当前 NLP 实例。 */
    public void refreshIfChanged() {
        if (snapshotStore == null) {
            return;
        }
        long remoteVersion = snapshotStore.version();
        if (remoteVersion != loadedVersion) {
            synchronized (this) {
                if (remoteVersion != loadedVersion) {
                    loadAll();
                }
            }
        }
    }

    /** 供 PowerJob 调用，主动刷新配置。 */
    public synchronized Map<String, Object> refreshFromConsole() {
        loadAll();
        return Map.of("agentCount", agents.size(),
                "agentCodes", agents.keySet(), "refreshedAt", Instant.now().toString());
    }

    /** Each lookup reloads the shared Redis snapshot before returning an Agent. */
    public Optional<AgentDefinition> get(String agentCode) {
        LoadedAgent agent = reloadAndFind(agentCode);
        if (agent == null) {
            return Optional.empty();
        }
        log.info("使用内存 Agent, agentCode={}, skillCount={}, toolCount={}, loadedAt={}",
                agentCode, agent.definition().skills().size(), agent.definition().tools().size(), agent.loadedAt());
        return Optional.of(agent.definition());
    }

    public Optional<LoadedAgent> find(String agentCode) {
        return Optional.ofNullable(reloadAndFind(agentCode));
    }

    /** Treat Redis as the source of truth while avoiding a full rebuild on every lookup. */
    private synchronized LoadedAgent reloadAndFind(String agentCode) {
        refreshIfChanged();
        return agents.get(agentCode);
    }

    public List<LoadedAgent> list() {
        return agents.values().stream()
                .sorted(Comparator.comparing(agent -> agent.info().agentId()))
                .toList();
    }
}
