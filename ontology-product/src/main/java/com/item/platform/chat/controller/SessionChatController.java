package com.item.platform.chat.controller;

import com.item.platform.chat.ConversationChatRequest;
import com.item.platform.chat.ConversationChatResponse;
import com.item.platform.chat.ConversationResetRequest;
import com.item.platform.chat.session.ConversationChatService;
import com.item.platform.common.exception.UpstreamServiceException;
import io.swagger.v3.oas.annotations.Operation;
import jakarta.validation.Valid;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/**
 * 聊天回话
 */
@Slf4j
@RestController
@RequestMapping("/api/v1/conversations")
public class SessionChatController {

    private ConversationChatService conversationChatService;
    /**
     * 通用聊天接口。
     */
    @PostMapping("/chat")
    @Operation(summary = "通用聊天", description = "根据 conversationId/channel/message 调用 NLP 对话能力")
    public ResponseEntity<ConversationChatResponse> chat(@Valid @RequestBody ConversationChatRequest request) {
        try {
            return ResponseEntity.ok(conversationChatService.chat(request));
        } catch (IllegalArgumentException exception) {
            log.warn("通用聊天参数不合法, conversationId={}, reason={}",
                    request == null ? null : request.conversationId(), exception.getMessage());
            return ResponseEntity.badRequest().body(ConversationChatResponse.failure(
                    safeChannel(request == null ? null : request.channel()),
                    request == null ? null : request.conversationId(),
                    conversationKey(request),
                    exception.getMessage()));
        } catch (UpstreamServiceException exception) {
            log.warn("通用聊天下游调用失败, conversationId={}, reason={}",
                    request.conversationId(), exception.getMessage(), exception);
            return ResponseEntity.status(HttpStatus.BAD_GATEWAY).body(ConversationChatResponse.failure(
                    safeChannel(request.channel()),
                    request.conversationId(),
                    conversationKey(request),
                    exception.getMessage()));
        } catch (Exception exception) {
            log.error("通用聊天处理失败, conversationId={}", request == null ? null : request.conversationId(), exception);
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body(ConversationChatResponse.failure(
                    safeChannel(request == null ? null : request.channel()),
                    request == null ? null : request.conversationId(),
                    conversationKey(request),
                    exception.getMessage()));
        }
    }

    /**
     * 流式通用聊天接口。原 /chat 接口保持同步返回，不受影响。
     */
    @PostMapping(value = "/chat/stream", produces = "text/event-stream")
    @Operation(summary = "流式通用聊天", description = "持续返回 Agent、Skill、Tool 执行进度和最终回答")
    public SseEmitter chatStream(@Valid @RequestBody ConversationChatRequest request) {
        return conversationChatService.stream(request);
    }

    /**
     * 重置通用会话短期上下文。
     */
    @PostMapping("/reset")
    @Operation(summary = "重置通用会话", description = "清空 conversationId/channel 对应的短期上下文")
    public ResponseEntity<ConversationChatResponse> reset(@Valid @RequestBody ConversationResetRequest request) {
        try {
            return ResponseEntity.ok(conversationChatService.reset(request));
        } catch (IllegalArgumentException exception) {
            log.warn("通用会话重置参数不合法, conversationId={}, reason={}",
                    request == null ? null : request.conversationId(), exception.getMessage());
            return ResponseEntity.badRequest().body(ConversationChatResponse.failure(
                    safeChannel(request == null ? null : request.channel()),
                    request == null ? null : request.conversationId(),
                    conversationKey(request),
                    exception.getMessage()));
        } catch (Exception exception) {
            log.error("通用会话重置失败, conversationId={}", request == null ? null : request.conversationId(), exception);
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body(ConversationChatResponse.failure(
                    safeChannel(request == null ? null : request.channel()),
                    request == null ? null : request.conversationId(),
                    conversationKey(request),
                    exception.getMessage()));
        }
    }

    private String safeChannel(String channel) {
        return channel == null || channel.isBlank() ? "default" : channel.trim().toLowerCase(java.util.Locale.ROOT);
    }

    private String conversationKey(ConversationChatRequest request) {
        if (request == null || request.conversationId() == null) {
            return null;
        }
        return safeChannel(request.channel()) + ":" + request.conversationId().trim();
    }

    private String conversationKey(ConversationResetRequest request) {
        if (request == null || request.conversationId() == null) {
            return null;
        }
        return safeChannel(request.channel()) + ":" + request.conversationId().trim();
    }
}
