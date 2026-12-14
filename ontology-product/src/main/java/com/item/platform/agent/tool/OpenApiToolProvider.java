package com.item.platform.agent.tool;

import com.item.platform.agent.model.ToolRegistration;
import dev.langchain4j.agent.tool.ToolSpecification;
import dev.langchain4j.service.tool.ToolExecutor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** 将受信任 OpenAPI 服务生成的工具适配为 ToolRegistration。 */
@Slf4j
@Component
public class OpenApiToolProvider {

    private final OpenApiToolProperties properties;
    private volatile List<ToolRegistration> handlers;
    private volatile boolean loaded;

    public OpenApiToolProvider(OpenApiToolProperties properties) {
        this.properties = properties;
        this.handlers = List.of();
        this.loaded = false;
    }

    private synchronized void loadIfNecessary() {
        if (loaded) {
            return;
        }
        OpenApiToolFactory factory = OpenApiToolFactory.getInstance();
        List<ToolRegistration> loadedHandlers = new ArrayList<>();
        for (OpenApiToolProperties.Service service : properties.getServices()) {
            if (service.getApiDocsUrl() == null || service.getBaseUrl() == null) {
                log.warn("跳过不完整的 OpenAPI 服务配置, code={}", service.getCode());
                continue;
            }
            try {
                Map<ToolSpecification, ToolExecutor> tools =
                        factory.loadToolsFromRemoteService(service.getApiDocsUrl(), service.getBaseUrl());
                for (Map.Entry<ToolSpecification, ToolExecutor> entry : tools.entrySet()) {
                    loadedHandlers.add(new DynamicOpenApiTool(entry.getKey(), entry.getValue(), service.getCode()));
                }
                log.info("OpenAPI 工具服务加载完成, code={}, toolCount={}", service.getCode(), tools.size());
            } catch (RuntimeException exception) {
                log.error("OpenAPI 工具服务加载失败，跳过该服务, code={}, reason={}",
                        service.getCode(), exception.getMessage(), exception);
            }
        }
        this.handlers = List.copyOf(loadedHandlers);
        this.loaded = true;
        log.info("OpenAPI 动态工具初始化完成, toolCount={}, toolNames={}", handlers.size(),
        handlers.stream().map(handler -> handler.specification().name()).toList());
    }

    public List<ToolRegistration> all() {
        loadIfNecessary();
        return handlers;
    }

    private record DynamicOpenApiTool(
            ToolSpecification specification,
            ToolExecutor executor,
            String serviceCode) implements ToolRegistration {
        @Override
        public ToolSpecification specification() {
            return specification;
        }

        @Override
        public ToolExecutor executor() {
            return (request, memoryId) -> {
                log.info("执行动态 OpenAPI Tool, serviceCode={}, toolName={}, argumentChars={}",
                        serviceCode, specification.name(),
                        request.arguments() == null ? 0 : request.arguments().length());
                return executor.execute(request, memoryId);
            };
        }
    }
}
