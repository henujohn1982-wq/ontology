package com.item.platform.chat.session;

import com.item.platform.chat.ConversationChatRequest;
import com.item.platform.chat.ConversationChatResponse;
import com.item.platform.chat.ConversationResetRequest;
import com.item.platform.chat.listener.AgentProgressListener;
import com.item.platform.chat.sse.ConversationStreamEvent;
import com.item.platform.common.llm.ModelTrackIds;
import io.opentelemetry.context.Context;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.util.Locale;

@Slf4j
@Service
public class ConversationChatService {
    private static final String DEFAULT_CHANNEL = "default";
    private  ConversationGraph conversationGraph;
    /**
     * 处理一次通用聊天。
     */
    public ConversationChatResponse chat(ConversationChatRequest request) {
        return chatInTrace(request, AgentProgressListener.NOOP);
    }
    private ConversationChatResponse chatInTrace(ConversationChatRequest request, AgentProgressListener progress) {
        Context parent = Context.current();
//        if (request != null && (isFormSubmission(request) || approvalGranted(request))) {
//            String threadId = graphThreadId(request);
//            if (StringUtils.hasText(threadId)) {
//                Context restored = GraphTraceContext.restore(
//                        agentConversationService.resumeTraceContext(threadId), parent);
//                var currentSpan = Span.fromContext(parent).getSpanContext();
//                var savedSpan = Span.fromContext(restored).getSpanContext();
//                if (!currentSpan.getTraceId().equals(savedSpan.getTraceId())) {
//                    log.info("恢复聊天入口 Trace, threadHash={}, incomingTraceId={}, restoredTraceId={}",
//                            Integer.toHexString(threadId.hashCode()), currentSpan.getTraceId(), savedSpan.getTraceId());
//                    parent = restored;
//                }
//            }
//        }
        try (var ignored = parent.makeCurrent()) {
            return chatWithProgress(request, progress);
        }
    }
    /**
     * Optional SSE endpoint. The existing synchronous chat endpoint remains unchanged.
     */
    public SseEmitter stream(ConversationChatRequest request) {
        SseEmitter emitter = new SseEmitter(300_000L);
        Context parent = Context.current();
        java.util.concurrent.CompletableFuture.runAsync(parent.wrap(() -> {
            try {
                sendEvent(emitter, ConversationStreamEvent.progress("start", "开始处理问题"));
                ConversationChatResponse response = chatInTrace(request, (type, message) ->
                        sendEvent(emitter, ConversationStreamEvent.progress(type, message)));

                sendEvent(emitter, ConversationStreamEvent.finalResponse(response));
                sendEvent(emitter, ConversationStreamEvent.done());
                emitter.complete();
            } catch (Exception exception) {
                log.error("流式聊天处理失败, conversationId={}",
                        request == null ? null : request.conversationId(), exception);
                try {
                    sendEvent(emitter, ConversationStreamEvent.error(exception.getMessage()));
                    sendEvent(emitter, ConversationStreamEvent.done());
                } catch (Exception ignored) {
                    // The client may already have closed the SSE connection.
                }
                emitter.completeWithError(exception);
            }
        }));
        return emitter;
    }
    public ConversationChatResponse reset(ConversationResetRequest request) {
        if (request == null) {
            throw new IllegalArgumentException("请求不能为空");
        }
        String conversationKey = conversationKey(request.channel(), request.conversationId());
        return resetInternal(normalizedChannel(request.channel()), request.conversationId(), conversationKey);
    }
    private void sendEvent(SseEmitter emitter, ConversationStreamEvent event) {
        try {
            emitter.send(SseEmitter.event().name(event.type()).data(event));
        } catch (Exception exception) {
            throw new IllegalStateException("流式响应已断开", exception);
        }
    }
    private ConversationChatResponse chatWithProgress(ConversationChatRequest request,
                                                      AgentProgressListener progressListener) {
        if (request == null) {
            throw new IllegalArgumentException("请求不能为空");
        }
        String channel = normalizedChannel(request.channel());
        String conversationId = request.conversationId();
        if (!StringUtils.hasText(conversationId)) {
            throw new IllegalArgumentException("conversationId 不能为空");
        }
        try (ModelTrackIds.Turn turn = ModelTrackIds.openTurn()) {
            return conversationGraph.execute(request, progressListener).withModelTrackIds(turn.ids());
        }
    }
    private ConversationChatResponse resetInternal(String channel, String conversationId, String conversationKey) {
//        conversationStore.clear(conversationKey);
//        workspaceRecommendationService.clear(conversationKey);
//        return ConversationChatResponse.command(
//                channel, conversationId, conversationKey,
//                "RESET", "已开始新会话。", currentAgent(conversationKey), currentWorkspace(conversationKey), true);
        return ConversationChatResponse.command(
                channel, conversationId, conversationKey,
                "RESET", "已开始新会话。", null, null, true);
    }
//    private String currentAgent(String conversationKey) {
//        return agentCommandService.resolve(conversationKey).orElse(null);
//    }
//
//    private String currentWorkspace(String conversationKey) {
//        return datasetCommandService.currentDataset(conversationKey)
//                .map(DatasetOption::code)
//                .orElse(null);
//    }
    private String normalizedChannel(String channel) {
        String value = channel == null ? "" : channel.trim();
        return value.isEmpty() ? DEFAULT_CHANNEL : value.toLowerCase(Locale.ROOT);
    }
    private boolean isFormSubmission(ConversationChatRequest request) {
        return request.metadata() != null
                && Boolean.TRUE.equals(request.metadata().get("formSubmission"));
    }
    private boolean approvalGranted(ConversationChatRequest request) {
        return request.metadata() != null
                && Boolean.TRUE.equals(request.metadata().get("approvalGranted"));
    }
    private String graphThreadId(ConversationChatRequest request) {
        if (request.metadata() == null) return null;
        Object value = request.metadata().get("graphThreadId");
        return value == null ? null : value.toString();
    }

    private String conversationKey(String channel, String conversationId) {
        return normalizedChannel(channel) + ":" + conversationId.trim();
    }
}

