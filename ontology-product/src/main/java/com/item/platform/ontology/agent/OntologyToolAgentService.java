package com.item.platform.ontology.agent;

import com.item.platform.common.llm.ToolCallingLlmClient;
import com.item.platform.model.OntologySchema;
import com.item.platform.model.OntologySchema.*;
import com.item.platform.model.RuleEvaluationResult;
import com.item.platform.ontology.agent.AgentActionOrchestratorService.*;
import com.item.platform.request.UserRequest;
import dev.langchain4j.model.chat.ChatLanguageModel;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.util.*;

/**
 * Agent调用Tools服务类
 */
@Slf4j
@Service
public class OntologyToolAgentService {
    @Autowired
    private OntologyToolCallbackFactory toolCallbackFactory;
    @Autowired
    private ToolCallingLlmClient llmClient;
    @Autowired
    private ChatClient chatClient;

    public String runWithDynamicActionTools(
            OntologySchema schema,
            String userPrompt,
            UserRequest.Principal userPrincipal,
            Map<String, Object> actorAttributes,
            Boolean approvalGranted,
            List<RuleEvaluationResult> step4Results
    ) {
        List<ToolCallback> dynamicTools = toolCallbackFactory.buildToolCallbacks(schema,userPrincipal);

        Map<String, Object> toolContextData = new HashMap<>();
        toolContextData.put(OntologyToolCallbackFactory.CTX_DOMAIN, schema.domain());
        toolContextData.put(OntologyToolCallbackFactory.CTX_ACTOR_USER_ID, userPrincipal.getUserId());
        toolContextData.put(OntologyToolCallbackFactory.CTX_ACTOR_ROLE, userPrincipal.getRoles());
        toolContextData.put(OntologyToolCallbackFactory.CTX_ACTOR_ATTRS,
                actorAttributes != null ? actorAttributes : Map.of());
        toolContextData.put(OntologyToolCallbackFactory.CTX_APPROVAL_GRANTED,
                Boolean.TRUE.equals(approvalGranted));
        toolContextData.put(OntologyToolCallbackFactory.CTX_EVALUATION_OUTCOMES,
                step4Results != null ? step4Results : List.of());

        String systemPrompt = """
            你是企业本体运维助手。请根据用户的指令与第四步规则评估结果，调用合适的本体 Action 工具完成操作。
            若工具返回 blockedByStep5Precheck=true，请严格依据 blockingReasons 或 approvalStatus 向用户说明被拦截或待审批的原因，不得声称操作已完成。
            """;

        String enrichedUserPrompt = """
            用户指令: %s

            第四步规则评估结果（可用于提取 targetCanonicalId、referencedFacts 中的设备 ID 与 evaluationId）:
            %s
            """.formatted(userPrompt, step4Results);

        // 1. 交由 ChatClient 自动解析并调用匹配的 ToolCallback（内部自动走第五步预核验门禁）
        return chatClient.prompt()
                .system(systemPrompt)
                .user(enrichedUserPrompt)
                .toolCallbacks(dynamicTools)
                .toolContext(toolContextData)
                .call()
                .content();
    }
}
