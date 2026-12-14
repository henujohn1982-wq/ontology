package com.item.platform.agent.tool;

import com.item.platform.agent.model.ToolRegistration;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 保存 NLP 工程中预先实现及动态加载的 LangChain4j Tools。 */
@Component
public class ToolRegistry {

    private final Map<String, ToolRegistration> builtInHandlers;
    private final OpenApiToolProvider openApiToolProvider;

    public ToolRegistry(List<ToolRegistration> handlers) {
        this(handlers, null);
    }

    @Autowired
    public ToolRegistry(List<ToolRegistration> handlers, OpenApiToolProvider openApiToolProvider) {
        Map<String, ToolRegistration> registered = new LinkedHashMap<>();
        for (ToolRegistration handler : handlers) {
            String name = handler.specification().name();
            if (registered.putIfAbsent(name, handler) != null) {
                throw new IllegalStateException("Tool 重复注册: " + name);
            }
        }
        this.builtInHandlers = Map.copyOf(registered);
        this.openApiToolProvider = openApiToolProvider;
    }

    public List<ToolRegistration> all() {
        return List.copyOf(allByName().values());
    }

    /** NLP 进程内实现的受信任 Tool；不依赖 Console/Redis 配置。 */
    public Map<String, ToolRegistration> builtInByName() {
        return builtInHandlers;
    }

    public ToolRegistration require(String name) {
        ToolRegistration handler = allByName().get(name);
        if (handler == null) {
            throw new IllegalArgumentException("Skill 引用了未注册的 Tool: " + name);
        }
        return handler;
    }

    private Map<String, ToolRegistration> allByName() {
        Map<String, ToolRegistration> result = new LinkedHashMap<>(builtInHandlers);
        if (openApiToolProvider != null) {
            for (ToolRegistration handler : openApiToolProvider.all()) {
                String name = handler.specification().name();
                ToolRegistration previous = result.putIfAbsent(name, handler);
                if (previous != null && previous != handler) {
                    throw new IllegalStateException("Tool 重复注册: " + name);
                }
            }
        }
        return result;
    }
}
