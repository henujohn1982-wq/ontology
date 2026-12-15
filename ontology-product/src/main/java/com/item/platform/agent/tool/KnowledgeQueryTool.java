package com.item.platform.agent.tool;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.item.platform.agent.model.ToolContext;
import com.item.platform.agent.service.ToolExecutionContextHolder;
import com.item.platform.common.llm.model.ChatMessage;
import com.item.platform.exception.WorkspaceSelectionRequiredException;
import com.item.platform.knowledge.QueryClient;
import dev.langchain4j.agent.tool.ToolSpecification;
import dev.langchain4j.model.chat.request.json.JsonObjectSchema;
import dev.langchain4j.model.chat.request.json.JsonStringSchema;
import dev.langchain4j.service.tool.ToolExecutor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.List;

/** 将模型提供的问题提交到当前会话 workspace 对应的 LightRAG。 */
@Slf4j
@Component
public class KnowledgeQueryTool implements AgentToolRegistration {

    private final QueryClient queryClient;
    private final ObjectMapper objectMapper;

    public KnowledgeQueryTool(QueryClient queryClient, ObjectMapper objectMapper) {
        this.queryClient = queryClient;
        this.objectMapper = objectMapper;
    }

    @Override
    public ToolSpecification specification() {
        JsonObjectSchema parameters = JsonObjectSchema.builder()
                .addProperty("skillCode", JsonStringSchema.builder()
                        .description("本次查询所使用的 SkillCode，必须是当前 Agent 已加载的 SkillCode").build())
                .addProperty("question", JsonStringSchema.builder()
                        .description("提交给 LightRAG 检索的完整自然语言问题").build())
                .required("skillCode", "question")
                .additionalProperties(false)
                .build();
        return ToolSpecification.builder()
                .name("knowledge_query")
                .description("调用当前会话所选择 workspace 的 LightRAG 知识检索接口，返回相关资料及引用")
                .parameters(parameters)
                .build();
    }

    @Override
    public ToolExecutor executor() {
        return (request, memoryId) -> execute(request.arguments(), ToolExecutionContextHolder.current());
    }

    public String execute(String arguments, ToolContext context) {
        JsonNode root = parseArguments(arguments);
        String skillCode = root.path("skillCode").asText();
        if (!StringUtils.hasText(skillCode)) {
            throw new IllegalArgumentException("knowledge_query 缺少 skillCode");
        }
        if (context.skillWorkSpaces() == null || !context.skillWorkSpaces().containsKey(skillCode)) {
            throw new IllegalArgumentException("knowledge_query 使用了当前 Agent 未加载的 skillCode: " + skillCode);
        }
        String question = root.path("question").asText();
        if (!StringUtils.hasText(question)) {
            throw new IllegalArgumentException("knowledge_query 缺少 question");
        }
        String configuredWorkSpace = context.skillWorkSpaces().get(skillCode);
        String workSpace = StringUtils.hasText(configuredWorkSpace)
                ? configuredWorkSpace.trim() : context.datasetCode();
        if (!StringUtils.hasText(workSpace)) {
            throw new WorkspaceSelectionRequiredException();
        }
        log.info("knowledge_query 开始查询, skillCode={}, workspace={}, workspaceSource={}, "
                        + "questionChars={}, historySize={}",
                skillCode, workSpace, StringUtils.hasText(configuredWorkSpace) ? "SKILL" : "SESSION",
                question.codePointCount(0, question.length()), context.history().size());
        List<ChatMessage> messages = new ArrayList<>(context.history());
        messages.add(new ChatMessage("user", question.trim()));
        String result = queryClient.query(workSpace, List.copyOf(messages));
        log.info("knowledge_query 查询完成, skillCode={}, workspace={}, resultChars={}",
                skillCode, workSpace, result == null ? 0 : result.length());
        return result;
    }

    private JsonNode parseArguments(String arguments) {
        try {
            return objectMapper.readTree(arguments);
        } catch (JsonProcessingException exception) {
            throw new IllegalArgumentException("knowledge_query 参数不是有效 JSON", exception);
        }
    }
}
