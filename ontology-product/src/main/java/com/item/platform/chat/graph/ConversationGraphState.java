package com.item.platform.chat.graph;

import org.bsc.langgraph4j.state.AgentState;

import java.util.LinkedHashMap;
import java.util.Map;

/** Shared state passed through the conversation graph. */
public final class ConversationGraphState extends AgentState {

    public static final String CONVERSATION_ID = "conversationId";
    public static final String CONVERSATION_KEY = "conversationKey";
    public static final String CHANNEL = "channel";
    public static final String USER_QUESTION = "userQuestion";
    public static final String AGENT_CODE = "agentCode";
    public static final String DATASET_CODE = "datasetCode";
    public static final String STATUS = "status";
    public static final String ANSWER = "answer";
    public static final String NEXT_NODE = "nextNode";
    public static final String ROUTE_ATTEMPTS = "routeAttempts";
    public static final String REQUIRES_CONFIRMATION = "requiresHumanConfirmation";
    public static final String THREAD_ID = "threadId";
    public static final String USER_ID = "userId";
    public static final String MESSAGE_ID = "messageId";
    public static final String MESSAGE_TYPE = "messageType";
    public static final String NORMALIZED_QUESTION = "normalizedQuestion";
    public static final String HISTORY = "history";
    public static final String ROUTE = "route";
    public static final String RESPONSE_TYPE = "responseType";
    public static final String ERROR = "error";
    public static final String EVENT_KEY = "eventKey";
    public static final String TASK_ID = "taskId";
    public static final String TOOL_CALLS = "toolCalls";
    public static final String AGENT_THREAD_ID = "agentThreadId";
    public static final String METADATA = "metadata";

    public ConversationGraphState(Map<String, Object> data) {
        super(new LinkedHashMap<>(data));
    }

    public static ConversationGraphState initial(String conversationId, String channel, String question,
                                                  String agentCode, String datasetCode) {
        return initial(conversationId, channel, question, agentCode, datasetCode,
                (channel == null || channel.isBlank() ? "default" : channel) + ":" + conversationId);
    }

    public static ConversationGraphState initial(String conversationId, String channel, String question,
                                                  String agentCode, String datasetCode, String threadId) {
        return initial(conversationId, channel, question, agentCode, datasetCode, threadId, threadId);
    }

    public static ConversationGraphState initial(String conversationId, String channel, String question,
                                                  String agentCode, String datasetCode, String conversationKey,
                                                  String graphThreadId) {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put(CONVERSATION_ID, conversationId);
        data.put(CONVERSATION_KEY, conversationKey);
        data.put(CHANNEL, channel);
        data.put(USER_QUESTION, question);
        data.put(AGENT_CODE, agentCode);
        data.put(DATASET_CODE, datasetCode);
        data.put(STATUS, "START");
        data.put(ROUTE_ATTEMPTS, 0);
        data.put(REQUIRES_CONFIRMATION, false);
        data.put(THREAD_ID, graphThreadId);
        data.put(AGENT_THREAD_ID, "agent:" + graphThreadId);
        return new ConversationGraphState(data);
    }

    public String stringValue(String key) {
        return value(key).map(Object::toString).orElse(null);
    }

    public int intValue(String key) {
        return value(key).map(value -> ((Number) value).intValue()).orElse(0);
    }
}
