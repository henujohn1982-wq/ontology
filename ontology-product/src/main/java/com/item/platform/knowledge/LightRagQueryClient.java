package com.item.platform.knowledge;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.item.platform.common.exception.UpstreamServiceException;
import com.item.platform.common.llm.model.ChatMessage;
import io.opentelemetry.api.GlobalOpenTelemetry;
import io.opentelemetry.api.trace.Span;
import io.opentelemetry.api.trace.StatusCode;
import io.opentelemetry.context.Scope;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.http.client.HttpClientProperties;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import java.net.http.HttpClient;
import java.util.List;

/**
 * 通过 LightRAG 非流式 query 接口生成企业微信知识答案。
 */
@Slf4j
@Component
public class LightRagQueryClient implements QueryClient {

    private static final String NO_RESULT_REPLY =
            "当前知识库没有查询到相关内容，请换一种方式描述问题，或选择其他 workspace 后重试。";
    private static final String USER_ROLE = "user";
    private static final int MIN_QUERY_CODE_POINTS = 3;
    private static final String WORKSPACE_HEADER = "LIGHTRAG-WORKSPACE";
    private static final String WORKSPACE_PATTERN = "[A-Za-z0-9][A-Za-z0-9_-]{0,254}";

    private final RestClient restClient;
    private final LightRagProperties properties;

    /**
     * 创建带有限连接和读取超时的 LightRAG 客户端。
     *
     * @param builder Spring REST 客户端构建器
     * @param properties LightRAG 查询配置
     * @param httpProperties 下游 HTTP 超时配置
     */
    public LightRagQueryClient(RestClient.Builder builder, LightRagProperties properties,
                               HttpClientProperties httpProperties) {
        this.properties = properties;
        HttpClient httpClient = HttpClient.newBuilder()
                .connectTimeout(httpProperties.getConnectTimeout())
                .followRedirects(HttpClient.Redirect.NEVER)
                .build();
        JdkClientHttpRequestFactory requestFactory = new JdkClientHttpRequestFactory(httpClient);
        requestFactory.setReadTimeout(httpProperties.getReadTimeout());
        RestClient.Builder clientBuilder = builder.clone()
                .baseUrl(properties.getBaseUrl().toString())
                .requestFactory(requestFactory)
                .defaultHeader(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                .defaultHeader(HttpHeaders.ACCEPT, MediaType.APPLICATION_JSON_VALUE);
        if (StringUtils.hasText(properties.getApiToken())) {
            clientBuilder.defaultHeader(HttpHeaders.AUTHORIZATION, "Bearer " + properties.getApiToken().trim());
        }
        this.restClient = clientBuilder.build();
    }

    /**
     * 将最后一条用户消息作为检索问题，其余消息作为仅用于生成的对话历史。
     *
     * @param workspace 当前数据集 code
     * @param messages 最后一条为当前问题的有界会话消息
     * @return LightRAG 生成的非空答案
     */
    @Override
    public String query(String workspace, List<ChatMessage> messages) {
        String safeWorkspace = validateWorkspace(workspace);
        CurrentQuery currentQuery = currentQuery(messages);
        List<HistoryMessage> history = boundedHistory(messages, currentQuery.index()).stream()
                .map(message -> new HistoryMessage(message.role(), message.content()))
                .toList();
        QueryRequest request = new QueryRequest(
                currentQuery.content(),
                properties.getMode(),
                properties.getResponseType(),
                history,
                properties.isIncludeReferences(),
                properties.isIncludeChunkContent(),
                false,
                properties.getTopK(),
                properties.getChunkTopK(),
                properties.getMaxEntityTokens(),
                properties.getMaxRelationTokens(),
                properties.getMaxTotalTokens(),
                properties.getUserPrompt(),
                properties.isEnableRerank());
        Span span = GlobalOpenTelemetry.getTracer("com.item.platform.nlp.query")
                .spanBuilder("LightRAG.query · " + safeWorkspace).startSpan();
        span.setAttribute("langfuse.observation.metadata.retrievalSystem", "LightRAG");
        span.setAttribute("langfuse.observation.metadata.workspace", safeWorkspace);
        span.setAttribute("langfuse.observation.metadata.queryMode", properties.getMode());
        try (Scope ignored = span.makeCurrent()) {
            QueryResponse response = restClient.post()
                    .uri("/query")
                    .header(WORKSPACE_HEADER, safeWorkspace)
                    .body(request)
                    .retrieve()
                    .body(QueryResponse.class);
            String answer = answer(response);
            span.setStatus(StatusCode.OK);
            log.info("LightRAG 查询成功, workspace={}, mode={}, queryChars={}, historySize={}, responseTime={}",
                    safeWorkspace, properties.getMode(),
                    currentQuery.content().codePointCount(0, currentQuery.content().length()), history.size(),
                    response == null ? null : response.responseTime());
            return answer;
        } catch (RestClientException exception) {
            markFailure(span, exception);
            throw new UpstreamServiceException("LightRAG HTTP 查询失败", exception);
        } catch (RuntimeException | Error exception) {
            markFailure(span, exception);
            throw exception;
        } finally {
            span.end();
        }
    }

    private static void markFailure(Span span, Throwable failure) {
        span.setStatus(StatusCode.ERROR);
        span.setAttribute("langfuse.observation.level", "ERROR");
        span.setAttribute("error.type", failure.getClass().getName());
    }

    /**
     * 校验由数据集目录产生的 workspace，禁止回退到默认空间。
     */
    private String validateWorkspace(String workspace) {
        String value = workspace == null ? "" : workspace.trim();
        if (!value.matches(WORKSPACE_PATTERN)) {
            throw new UpstreamServiceException("LightRAG workspace 格式不合法");
        }
        return value;
    }

    /**
     * 校验并定位消息列表末尾的当前用户问题。
     *
     * @param messages 有界消息列表
     * @return 当前问题及其位置
     */
    private CurrentQuery currentQuery(List<ChatMessage> messages) {
        if (messages == null || messages.isEmpty()) {
            throw new UpstreamServiceException("LightRAG 查询消息不能为空");
        }
        int currentIndex = messages.size() - 1;
        ChatMessage current = messages.get(currentIndex);
        if (current == null || !USER_ROLE.equals(current.role()) || !StringUtils.hasText(current.content())) {
            throw new UpstreamServiceException("LightRAG 查询必须以非空用户问题结束");
        }
        String content = current.content().trim();
        if (content.codePointCount(0, content.length()) < MIN_QUERY_CODE_POINTS) {
            throw new UpstreamServiceException("LightRAG 查询文本不能少于 3 个字符");
        }
        return new CurrentQuery(currentIndex, content);
    }

    private List<ChatMessage> boundedHistory(List<ChatMessage> messages, int currentIndex) {
        int historySize = Math.min(currentIndex, Math.max(0, properties.getHistoryTurns() * 2));
        return messages.subList(currentIndex - historySize, currentIndex);
    }

    /**
     * 从 LightRAG 响应中读取非空答案。
     *
     * @param response LightRAG 响应
     * @return 去除首尾空白后的答案
     */
    private String answer(QueryResponse response) {
        if (response == null || !StringUtils.hasText(response.response())) {
            throw new UpstreamServiceException("LightRAG 返回结果中没有有效答案");
        }
        String answer = response.response().trim();
        if (isNoResultAnswer(answer)) {
            log.info("LightRAG 未查询到相关内容，返回统一提示");
            return NO_RESULT_REPLY;
        }
        return answer;
    }

    private boolean isNoResultAnswer(String answer) {
        String normalized = answer.replaceAll("\\s+", "");
        return normalized.contains("没有足够信息")
                || normalized.contains("没有查询到相关")
                || normalized.contains("未查询到相关")
                || normalized.contains("没有找到相关")
                || normalized.contains("未找到相关")
                || normalized.contains("当前上下文中没有")
                || normalized.contains("知识库中没有查询到")
                || normalized.contains("没有相关信息")
                || normalized.contains("[no-context]")
                || normalized.contains("sorryimnotabletoprovideananswertothatquestion");
    }

    /**
     * 当前检索问题及其在消息列表中的位置。
     *
     * @param index 消息位置
     * @param content 问题正文
     */
    private record CurrentQuery(int index, String content) {
    }

    /**
     * LightRAG 会话历史消息。
     *
     * @param role 消息角色
     * @param content 消息正文
     */
    private record HistoryMessage(String role, String content) {
    }

    /**
     * LightRAG 非流式查询请求。
     */
    private record QueryRequest(
            String query,
            String mode,
            @JsonProperty("response_type") String responseType,
            @JsonProperty("conversation_history") List<HistoryMessage> conversationHistory,
            @JsonProperty("include_references") boolean includeReferences,
            @JsonProperty("include_chunk_content") boolean includeChunkContent,
            boolean stream,
            @JsonProperty("top_k") int topK,
            @JsonProperty("chunk_top_k") int chunkTopK,
            @JsonProperty("max_entity_tokens") int maxEntityTokens,
            @JsonProperty("max_relation_tokens") int maxRelationTokens,
            @JsonProperty("max_total_tokens") int maxTotalTokens,
            @JsonProperty("user_prompt") String userPrompt,
            @JsonProperty("enable_rerank") boolean enableRerank) {
    }

    /**
     * LightRAG 非流式查询响应。
     *
     * @param response 最终答案
     * @param responseTime 服务端总耗时
     */
    @JsonIgnoreProperties(ignoreUnknown = true)
    private record QueryResponse(
            String response,
            @JsonProperty("response_time") Double responseTime) {
    }
}
