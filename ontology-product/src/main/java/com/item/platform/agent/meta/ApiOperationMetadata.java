package com.item.platform.agent.meta;

import java.util.List;

/**
 * API 操作元数据，存储从 OpenAPI 规范中解析出的路由信息。
 * 用于在 LLM 调用 Tool 时找到对应的 HTTP 请求配置。
 *
 * @param path       API 路径，如 "/api/v1/orders/{orderId}"
 * @param httpMethod HTTP 方法，如 GET, POST, PUT, DELETE
 * @param baseUrl    微服务基础 URL，如 "http://order-service:8080"
 */
public record ApiOperationMetadata(
        String path,
        String httpMethod,
        String baseUrl,
        List<String> requiredParameters
) {

    /**
     * 获取完整的请求 URL
     */
    public String getFullUrl() {
        return baseUrl + path;
    }

    /**
     * 判断是否为 GET 请求
     */
    public boolean isGet() {
        return "GET".equalsIgnoreCase(httpMethod);
    }

    /**
     * 判断是否为 POST 请求
     */
    public boolean isPost() {
        return "POST".equalsIgnoreCase(httpMethod);
    }

    /**
     * 判断是否为 PUT 请求
     */
    public boolean isPut() {
        return "PUT".equalsIgnoreCase(httpMethod);
    }

    /**
     * 判断是否为 DELETE 请求
     */
    public boolean isDelete() {
        return "DELETE".equalsIgnoreCase(httpMethod);
    }
}
