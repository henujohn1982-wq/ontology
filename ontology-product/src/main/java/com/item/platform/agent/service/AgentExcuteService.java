package com.item.platform.agent.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.item.platform.common.llm.LlmTurn;
import com.item.platform.common.llm.ToolCallingLlmClient;
import com.item.platform.common.llm.model.AgentMessage;
import dev.langchain4j.agent.tool.ToolExecutionRequest;
import dev.langchain4j.agent.tool.ToolSpecification;
import dev.langchain4j.model.chat.request.json.*;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Slf4j
@Service
public class AgentExcuteService {
    private final ObjectMapper objectMapper = new ObjectMapper();
    @Autowired
    private ToolCallingLlmClient llmClient;


    /**
     * 在显示工作流表单之前，从用户的原始请求中提取值。
     * 此调用仅生成表单默认值；它从不执行或启动工作流。
     */
    private Map<String, Object> extractWorkflowInitialValues(String systemPrompt,List<AgentMessage> messages,
                                                             Map<String, Object> schema) {
        if (llmClient == null || !hasRenderableFormFields(schema)) return schema;
        try {
            ToolSpecification extractionTool = workflowExtractionTool(schema);
            String prompt = (StringUtils.hasText(systemPrompt) ? systemPrompt : "")
                    + "\n\nWorkflow form prefill rules:\n"
                    + "Call workflow_start exactly once to extract only values explicitly stated by the user. "
                    + "Do not invent or infer missing values. Omit fields that are not present in the user's request. "
                    + "The call is for form prefilling only; do not describe or execute the workflow.";
            LlmTurn turn = llmClient.complete(prompt, messages, List.of(extractionTool));
            if (turn == null || turn.toolCalls() == null || turn.toolCalls().isEmpty()) return schema;
            ToolExecutionRequest call = turn.toolCalls().get(0);
            if (!"workflow_start".equals(call.name())) return schema;
            Map<String, Object> enriched = withExtractedInitialValues(schema, call.arguments());
            log.info("Workflow form initial values extracted, fieldCount={}, valueCount={}",
                    fieldCount(schema), initialValueCount(enriched));
            return enriched;
        } catch (RuntimeException exception) {
            // Prefill must never prevent the user from opening or submitting the form.
            log.warn("Workflow form initial value extraction skipped: {}", exception.getMessage());
            return schema;
        }
    }
    /** 只有存在可填写字段时才暂停等待表单；否则交回 Graph 条件路由继续。 */
    private  boolean hasRenderableFormFields(Map<String, Object> schema) {
        if (schema == null || schema.isEmpty()) return false;
        Object fields = schema.get("fields");
        if (!(fields instanceof List<?> list) || list.isEmpty()) return false;
        return list.stream().anyMatch(item -> item instanceof Map<?, ?> field
                && StringUtils.hasText(field.get("name") == null ? null : field.get("name").toString()));
    }
    private ToolSpecification workflowExtractionTool(Map<String, Object> schema) {
        Map<String, JsonSchemaElement> properties = new LinkedHashMap<>();
        Object fieldsValue = schema.get("fields");
        if (fieldsValue instanceof List<?>) {
            for (Object item : (List<?>) fieldsValue) {
                if (!(item instanceof Map<?, ?>)) continue;
                Map<?, ?> field = (Map<?, ?>) item;
                Object nameValue = field.get("name");
                if (nameValue == null) continue;
                String name = String.valueOf(nameValue);
                String label = field.get("label") == null ? name : String.valueOf(field.get("label"));
                String type = field.get("type") == null ? "string" : String.valueOf(field.get("type"));
                properties.put(name, extractionProperty(type, label));
            }
        }
        JsonObjectSchema parameters = JsonObjectSchema.builder()
                .properties(properties)
                .additionalProperties(false)
                .build();
        return ToolSpecification.builder()
                .name("workflow_start")
                .description("Extract values explicitly provided by the user for the workflow form")
                .parameters(parameters)
                .build();
    }
    private JsonSchemaElement extractionProperty(String type, String label) {
        String description = "Form field: " + label;
        if ("integer".equalsIgnoreCase(type)) {
            return JsonIntegerSchema.builder().description(description).build();
        }
        if ("number".equalsIgnoreCase(type)) {
            return JsonNumberSchema.builder().description(description).build();
        }
        if ("boolean".equalsIgnoreCase(type)) {
            return JsonBooleanSchema.builder().description(description).build();
        }
        return JsonStringSchema.builder().description(description).build();
    }
    /**
     * 仅保留此表单声明的值，并让用户更正不确定的提取。
     */
    private Map<String, Object> withExtractedInitialValues(Map<String, Object> schema, String argumentsJson) {
        Map<String, Object> result = new LinkedHashMap<>(schema);
        Map<String, Object> extracted = parseObject(argumentsJson);
        if (extracted.isEmpty()) return result;

        Map<String, Object> initialValues = new LinkedHashMap<>();
        Object fieldsValue = schema.get("fields");
        if (fieldsValue instanceof List) {
            for (Object item : (List<?>) fieldsValue) {
                if (!(item instanceof Map)) continue;
                Map<?, ?> field = (Map<?, ?>) item;
                Object nameValue = field.get("name");
                if (nameValue == null) continue;
                String name = String.valueOf(nameValue);
                if (!extracted.containsKey(name) || extracted.get(name) == null) continue;
                initialValues.put(name, formInitialValue(extracted.get(name), field.get("type")));
            }
        }
        if (!initialValues.isEmpty()) result.put("initialValues", initialValues);
        return result;
    }
    private Object formInitialValue(Object value, Object typeValue) {
        String type = typeValue == null ? "string" : String.valueOf(typeValue).toLowerCase();
        if (("integer".equals(type) || "number".equals(type)) && value instanceof String) {
            try {
                return "integer".equals(type) ? Long.valueOf((String) value) : Double.valueOf((String) value);
            } catch (NumberFormatException ignored) {
                return value;
            }
        }
        if ("boolean".equals(type) && value instanceof String) {
            return Boolean.valueOf((String) value);
        }
        return value;
    }
    private Map<String, Object> parseObject(String json) {
        if (!StringUtils.hasText(json)) return Map.of();
        try {
            Map<?, ?> parsed = objectMapper.readValue(json, Map.class);
            Map<String, Object> result = new LinkedHashMap<>();
            if (parsed != null) {
                parsed.forEach((key, value) -> {
                    if (key != null) result.put(String.valueOf(key), value);
                });
            }
            return result;
        } catch (Exception exception) {
            log.debug("无法解析 Tool arguments 为表单初始值: {}", exception.getMessage());
            return Map.of();
        }
    }
    private int fieldCount(Map<String, Object> schema) {
        Object fields = schema.get("fields");
        return fields instanceof List<?> ? ((List<?>) fields).size() : 0;
    }
    private int initialValueCount(Map<String, Object> schema) {
        Object values = schema.get("initialValues");
        return values instanceof Map<?, ?> ? ((Map<?, ?>) values).size() : 0;
    }

}
