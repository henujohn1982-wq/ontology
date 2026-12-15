package com.item.platform.agent;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.item.platform.agent.model.ToolParameter;
import com.item.platform.agent.tool.AgentToolRegistration;
import com.item.platform.agent.model.AgentToolSpecification;
import com.item.platform.agent.service.ToolExecutionContextHolder;
import dev.langchain4j.agent.tool.ToolExecutionRequest;
import dev.langchain4j.model.chat.request.json.*;
import dev.langchain4j.service.tool.ToolExecutor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpMethod;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;

import java.net.URI;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeParseException;
import java.util.*;
import java.util.regex.Pattern;


/** 将 Console 返回的 ToolSpecification 转为 NLP 内部可执行的远程 Tool。 */
@Slf4j
@Component
public class RuntimeRemoteToolFactory {

    private final RestClient restClient;
    private final ObjectMapper objectMapper;

    public RuntimeRemoteToolFactory(RestClient.Builder builder, ObjectMapper objectMapper) {
        SimpleClientHttpRequestFactory requestFactory = new SimpleClientHttpRequestFactory();
        requestFactory.setConnectTimeout(Duration.ofSeconds(15));
        requestFactory.setReadTimeout(Duration.ofSeconds(120));
        this.restClient = builder.clone()
                .requestFactory(requestFactory)
                .build();
        this.objectMapper = objectMapper;
    }

    public AgentToolRegistration create(AgentToolSpecification source) {
        if (source == null || !StringUtils.hasText(source.getToolCode())) {
            throw new IllegalArgumentException("远程 Tool 缺少 toolCode");
        }
        dev.langchain4j.agent.tool.ToolSpecification specification =
                dev.langchain4j.agent.tool.ToolSpecification.builder()
                        .name(source.getToolCode().trim())
                        .description(StringUtils.hasText(source.getDescription())
                                ? source.getDescription() : source.getToolName())
                        .parameters(toSchema(source.getParameters()))
                        .build();
        ToolExecutor executor = (request, memoryId) -> invoke(source, request);
        return new AgentToolRegistration() {
            @Override
            public String displayName() {
                return source.getToolName();
            }

            @Override
            public dev.langchain4j.agent.tool.ToolSpecification specification() {
                return specification;
            }

            @Override
            public ToolExecutor executor() {
                return executor;
            }

            @Override
            public String securityType() {
                return source.getSecurityType();
            }

            @Override
            public boolean requiresExecutionContext() { return source.isRequiresExecutionContext(); }

            @Override
            public Map<String, Object> formSchema() {
                return toFormSchema(source);
            }
        };
    }

    private String invoke(AgentToolSpecification source, ToolExecutionRequest request) {
        long started = System.nanoTime();
        String phase = "execution_context";
        try {
            String capability = executionCapability(source);
            phase = "argument_validation";
            Map<String, Object> arguments = objectMapper.readValue(
                    request.arguments() == null ? "{}" : request.arguments(),
                    new TypeReference<Map<String, Object>>() { });
            validateArguments(source.getParameters(), arguments);

            String submissionToken = null;
            if (source.isWorkflowSubmission()) {
                Object calls = ToolExecutionContextHolder.current().metadata().get("confirmedToolCalls");
                if (calls instanceof List<?> list) {
                    for (Object item : list) {
                        if (item instanceof Map<?, ?> call && source.getToolCode().equals(call.get("toolCode"))) {
                            Object token = call.get("submissionToken");
                            if (token instanceof String value && StringUtils.hasText(value)) submissionToken = value;
                        }
                    }
                }
                if (submissionToken == null) throw new IllegalArgumentException("工作流提交缺少已确认表单凭据，请重新提交表单");
            }

            // 本地拦截：将大模型传入的日期文本（如 2026-08-30）精准转换为 UTC 毫秒时间戳
            convertDateArgumentsToTimestamp(source.getParameters(), arguments);

            phase = "request_preparation";
            String url = source.getToolUrl();
            if (!StringUtils.hasText(url)) {
                throw new IllegalArgumentException("远程 Tool 缺少 toolUrl: " + source.getToolCode());
            }
            for (ToolParameter parameter : safe(source.getParameters())) {
                if ("path".equalsIgnoreCase(parameter.getLocation())) {
                    Object value = arguments.get(parameter.getName());
                    url = url.replace("{" + parameter.getName() + "}",
                            value == null ? "" : URI.create("http://localhost/" + value).getRawPath().substring(1));
                }
            }
            URI finalUri = uriWithQuery(source, url, arguments);
            RestClient.RequestBodySpec requestSpec = restClient.method(HttpMethod.valueOf(
                            StringUtils.hasText(source.getHttpMethod()) ? source.getHttpMethod().toUpperCase() : "GET"))
                    .uri(finalUri);
            Map<String, Object> body = new LinkedHashMap<>();
            if (submissionToken != null) requestSpec.header("X-Workflow-Submission", submissionToken);
            for (ToolParameter parameter : safe(source.getParameters())) {
                Object value = arguments.get(parameter.getName());
                if (value == null) {
                    continue;
                }
                if ("header".equalsIgnoreCase(parameter.getLocation())) {
                    if (ToolInvocationHeaders.HEADER.equalsIgnoreCase(parameter.getName())) {
                        throw new IllegalArgumentException("Reserved system header");
                    }
                    requestSpec.header(parameter.getName(), String.valueOf(value));
                } else if ("body".equalsIgnoreCase(parameter.getLocation())) {
                    body.put(parameter.getName(), value);
                }
            }
            if (!body.isEmpty()) {
                requestSpec.body(body);
            }
            if (capability != null) requestSpec.header(ToolInvocationHeaders.HEADER, capability);
            log.info("远程 Tool 调用 toolCode={}, argumentKeys={}, bodyKeyCount={}",
                    source.getToolCode(), arguments.keySet(), body.size());
            phase = "http_request";
            String result = requestSpec.retrieve().body(String.class);
            validateToolResponse(result);
            return result == null ? "" : result;
        } catch (Exception exception) {
            log.error("远程 Tool 调用异常 toolCode={}, method={}, target={}, phase={}, elapsedMs={}, httpStatus={}, errorCode={}, exceptionType={}",
                    source.getToolCode(), source.getHttpMethod(), diagnosticTarget(source.getToolUrl()), phase,
                    (System.nanoTime() - started) / 1_000_000,
                    exception instanceof RestClientResponseException response ? response.getStatusCode().value() : null,
                    diagnosticErrorCode(exception), exception.getClass().getName(), diagnosticStack(exception, 0));
            // Protected endpoints may echo request data in HTTP error bodies. Never retain that cause.
            throw new IllegalStateException(userFacingFailure(exception));
        }
    }

    private void validateToolResponse(String result) {
        if (result == null || !result.stripLeading().startsWith("{")) return;
        try {
            var response = objectMapper.readTree(result);
            var success = response.path("success");
            if (success.isBoolean() && !success.booleanValue()) {
                String message = response.path("outcomeUnknown").asBoolean(false)
                        ? "工具执行结果尚未确认，请先核对操作结果，再决定是否重试。"
                        : "工具未能完成请求，请检查输入或凭追踪 ID 排查。";
                throw new SafeToolFailure(message);
            }
        } catch (com.fasterxml.jackson.core.JsonProcessingException ignored) {
            // Some tools return text. An unparseable body does not declare a business status.
        }
    }

    private static class SafeToolFailure extends IllegalStateException {
        SafeToolFailure(String message) { super(message); }
    }

    private String userFacingFailure(Exception exception) {
        if (exception instanceof SafeToolFailure failure) return failure.getMessage();
        if (exception instanceof InvalidToolArgument invalid) return invalid.getMessage();
        if (exception instanceof RestClientResponseException response) {
            int status = response.getStatusCode().value();
            if (status == 503 && "METRIC_SOURCE_UNAVAILABLE".equals(diagnosticErrorCode(exception))) {
                return "指标数据源查询失败，请稍后重试。";
            }
            if (status == 400 || status == 422) {
                String code = diagnosticErrorCode(exception);
                if ("DATE_RANGE_EXCEEDED".equals(code)) {
                    try {
                        var error = objectMapper.readTree(response.getResponseBodyAsString());
                        long days = error.path("selectedDays").asLong();
                        int maxDays = error.path("maxDays").asInt();
                        if (days > maxDays && maxDays > 0) {
                            return "所选范围共 " + days + " 天，单次最多查询 " + maxDays + " 天。请调整起止日期。";
                        }
                    } catch (java.io.IOException ignored) {
                        // Fall back to the generic validation message.
                    }
                }
                if ("INVALID_DATE_RANGE".equals(code)) return "起止日期无效，请检查日期和先后顺序。";
                return "提交的参数未通过校验，请检查表单输入。";
            }
            if (status == 401 || status == 403) return "当前账号无法执行该操作，请检查登录状态和权限。";
            if (status == 408 || status == 504) return "工具执行超时，请先确认操作结果，再决定是否重试。";
            if (status == 429) return "请求过于频繁，请稍后再试。";
        }
        if (exception.getCause() instanceof java.net.SocketTimeoutException) {
            return "工具执行超时，请先确认操作结果，再决定是否重试。";
        }
        return "工具执行失败，请稍后查看操作结果或凭追踪 ID 排查。";
    }

    // Log the configured endpoint, never resolved path/query arguments, credentials or fragments.
    static String diagnosticTarget(String url) {
        try {
            URI uri = URI.create(url);
            return new URI(uri.getScheme(), null, uri.getHost(), uri.getPort(), uri.getPath(), null, null).toString();
        } catch (Exception ignored) { return "<invalid-url>"; }
    }

    private String diagnosticErrorCode(Exception exception) {
        if (exception instanceof RestClientResponseException response) {
            try {
                String code = objectMapper.readTree(response.getResponseBodyAsString()).path("code").asText();
                if (code.matches("[A-Z][A-Z0-9_]{0,79}")) return code;
            } catch (Exception ignored) { /* Non-JSON error bodies must not enter logs. */ }
        }
        return null;
    }

    // HTTP/Jackson exception messages can include SQL, tokens or echoed response bodies.
    // Preserve original locations and cause types without logging those messages.
    static Throwable diagnosticStack(Throwable source, int depth) {
        Throwable copy = new IllegalStateException(source.getClass().getName());
        copy.setStackTrace(source.getStackTrace());
        if (source.getCause() != null && source.getCause() != source && depth < 8)
            copy.initCause(diagnosticStack(source.getCause(), depth + 1));
        return copy;
    }

    private String executionCapability(AgentToolSpecification source) {
        if (!source.isRequiresExecutionContext()) return null;
        Object raw = ToolExecutionContextHolder.current().metadata().get(ToolInvocationHeaders.METADATA);
        if (!(raw instanceof Map<?, ?> contexts)
                || !(contexts.get(source.getToolCode()) instanceof Map<?, ?> grant)
                || !java.util.Objects.equals(source.getToolUrl(), grant.get("toolUrl"))
                || !(grant.get("httpMethod") instanceof String method)
                || !(StringUtils.hasText(source.getHttpMethod()) ? source.getHttpMethod() : "GET").equalsIgnoreCase(method)
                || !(grant.get("token") instanceof String token) || !StringUtils.hasText(token)
                || token.indexOf('\r') >= 0 || token.indexOf('\n') >= 0) {
            throw new IllegalStateException("Missing or mismatched trusted Tool context");
        }
        return token;
    }

    /** 结束时间参数名集合：匹配到的参数将转换为当天 23:59:59.999 UTC */
    private static final Set<String> END_DATE_PARAM_NAMES = Set.of("to", "end", "enddate", "endtime", "todate");

    /**
     * 自动将大模型传入的日期参数转换为 UTC 毫秒时间戳。
     *
     * <p>转换规则：
     * <ul>
     *   <li>如果是标准日期格式（yyyy-MM-dd）：
     *       <ul>
     *           <li>如果是结束时间字段（如 to, end）：转换为当天 23:59:59.999 UTC</li>
     *           <li>如果是开始时间字段（如 from, start）：转换为当天 00:00:00.000 UTC</li>
     *       </ul>
     *   </li>
     *   <li>如果是已经是数字类型或纯数字字符串：保持原样，兼容历史数字参数。</li>
     * </ul>
     */
    private void convertDateArgumentsToTimestamp(List<ToolParameter> parameters, Map<String, Object> arguments) {
        if (arguments == null || arguments.isEmpty()) return;
        for (ToolParameter parameter : safe(parameters)) {
            // Standard OpenAPI string/date values must reach the endpoint unchanged.
            if (!"integer".equalsIgnoreCase(parameter.getType())
                    || !"int64".equalsIgnoreCase(parameter.getFormat())) continue;
            Object value = arguments.get(parameter.getName());
            if (value == null) continue;
            String strValue = String.valueOf(value).trim();
            if (!strValue.matches("\\d{4}-\\d{2}-\\d{2}")) continue;
            try {
                LocalDate date = LocalDate.parse(strValue);
                long millis = END_DATE_PARAM_NAMES.contains(parameter.getName().toLowerCase())
                        ? date.atTime(LocalTime.of(23, 59, 59, 999_000_000)).toInstant(ZoneOffset.UTC).toEpochMilli()
                        : date.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli();
                arguments.put(parameter.getName(), millis);
            } catch (DateTimeParseException exception) {
                throw new IllegalArgumentException("日期参数格式不正确: " + parameter.getName(), exception);
            }
        }
    }

    private URI uriWithQuery(AgentToolSpecification source, String url, Map<String, Object> arguments) {
        StringBuilder result = new StringBuilder(url);
        boolean hasQuery = url.contains("?");
        for (ToolParameter parameter : safe(source.getParameters())) {
            if (!"query".equalsIgnoreCase(parameter.getLocation()) || !arguments.containsKey(parameter.getName())) {
                continue;
            }
            result.append(hasQuery ? '&' : '?').append(parameter.getName()).append('=').append(arguments.get(parameter.getName()));
            hasQuery = true;
        }
        return URI.create(result.toString());
    }

    private JsonObjectSchema toSchema(List<ToolParameter> parameters) {
        Map<String, JsonSchemaElement> properties = new LinkedHashMap<>();
        List<String> required = new java.util.ArrayList<>();
        for (ToolParameter parameter : safe(parameters)) {
            properties.put(parameter.getName(), toSchema(parameter));
            if (parameter.isRequired()) {
                required.add(parameter.getName());
            }
        }
        return JsonObjectSchema.builder().properties(properties).required(required).additionalProperties(false).build();
    }

    private JsonSchemaElement toSchema(ToolParameter parameter) {
        String name = parameter.getName() == null ? "" : parameter.getName().toLowerCase();
        // 关键核心：对 from / to / start / end 时间参数，向大模型暴露为 string 类型，并在描述中引导大模型传入 yyyy-MM-dd 日期格式
        if ("from".equals(name) || "to".equals(name) || "start".equals(name) || "end".equals(name)
                || "fromdate".equals(name) || "todate".equals(name)) {
            String desc = (StringUtils.hasText(parameter.getDescription()) ? parameter.getDescription() + "。" : "")
                    + "【重要约束】请直接传入日期字符串，格式必须为 yyyy-MM-dd（例如: 2026-08-30）。本地工具会自动精准转换为 UTC 毫秒时间戳，严禁自行计算数字！";
            return JsonStringSchema.builder().description(desc).build();
        }

        String type = parameter.getType() == null ? "string" : parameter.getType().toLowerCase();
        String description = schemaDescription(parameter);
        if ("integer".equals(type)) return JsonIntegerSchema.builder().description(description).build();
        if ("number".equals(type)) return JsonNumberSchema.builder().description(description).build();
        if ("boolean".equals(type)) return JsonBooleanSchema.builder().description(parameter.getDescription()).build();
        if ("array".equals(type)) {
            List<ToolParameter> children = safe(parameter.getChildren());
            return JsonArraySchema.builder()
                    .description(parameter.getDescription())
                    .items(children.isEmpty() ? JsonStringSchema.builder().build() : toSchema(children.get(0)))
                    .build();
        }
        if ("object".equals(type)) {
            List<ToolParameter> children = safe(parameter.getChildren());
            return children.isEmpty()
                    ? JsonObjectSchema.builder().description(parameter.getDescription()).build()
                    : toSchema(children);
        }
        return JsonStringSchema.builder().description(description).build();
    }

    private String schemaDescription(ToolParameter parameter) {
        StringBuilder text = new StringBuilder(parameter.getDescription() == null ? "" : parameter.getDescription());
        if (parameter.getMinLength() != null) text.append(" [minLength=").append(parameter.getMinLength()).append(']');
        if (parameter.getMaxLength() != null) text.append(" [maxLength=").append(parameter.getMaxLength()).append(']');
        if (parameter.getPattern() != null) text.append(" [pattern=").append(parameter.getPattern()).append(']');
        if (parameter.getMinimum() != null) text.append(" [minimum=").append(parameter.getMinimum()).append(']');
        if (parameter.getMaximum() != null) text.append(" [maximum=").append(parameter.getMaximum()).append(']');
        if (!parameter.getEnumValues().isEmpty()) text.append(" [enum=").append(parameter.getEnumValues()).append(']');
        return text.toString();
    }

    private Map<String, Object> toFormSchema(AgentToolSpecification source) {
        if (source.isWorkflowSubmission()) {
            if (source.getInputSchema().isEmpty()) throw new IllegalArgumentException("工作流 Tool 缺少完整输入 Schema");
            Map<String, Object> form = ToolFormSchemas.toForm(
                    source.getInputSchema(), source.getToolCode(), source.getToolName());
            form.put("workflowSubmission", true);
            form.put("displayPreference", Map.of("enabled", false));
            return form;
        }
        Map<String, Object> form = new LinkedHashMap<>();
        form.put("formId", "tool-" + source.getToolCode());
        form.put("toolName", source.getToolCode());
        form.put("title", StringUtils.hasText(source.getToolName()) ? source.getToolName() : source.getToolCode());
        form.put("description", source.getDescription() == null ? "请补全工具参数" : source.getDescription());
        if (source.getInputSchema().get("dateRange") instanceof Map<?, ?> range
                && range.get("maxDays") instanceof Number maxDays && maxDays.intValue() > 0) {
            form.put("dateRange", Map.of("fromField", "from", "toField", "to", "maxDays", maxDays.intValue()));
        }
        form.put("displayPreference", toDisplayPreference(source.getDisplayPreference()));
        List<Map<String, Object>> fields = new java.util.ArrayList<>();
        for (ToolParameter parameter : safe(source.getParameters())) fields.add(toFormField(source, parameter));
        form.put("fields", fields);
        return form;
    }

    private Map<String, Object> toDisplayPreference(Map<String, Object> metadata) {
        Map<String, Object> preference = new LinkedHashMap<>();
        if (metadata == null || metadata.isEmpty()) {
            preference.put("enabled", false);
            preference.put("defaultValue", "text");
            preference.put("options", List.of());
            return preference;
        }
        preference.put("enabled", true);
        preference.put("fieldName", "_displayType");
        String defaultWidget = String.valueOf(metadata.getOrDefault("defaultWidget", "text"));
        preference.put("defaultValue", displayValue(defaultWidget));
        List<Map<String, Object>> options = new java.util.ArrayList<>();
        Object supported = metadata.get("supportedWidgets");
        for (String raw : supportedWidgets(supported)) {
            String value = displayValue(raw.trim());
            if (!value.isEmpty() && options.stream().noneMatch(item -> value.equals(item.get("value")))) {
                Map<String, Object> option = new LinkedHashMap<>();
                option.put("label", displayLabel(value));
                option.put("value", value);
                option.put("icon", value);
                options.add(option);
            }
        }
        preference.put("options", options);
        if (options.isEmpty()) {
            preference.put("enabled", false);
            preference.put("defaultValue", "text");
        } else if (options.size() == 1) {
            preference.put("enabled", false);
            preference.put("defaultValue", options.get(0).get("value"));
        } else {
            preference.put("enabled", true);
            String configuredDefault = displayValue(defaultWidget);
            boolean validDefault = options.stream().anyMatch(item -> configuredDefault.equals(item.get("value")));
            preference.put("defaultValue", validDefault ? configuredDefault : options.get(0).get("value"));
        }
        return preference;
    }

    private List<String> supportedWidgets(Object value) {
        if (value == null) return List.of();
        if (value instanceof Iterable<?>) {
            List<String> widgets = new java.util.ArrayList<>();
            for (Object item : (Iterable<?>) value) {
                if (item != null) widgets.add(String.valueOf(item));
            }
            return widgets;
        }
        return java.util.Arrays.stream(String.valueOf(value).split(","))
                .map(String::trim).filter(item -> !item.isEmpty()).toList();
    }
    private String displayValue(String widget) {
        if (widget == null) return "";
        switch (widget.trim()) {
            case "barChart": return "bar";
            case "lineChart": return "line";
            case "pieChart": return "pie";
            case "table": return "table";
            case "textCard": return "text";
            case "bar": case "line": case "pie": case "text": return widget.trim();
            default: return "";
        }
    }

    private String displayLabel(String value) {
        switch (value) {
            case "bar": return "柱状图";
            case "line": return "折线图";
            case "pie": return "饼图";
            case "table": return "数据表格";
            default: return "文本摘要";
        }
    }
    private Map<String, Object> toFormField(AgentToolSpecification source, ToolParameter parameter) {
        Map<String, Object> field = new LinkedHashMap<>();
        String type = parameter.getType() == null ? "string" : parameter.getType().toLowerCase();
        field.put("name", parameter.getName());
        field.put("label", StringUtils.hasText(parameter.getDescription()) ? parameter.getDescription() : parameter.getName());
        field.put("type", type);
        field.put("widget", parameter.getEnumValues().isEmpty()
                ? widget(parameter.getName(), type, parameter.getFormat()) : "select");
        field.put("required", parameter.isRequired());
        putIfNotNull(field, "description", parameter.getDescription());
        putIfNotNull(field, "defaultValue", parameter.getDefaultValue());
        putIfNotNull(field, "example", parameter.getExample());
        String format = parameter.getFormat();
        if ("item-platform_getApiKeyList_get".equals(source.getToolCode())
                && Set.of("department", "credentialType", "environment").contains(parameter.getName())) {
            format = "api-key-filter";
        }
        putIfNotNull(field, "format", format);
        field.put("options", parameter.getEnumValues().stream().map(value -> Map.of("label", value, "value", value)).toList());
        putIfNotNull(field, "minLength", parameter.getMinLength()); putIfNotNull(field, "maxLength", parameter.getMaxLength());
        putIfNotNull(field, "pattern", parameter.getPattern()); putIfNotNull(field, "minimum", parameter.getMinimum());
        putIfNotNull(field, "maximum", parameter.getMaximum()); putIfNotNull(field, "exclusiveMinimum", parameter.getExclusiveMinimum());
        putIfNotNull(field, "exclusiveMaximum", parameter.getExclusiveMaximum()); putIfNotNull(field, "minItems", parameter.getMinItems());
        putIfNotNull(field, "maxItems", parameter.getMaxItems()); putIfNotNull(field, "uniqueItems", parameter.getUniqueItems());
        return field;
    }

    private void putIfNotNull(Map<String, Object> target, String key, Object value) {
        if (value != null) target.put(key, value);
    }

    private String widget(String name, String type, String format) {
        String normalizedName = name == null ? "" : name.toLowerCase();
        if ("boolean".equals(type)) return "switch";
        // 工单等业务对象的 description 往往包含多行上下文，使用文本域避免单行输入截断展示。
        if ("description".equals(normalizedName)) return "textarea";
        if ("date".equalsIgnoreCase(format) || "date-time".equalsIgnoreCase(format)
                || "from".equals(normalizedName) || "to".equals(normalizedName)
                || "start".equals(normalizedName) || "end".equals(normalizedName)
                || "fromdate".equals(normalizedName) || "todate".equals(normalizedName)) return "datePicker";
        if ("integer".equals(type) || "number".equals(type)) return "number";
        if ("object".equals(type) || "array".equals(type)) return "textarea";
        if ("textarea".equalsIgnoreCase(format) || "text".equalsIgnoreCase(format) || "multiline".equalsIgnoreCase(format)) return "textarea";
        return "input";
    }

    private void validateArguments(List<ToolParameter> parameters, Map<String, Object> arguments) {
        for (ToolParameter parameter : safe(parameters)) {
            Object value = arguments.get(parameter.getName());
            if (value == null) {
                if (parameter.isRequired()) throw invalid(parameter, "不能为空");
                continue;
            }
            String type = parameter.getType() == null ? "string" : parameter.getType().toLowerCase();
            if (!parameter.getEnumValues().isEmpty() && !parameter.getEnumValues().contains(String.valueOf(value))) throw invalid(parameter, "不在允许的枚举值范围内");
            if ("string".equals(type)) {
                String text = String.valueOf(value);
                if (parameter.getMinLength() != null && text.length() < parameter.getMinLength()) throw invalid(parameter, "长度不能小于" + parameter.getMinLength());
                if (parameter.getMaxLength() != null && text.length() > parameter.getMaxLength()) throw invalid(parameter, "长度不能超过" + parameter.getMaxLength());
                if (parameter.getPattern() != null && !Pattern.matches(parameter.getPattern(), text)) throw invalid(parameter, "格式不匹配");
                if ("email".equalsIgnoreCase(parameter.getFormat()) && !text.matches("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$")) throw invalid(parameter, "邮箱格式不正确");
                if ("date".equalsIgnoreCase(parameter.getFormat())) {
                    try { LocalDate.parse(text); }
                    catch (DateTimeParseException e) { throw invalid(parameter, "请输入有效日期（YYYY-MM-DD）"); }
                }
            } else if ("integer".equals(type) || "number".equals(type)) {
                java.math.BigDecimal number;
                try { number = new java.math.BigDecimal(String.valueOf(value)); }
                catch (NumberFormatException e) { throw invalid(parameter, "必须是数字"); }
                if ("integer".equals(type) && number.stripTrailingZeros().scale() > 0) throw invalid(parameter, "必须是整数");
                if (parameter.getMinimum() != null && (parameter.getExclusiveMinimum() == Boolean.TRUE ? number.compareTo(parameter.getMinimum()) <= 0 : number.compareTo(parameter.getMinimum()) < 0)) throw invalid(parameter, "小于允许范围");
                if (parameter.getMaximum() != null && (parameter.getExclusiveMaximum() == Boolean.TRUE ? number.compareTo(parameter.getMaximum()) >= 0 : number.compareTo(parameter.getMaximum()) > 0)) throw invalid(parameter, "大于允许范围");
            } else if ("array".equals(type) && value instanceof List<?> list) {
                if (parameter.getMinItems() != null && list.size() < parameter.getMinItems()) throw invalid(parameter, "数组元素过少");
                if (parameter.getMaxItems() != null && list.size() > parameter.getMaxItems()) throw invalid(parameter, "数组元素过多");
                if (parameter.getUniqueItems() == Boolean.TRUE && new HashSet<>(list).size() != list.size()) throw invalid(parameter, "数组元素不能重复");
            }
            validateArguments(parameter.getChildren(), value instanceof Map<?, ?> map ? (Map<String, Object>) map : Map.of());
        }
    }

    private InvalidToolArgument invalid(ToolParameter parameter, String reason) {
        return new InvalidToolArgument("参数「" + parameter.getName() + "」" + reason + "。");
    }

    private static class InvalidToolArgument extends IllegalArgumentException {
        InvalidToolArgument(String message) { super(message); }
    }

    private <T> List<T> safe(List<T> values) {
        return values == null ? List.of() : values.stream()
                .filter(value -> !(value instanceof ToolParameter parameter)
                        || !"header".equalsIgnoreCase(parameter.getLocation())
                        || !ToolInvocationHeaders.HEADER.equalsIgnoreCase(parameter.getName()))
                .toList();
    }
}
