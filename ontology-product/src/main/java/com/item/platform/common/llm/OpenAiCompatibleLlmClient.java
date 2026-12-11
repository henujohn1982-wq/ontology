package com.item.platform.common.llm;

import com.item.platform.common.exception.UpstreamServiceException;
import com.item.platform.common.llm.model.AgentMessage;
import com.item.platform.common.llm.model.ChatMessage;
import com.item.platform.common.llm.model.ToolDefinition;
import dev.langchain4j.agent.tool.ToolExecutionRequest;
import dev.langchain4j.agent.tool.ToolSpecification;
import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.data.message.SystemMessage;
import dev.langchain4j.data.message.ToolExecutionResultMessage;
import dev.langchain4j.data.message.UserMessage;
import dev.langchain4j.model.chat.ChatLanguageModel;
import dev.langchain4j.model.openai.OpenAiChatModel;
import dev.langchain4j.model.output.Response;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.http.client.HttpClientProperties;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 使用 LangChain4j OpenAI 适配器调用兼容 Chat Completions 的模型。 */
@Slf4j
public class OpenAiCompatibleLlmClient implements LlmClient, ToolCallingLlmClient {

    private final ChatLanguageModel chatModel;
    private final LlmProperties properties;

    public OpenAiCompatibleLlmClient(LlmProperties properties) {
        this.properties = properties;
        this.chatModel = OpenAiChatModel.builder()
                .baseUrl(properties.getBaseUrl().toString())
                .apiKey(properties.getApiKey())
                .modelName(properties.getModel())
                .temperature(properties.getTemperature())
                .maxCompletionTokens(properties.getMaxTokens())
                // ai-gateway 的 trackId 是单次网关 HTTP 请求标识，每次调用动态生成。
//                .customHeaders(Map.of(TrackingOpenAiClientBuilderFactory.TRACKING_HEADER, "true"))
                .build();
    }

    /** Compatibility constructor for existing callers; LangChain4j owns HTTP settings now. */
    public OpenAiCompatibleLlmClient(org.springframework.web.client.RestClient.Builder ignoredBuilder,
                                     LlmProperties properties, HttpClientProperties ignoredHttpProperties) {
        this(properties);
    }

    @Override
    public String chat(String skillPrompt, List<ChatMessage> messages) {
        try {
            List<dev.langchain4j.data.message.ChatMessage> nativeMessages = new ArrayList<>();
            nativeMessages.add(SystemMessage.from(systemPrompt(skillPrompt)));
            for (ChatMessage message : messages) {
                nativeMessages.add(toNativeTextMessage(message));
            }
            Response<AiMessage> response = LlmInvocationTracing.invoke(nativeMessages, () -> chatModel.generate(nativeMessages));
            AiMessage answer = response.content();
            if (answer == null || answer.text() == null || answer.text().trim().isEmpty()) {
                throw new UpstreamServiceException("LLM 返回结果中没有有效回答");
            }
            return answer.text().trim();
        } catch (UpstreamServiceException exception) {
            throw exception;
        } catch (RuntimeException exception) {
            throw new UpstreamServiceException("LLM HTTP 调用失败", exception);
        }
    }

    @Override
    public LlmTurn complete(String systemPrompt, List<AgentMessage> messages, List<?> tools) {
        try {
            List<dev.langchain4j.data.message.ChatMessage> nativeMessages = new ArrayList<>();
            nativeMessages.add(SystemMessage.from(systemPrompt));
            for (AgentMessage message : messages) {
                nativeMessages.add(toNativeMessage(message));
            }
            List<ToolSpecification> specifications = tools.stream()
                    .map(tool -> tool instanceof ToolSpecification specification
                            ? specification : toNativeTool((ToolDefinition) tool))
                    .toList();
            Response<AiMessage> response = LlmInvocationTracing.invoke(nativeMessages, () -> chatModel.generate(nativeMessages, specifications));
            AiMessage message = response.content();
            if (message == null) {
                throw new UpstreamServiceException("LLM 返回结果中没有有效消息");
            }
            List<dev.langchain4j.agent.tool.ToolExecutionRequest> calls = message.toolExecutionRequests() == null
                    ? List.of() : message.toolExecutionRequests();
            if (calls.isEmpty() && (message.text() == null || message.text().trim().isEmpty())) {
                throw new UpstreamServiceException("LLM 返回结果中没有文本或工具调用");
            }
            return new LlmTurn(message.text() == null ? null : message.text().trim(), calls);
        } catch (UpstreamServiceException exception) {
            log.error("LLM Tool Calling 调用失败 UpstreamServiceException",exception);
            throw exception;
        } catch (RuntimeException exception) {
            log.error("LLM Tool Calling 调用失败 RuntimeException",exception);
            throw new UpstreamServiceException("LLM Tool Calling 调用失败", exception);
        }
    }

    private dev.langchain4j.data.message.ChatMessage toNativeTextMessage(ChatMessage message) {
        if ("assistant".equalsIgnoreCase(message.role())) {
            return AiMessage.from(message.content());
        }
        return UserMessage.from(message.content());
    }

    private dev.langchain4j.data.message.ChatMessage toNativeMessage(AgentMessage message) {
        if (message.toolCalls() != null && !message.toolCalls().isEmpty()) {
            List<ToolExecutionRequest> requests = message.toolCalls().stream()
                    .map(call -> ToolExecutionRequest.builder()
                            .id(call.id()).name(call.name()).arguments(call.arguments()).build())
                    .toList();
            if (message.content() == null || message.content().trim().isEmpty()) {
                return AiMessage.from(requests);
            }
            return AiMessage.from(message.content(), requests);
        }
        if ("tool".equalsIgnoreCase(message.role())) {
            return ToolExecutionResultMessage.from(
                    message.toolCallId(), message.name(), message.content());
        }
        if ("system".equalsIgnoreCase(message.role())) {
            return SystemMessage.from(message.content());
        }
        if ("assistant".equalsIgnoreCase(message.role())) {
            return AiMessage.from(message.content());
        }
        return UserMessage.from(message.content());
    }

    private ToolSpecification toNativeTool(ToolDefinition definition) {
        Map<String, dev.langchain4j.model.chat.request.json.JsonSchemaElement> properties = new LinkedHashMap<>();
        Object rawProperties = definition.parameters().get("properties");
        if (rawProperties instanceof Map<?, ?> propertyMap) {
            propertyMap.forEach((name, schema) -> properties.put(String.valueOf(name), toSchema(schema)));
        }
        Object rawRequired = definition.parameters().get("required");
        List<String> required = rawRequired instanceof List<?> list
                ? list.stream().map(String::valueOf).toList() : List.of();
        dev.langchain4j.model.chat.request.json.JsonObjectSchema schema =
                dev.langchain4j.model.chat.request.json.JsonObjectSchema.builder()
                        .properties(properties).required(required).additionalProperties(false).build();
        return ToolSpecification.builder()
                .name(definition.name())
                .description(definition.description())
                .parameters(schema)
                .build();
    }

    private dev.langchain4j.model.chat.request.json.JsonSchemaElement toSchema(Object raw) {
        if (!(raw instanceof Map<?, ?> map)) {
            return dev.langchain4j.model.chat.request.json.JsonStringSchema.builder().build();
        }
        String type = String.valueOf(map.get("type"));
        String description = map.get("description") == null ? null : String.valueOf(map.get("description"));
        if ("integer".equals(type)) {
            return dev.langchain4j.model.chat.request.json.JsonIntegerSchema.builder().description(description).build();
        }
        if ("number".equals(type)) {
            return dev.langchain4j.model.chat.request.json.JsonNumberSchema.builder().description(description).build();
        }
        if ("boolean".equals(type)) {
            return dev.langchain4j.model.chat.request.json.JsonBooleanSchema.builder().description(description).build();
        }
        return dev.langchain4j.model.chat.request.json.JsonStringSchema.builder().description(description).build();
    }

    private String systemPrompt(String skillPrompt) {
        StringBuilder sb = new StringBuilder();
        LocalDateTime now = LocalDateTime.now();
        String dayOfWeekChinese = switch (now.getDayOfWeek()) {
            case MONDAY -> "星期一";
            case TUESDAY -> "星期二";
            case WEDNESDAY -> "星期三";
            case THURSDAY -> "星期四";
            case FRIDAY -> "星期五";
            case SATURDAY -> "星期六";
            case SUNDAY -> "星期日";
        };
        LocalDate today = now.toLocalDate();

        sb.append("当前系统时间：")
                .append(now.format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")))
                .append(" (").append(dayOfWeekChinese).append(")\n")
                .append("【工具时间参数调用规范（极其重要：必须严格遵守）】：\n")
                .append("1. 调用工具的时间参数（如 from, to, start, end），必须直接传入标准日期字符串（格式 yyyy-MM-dd，如 \"").append(today).append("\"），【严禁自行推算或传入13位毫秒时间戳数字】！后台工具会自动精准转换为 UTC 毫秒时间戳。\n")
                .append("2. 相对日期参考：\n")
                .append("   - 今天: \"").append(today).append("\"\n")
                .append("   - 昨天: \"").append(today.minusDays(1)).append("\"\n")
                .append("   - 前天: \"").append(today.minusDays(2)).append("\"\n")
                .append("   - 最近3天范围: from=\"").append(today.minusDays(2)).append("\", to=\"").append(today).append("\"\n")
                .append("   - 最近7天范围: from=\"").append(today.minusDays(6)).append("\", to=\"").append(today).append("\"\n")
                .append("3. 用户指定具体日期时（如查询 2026-08-30 至 2026-09-01）：直接传 from=\"2026-08-30\", to=\"2026-09-01\"。\n\n");

        if (skillPrompt == null || skillPrompt.trim().isEmpty()) {
            sb.append(properties.getSystemPrompt());
            return sb.toString();
        }
        sb.append(properties.getSystemPrompt()).append("\n\n请严格遵守以下 Skill SOP：\n").append(skillPrompt.trim());
        return sb.toString();
    }
}
