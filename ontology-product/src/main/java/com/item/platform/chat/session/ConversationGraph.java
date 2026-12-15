package com.item.platform.chat.session;

import com.item.platform.chat.ConversationChatRequest;
import com.item.platform.chat.ConversationChatResponse;
import com.item.platform.chat.graph.ConversationGraphState;
import com.item.platform.chat.listener.AgentProgressListener;
import lombok.extern.slf4j.Slf4j;
import org.bsc.langgraph4j.CompiledGraph;
import org.bsc.langgraph4j.RunnableConfig;
import org.springframework.stereotype.Service;

import java.util.Map;
import java.util.Optional;
import java.util.UUID;

@Slf4j
@Service
public class ConversationGraph {
    private  CompiledGraph<ConversationGraphState> graph;
    private final ThreadLocal<AgentProgressListener> progressListener = new ThreadLocal<>();

    /** Runs the same compiled graph for synchronous and SSE callers. */
    public ConversationChatResponse execute(ConversationChatRequest request, AgentProgressListener progress) {
        return executeGraph(request, progress).withTraceId();
    }
    private ConversationChatResponse executeGraph(ConversationChatRequest request, AgentProgressListener progress) {
        log.info("Conversation Graph start, channel={}, conversationId={}, threadHash={}",
                request.channel(), request.conversationId(),
                Integer.toHexString((normalizedChannel(request.channel()) + ":" + request.conversationId()).hashCode()));
        String conversationKey = normalizedChannel(request.channel()) + ":" + request.conversationId();
        String graphThreadId = "conversation-run:" + UUID.randomUUID();
        ConversationGraphState initial = ConversationGraphState.initial(
                request.conversationId(), request.channel(), request.message(),
                request.agentCode(), request.workspace(),
                conversationKey, graphThreadId);
        Map<String, Object> requestData = new java.util.LinkedHashMap<>(initial.data());
        requestData.put(ConversationGraphState.USER_ID, request.userId());
        requestData.put(ConversationGraphState.METADATA,
                request.metadata() == null ? Map.of() : request.metadata());
        if (request.metadata() != null && request.metadata().get("graphThreadId") != null
                && !request.metadata().get("graphThreadId").toString().trim().isEmpty()) {
            requestData.put(ConversationGraphState.AGENT_THREAD_ID,
                    request.metadata().get("graphThreadId").toString().trim());
        }
        initial = new ConversationGraphState(requestData);
        progressListener.set(progress == null ? AgentProgressListener.NOOP : progress);
        try {
            ConversationGraphState result = invoke(initial)
                    .orElseThrow(() -> new IllegalStateException("Conversation graph returned no final state"));
            ConversationChatResponse response = response(result);
            log.info("Conversation Graph finish, channel={}, conversationId={}, replyType={}, route={}, success={}",
                    response.channel(), response.conversationId(), response.replyType(), response.route(), response.success());
            return response;
        } finally {
            progressListener.remove();
        }
    }
    public Optional<ConversationGraphState> invoke(ConversationGraphState initialState) {
        return graph.invoke(initialState.data(), RunnableConfig.builder()
                .threadId(initialState.stringValue(ConversationGraphState.THREAD_ID))
                .build());
    }
    private ConversationChatResponse response(ConversationGraphState state) {
        String replyType = state.stringValue(ConversationGraphState.RESPONSE_TYPE);
        Object formSchema = "form_request".equalsIgnoreCase(replyType)
                ? state.data().get("formSchema") : null;
        Object executionMetadata = state.data().get("executionMetadata");
        return new ConversationChatResponse(
                "COMPLETED".equals(state.stringValue(ConversationGraphState.STATUS)),
                state.stringValue(ConversationGraphState.CHANNEL),
                state.stringValue(ConversationGraphState.CONVERSATION_ID),
                state.stringValue(ConversationGraphState.CONVERSATION_KEY),
                replyType,
                state.stringValue(ConversationGraphState.ROUTE),
                state.stringValue(ConversationGraphState.ANSWER),
                emptyToNull(state.stringValue(ConversationGraphState.AGENT_CODE)),
                state.stringValue(ConversationGraphState.DATASET_CODE), null, null, null,
                false, emptyToNull(state.stringValue(ConversationGraphState.ERROR)),
                state.stringValue(ConversationGraphState.AGENT_THREAD_ID), java.time.Instant.now(),
                formSchema,
                executionMetadata instanceof Map<?, ?> map
                        ? map.entrySet().stream().collect(java.util.stream.Collectors.toMap(
                        entry -> String.valueOf(entry.getKey()), Map.Entry::getValue,
                        (left, right) -> right, java.util.LinkedHashMap::new))
                        : null);
    }
    private static String emptyToNull(String value) { return value == null || value.isBlank() ? null : value; }

    private static String normalizedChannel(String channel) {
        return channel == null || channel.isBlank() ? "default" : channel.trim().toLowerCase(java.util.Locale.ROOT);
    }

}
