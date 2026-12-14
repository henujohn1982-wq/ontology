package com.item.platform.agent.tool;

import com.item.platform.agent.meta.ApiOperationMetadata;
import dev.langchain4j.agent.tool.ToolExecutionRequest;
import dev.langchain4j.agent.tool.ToolSpecification;
import dev.langchain4j.model.chat.request.json.JsonObjectSchema;
import dev.langchain4j.model.chat.request.json.JsonSchemaElement;
import dev.langchain4j.model.chat.request.json.JsonStringSchema;
import dev.langchain4j.service.tool.ToolExecutor;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.Operation;
import io.swagger.v3.oas.models.media.*;
import io.swagger.v3.oas.models.parameters.Parameter;
import io.swagger.v3.parser.OpenAPIV3Parser;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.web.client.RestClient;
import org.springframework.web.reactive.function.client.WebClient;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/**
 * OpenApiToolFactory - 单例工厂类
 * 负责解析 OpenAPI 规范并动态构建 LangChain4j ToolSpecification 与 ToolExecutor 映射，
 * 使用双重检查锁定（DCL）保证线程安全的单例初始化。
 */
@Slf4j
public class OpenApiToolFactory {

    /** volatile 保证多线程下实例可见性，防止指令重排序导致拿到未完全初始化的对象 */
    private static volatile OpenApiToolFactory instance;
    private final WebClient webClient = WebClient.builder().build();
    private final RestClient restClient = createRestClient();

    private static RestClient createRestClient() {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(Duration.ofSeconds(15));
        factory.setReadTimeout(Duration.ofSeconds(600));
        return RestClient.builder().requestFactory(factory).build();
    }
    private final Map<String, ApiOperationMetadata> operationRegistry = new ConcurrentHashMap<>();

    /**
     * 解析结果缓存：key 为 swaggerJson 内容的 MD5，value 为对应的 ToolSpec->Executor 映射。
     * 相同 swagger 内容重复调用时直接返回缓存，避免重复解析。
     * 使用 ConcurrentHashMap 保证多线程读写安全。
     */
    private final Map<String, Map<ToolSpecification, ToolExecutor>> parseCache = new ConcurrentHashMap<>();

    /** 私有构造器，禁止外部直接实例化 */
    private OpenApiToolFactory() {}

    /**
     * 获取 OpenApiToolFactory 单例实例
     * 双重检查锁定，兼顾懒加载与线程安全
     *
     * @return OpenApiToolFactory 全局唯一实例
     */
    public static OpenApiToolFactory getInstance() {
        if (instance == null) {
            synchronized (OpenApiToolFactory.class) {
                if (instance == null) {
                    log.info("初始化 OpenApiToolFactory 单例");
                    instance = new OpenApiToolFactory();
                }
            }
        }
        return instance;
    }

    /**
     * 1. 通过 WebClient 从远程微服务拉取 OpenAPI JSON 并解析为 Tool 映射表
     *
     * @param apiDocsUrl 远程 OpenAPI 端点，如 "http://localhost:8081/v3/api-docs"
     * @param serviceBaseUrl 远程微服务根地址，如 "http://localhost:8081"
     */
    public Map<ToolSpecification, ToolExecutor> loadToolsFromRemoteService(String apiDocsUrl, String serviceBaseUrl)  throws  RuntimeException{
       log.info("--> 正在通过 WebClient 拉取远程 OpenAPI 文档: " + apiDocsUrl);

        // 使用 WebClient 同步/异步拉取 JSON 字符串
        String swaggerJson = webClient.get()
                .uri(apiDocsUrl)
                .retrieve()
                .bodyToMono(String.class)
                .block(); // 在启动/装载阶段可阻塞获取

        if (swaggerJson == null || swaggerJson.isBlank()) {
            throw new RuntimeException("拉取 OpenAPI 文档失败，返回为空");
        }

        return parseOpenApi(swaggerJson, serviceBaseUrl);
    }
    public String execute(ToolExecutionRequest request,Map<ToolSpecification, ToolExecutor> dynamicToolsMap){
        // 寻址对应的 ToolExecutor 动态发起 HTTP 转发
        try {
            ToolSpecification matchedSpec = dynamicToolsMap.keySet().stream()
                    .filter(s -> s.name().equals(request.name()))
                    .findFirst().orElseThrow();
            ToolExecutor executor = dynamicToolsMap.get(matchedSpec);
            String result = ToolExecutionTracing.execute(
                    request, null, null, () -> executor.execute(request, null));
            return result;
        } catch (RuntimeException e) {
            log.error(e.getMessage(),e);
        }
        return null;
    }
    /**
     * 解析 OpenAPI JSON 字符串并构建 (ToolSpecification -> ToolExecutor) 映射。
     * 以 swaggerJson 内容的 MD5 + serviceBaseUrl 作为缓存 key，
     * 相同内容重复调用时直接返回缓存结果，避免重复解析。
     *
     * @param swaggerJson    OpenAPI JSON 字符串
     * @param serviceBaseUrl 微服务基础 URL
     * @return ToolSpecification 到 ToolExecutor 的映射
     */
    public Map<ToolSpecification, ToolExecutor> parseOpenApi(String swaggerJson, String serviceBaseUrl) {
        // 计算缓存 key：MD5(swaggerJson) + "|" + serviceBaseUrl
        String cacheKey = md5(swaggerJson) + "|" + serviceBaseUrl;

        // 命中缓存直接返回，避免重复解析
        Map<ToolSpecification, ToolExecutor> cached = parseCache.get(cacheKey);
        if (cached != null) {
            log.debug("parseOpenApi 命中缓存，cacheKey={}", cacheKey);
            return cached;
        }

        log.info("parseOpenApi 未命中缓存，开始解析，cacheKey={}", cacheKey);
        OpenAPI openAPI = new OpenAPIV3Parser().readContents(swaggerJson).getOpenAPI();
        Map<ToolSpecification, ToolExecutor> toolMap = new HashMap<>();

        if (openAPI == null || openAPI.getPaths() == null) {
            return toolMap;
        }

        openAPI.getPaths().forEach((path, pathItem) -> {
            processOperation(path, "GET", pathItem.getGet(), serviceBaseUrl, toolMap);
            processOperation(path, "POST", pathItem.getPost(), serviceBaseUrl, toolMap);
            processOperation(path, "PUT", pathItem.getPut(), serviceBaseUrl, toolMap);
            processOperation(path, "DELETE", pathItem.getDelete(), serviceBaseUrl, toolMap);
        });

        // 将解析结果写入缓存（putIfAbsent 防止并发下重复写入）
        parseCache.putIfAbsent(cacheKey, toolMap);
        log.info("parseOpenApi 解析完成并已缓存，共 {} 个 Tool，cacheKey={}", toolMap.size(), cacheKey);
        return parseCache.get(cacheKey);
    }

    /**
     * 主动失效指定 swaggerJson + serviceBaseUrl 对应的缓存。
     * 当 swagger 文档发生变更时调用，强制下次重新解析。
     *
     * @param swaggerJson    OpenAPI JSON 字符串
     * @param serviceBaseUrl 微服务基础 URL
     */
    public void invalidateCache(String swaggerJson, String serviceBaseUrl) {
        String cacheKey = md5(swaggerJson) + "|" + serviceBaseUrl;
        parseCache.remove(cacheKey);
        log.info("parseOpenApi 缓存已失效，cacheKey={}", cacheKey);
    }

    /**
     * 清空全部解析缓存。
     */
    public void clearAllCache() {
        parseCache.clear();
        log.info("parseOpenApi 全部缓存已清空");
    }

    /**
     * 计算字符串的 MD5 十六进制摘要，用于生成稳定且紧凑的缓存 key。
     *
     * @param input 输入字符串
     * @return 32 位十六进制 MD5 字符串
     */
    private String md5(String input) {
        try {
            MessageDigest md = MessageDigest.getInstance("MD5");
            byte[] digest = md.digest(input.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder(32);
            for (byte b : digest) {
                sb.append(String.format("%02x", b));
            }
            return sb.toString();
        } catch (NoSuchAlgorithmException e) {
            // MD5 在所有 JVM 实现中均存在，此分支理论上不会触发
            log.warn("MD5 算法不可用，降级使用 hashCode 作为缓存 key");
            return String.valueOf(input.hashCode());
        }
    }

    private void processOperation(String path, String method, Operation operation,
                                  String baseUrl, Map<ToolSpecification, ToolExecutor> toolMap) {
        if (operation == null) return;

        // 统一提取 toolName (优先取 operationId，若无则由 path 拼接)
        String toolName = operation.getOperationId() != null ?
                operation.getOperationId() : (method.toLowerCase() + path.replace("/", "_"));

        // 1. 注册 HTTP 路由元数据
        Map<String, JsonSchemaElement> properties = new HashMap<>();
        List<String> requiredParams = new ArrayList<>();

        // 2. 动态构建 JsonSchemaParameters
        if (operation.getParameters() != null) {
            for (Parameter p : operation.getParameters()) {
                properties.put(p.getName(), toJsonSchema(p.getSchema(), p.getDescription()));
                if (Boolean.TRUE.equals(p.getRequired())) {
                    requiredParams.add(p.getName());
                }
            }
        }

        if (operation.getRequestBody() != null && operation.getRequestBody().getContent() != null) {
            MediaType mediaType = operation.getRequestBody().getContent().get("application/json");
            if (mediaType == null) {
                mediaType = operation.getRequestBody().getContent().values().stream().findFirst().orElse(null);
            }
            if (mediaType != null && mediaType.getSchema() != null) {
                Schema<?> bodySchema = mediaType.getSchema();
                if (bodySchema.getProperties() != null) {
                    bodySchema.getProperties().forEach((name, schema) ->
                            properties.put(name, toJsonSchema((Schema<?>) schema, null)));
                }
                if (bodySchema.getRequired() != null) {
                    requiredParams.addAll(bodySchema.getRequired());
                }
            }
        }

        operationRegistry.put(toolName, new ApiOperationMetadata(path, method, baseUrl,
                List.copyOf(requiredParams)));

        JsonObjectSchema parametersSchema = JsonObjectSchema.builder()
                .properties(properties)
                .required(requiredParams)
                .build();

        // 3. 构建 LangChain4j ToolSpecification
        ToolSpecification toolSpec = ToolSpecification.builder()
                .name(toolName)
                .description(operation.getSummary() != null ? operation.getSummary() : operation.getDescription())
                .parameters(parametersSchema)
                .build();

        // 4. 实现动态 HTTP 转发 Executor
        ToolExecutor toolExecutor = (toolExecutionRequest, memoryId) ->
                executeDynamicHttpRequest(toolExecutionRequest);

        toolMap.put(toolSpec, toolExecutor);
    }

    private JsonSchemaElement toJsonSchema(Schema<?> schema, String description) {
        if (schema == null) {
            return JsonStringSchema.builder().description(description).build();
        }
        String type = schema.getType();
        if (schema.getEnum() != null && !schema.getEnum().isEmpty()) {
            return dev.langchain4j.model.chat.request.json.JsonEnumSchema.builder()
                    .enumValues(schema.getEnum().stream().map(String::valueOf).toList())
                    .description(description).build();
        }
        if (schema instanceof IntegerSchema || "integer".equals(type)) {
            return dev.langchain4j.model.chat.request.json.JsonIntegerSchema.builder()
                    .description(description).build();
        }
        if (schema instanceof NumberSchema || "number".equals(type)) {
            return dev.langchain4j.model.chat.request.json.JsonNumberSchema.builder()
                    .description(description).build();
        }
        if (schema instanceof BooleanSchema || "boolean".equals(type)) {
            return dev.langchain4j.model.chat.request.json.JsonBooleanSchema.builder()
                    .description(description).build();
        }
        if (schema instanceof ArraySchema || "array".equals(type)) {
            return dev.langchain4j.model.chat.request.json.JsonArraySchema.builder()
                    .description(description)
                    .items(toJsonSchema(schema instanceof ArraySchema ? ((ArraySchema) schema).getItems() : null, null)).build();
        }
        if (schema instanceof ObjectSchema || schema instanceof ComposedSchema || "object".equals(type)) {
            Map<String, JsonSchemaElement> properties = new HashMap<>();
            if (schema.getProperties() != null) {
                schema.getProperties().forEach((name, value) ->
                        properties.put(name, toJsonSchema((Schema<?>) value, null)));
            }
            return JsonObjectSchema.builder().description(description).properties(properties)
                    .required(schema.getRequired() == null ? List.of() : schema.getRequired())
                    .additionalProperties(false).build();
        }
        return JsonStringSchema.builder().description(description).build();
    }

    /**
     * 捕获 LLM 传参并向微服务发起实际 HTTP 请求
     */
    private String executeDynamicHttpRequest(ToolExecutionRequest request) {
        String toolName = request.name();
        ApiOperationMetadata metadata = operationRegistry.get(toolName);

        if (metadata == null) {
            return "{\"error\": \"未找到对应 API 路由信息: " + toolName + "\"}";
        }

        // 解析 LLM 给出的 JSON 参数 (转换为 Map)
        Map<String, Object> args = parseJsonArgs(request.arguments());
        for (String required : metadata.requiredParameters()) {
            if (!args.containsKey(required) || args.get(required) == null
                    || String.valueOf(args.get(required)).isBlank()) {
                return "{\"error\":\"缺少必填参数: " + required + "\"}";
            }
        }

        String targetUrl = metadata.baseUrl() + metadata.path();

        try {
            if ("GET".equalsIgnoreCase(metadata.httpMethod())) {
                // 处理 Path & Query 参数拼接
                for (Map.Entry<String, Object> entry : args.entrySet()) {
                    if (targetUrl.contains("{" + entry.getKey() + "}")) {
                        targetUrl = targetUrl.replace("{" + entry.getKey() + "}", entry.getValue().toString());
                    } else {
                        targetUrl += (targetUrl.contains("?") ? "&" : "?") + entry.getKey() + "=" + entry.getValue();
                    }
                }
                return restClient.get().uri(targetUrl).retrieve().body(String.class);

            } else if ("POST".equalsIgnoreCase(metadata.httpMethod())) {
                return restClient.post().uri(targetUrl).body(args).retrieve().body(String.class);
            }
            return "{\"error\": \"暂不支持的 HTTP Method: " + metadata.httpMethod() + "\"}";

        } catch (Exception e) {
            return String.format("{\"error\": \"调用微服务失败 [%s]: %s\"}", targetUrl, e.getMessage());
        }
    }

    private Map<String, Object> parseJsonArgs(String jsonArgs) {
        // 使用 Jackson 工具包将 String 转化为 Map
        try {
            return new com.fasterxml.jackson.databind.ObjectMapper().readValue(jsonArgs, Map.class);
        } catch (Exception e) {
            return Collections.emptyMap();
        }
    }
}
