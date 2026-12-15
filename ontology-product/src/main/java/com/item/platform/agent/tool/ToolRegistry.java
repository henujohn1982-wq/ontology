package com.item.platform.agent.tool;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 保存 NLP 工程中预先实现及动态加载的 LangChain4j Tools。 */
@Component
public class ToolRegistry {

    private final Map<String, AgentToolRegistration> builtInHandlers;
    private final OpenApiToolProvider openApiToolProvider;

    public ToolRegistry(List<AgentToolRegistration> handlers) {
        this(handlers, null);
    }

    @Autowired
    public ToolRegistry(List<AgentToolRegistration> handlers, OpenApiToolProvider openApiToolProvider) {
        Map<String, AgentToolRegistration> registered = new LinkedHashMap<>();
        for (AgentToolRegistration handler : handlers) {
            String name = handler.specification().name();
            if (registered.putIfAbsent(name, handler) != null) {
                throw new IllegalStateException("Tool 重复注册: " + name);
            }
        }
        this.builtInHandlers = Map.copyOf(registered);
        this.openApiToolProvider = openApiToolProvider;
    }

    public List<AgentToolRegistration> all() {
        return List.copyOf(allByName().values());
    }

    /** NLP 进程内实现的受信任 Tool；不依赖 Console/Redis 配置。 */
    public Map<String, AgentToolRegistration> builtInByName() {
        return builtInHandlers;
    }

    public AgentToolRegistration require(String name) {
        AgentToolRegistration handler = allByName().get(name);
        if (handler == null) {
            throw new IllegalArgumentException("Skill 引用了未注册的 Tool: " + name);
        }
        return handler;
    }

    private Map<String, AgentToolRegistration> allByName() {
        Map<String, AgentToolRegistration> result = new LinkedHashMap<>(builtInHandlers);
        if (openApiToolProvider != null) {
            for (AgentToolRegistration handler : openApiToolProvider.all()) {
                String name = handler.specification().name();
                AgentToolRegistration previous = result.putIfAbsent(name, handler);
                if (previous != null && previous != handler) {
                    throw new IllegalStateException("Tool 重复注册: " + name);
                }
            }
        }
        return result;
    }
}
