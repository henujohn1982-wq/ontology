package com.item.platform.common.llm;

import dev.ai4j.openai4j.DefaultOpenAiClient;
import dev.ai4j.openai4j.OpenAiClient;
import dev.ai4j.openai4j.SyncOrAsyncOrStreaming;
import dev.ai4j.openai4j.chat.ChatCompletionRequest;
import dev.ai4j.openai4j.chat.ChatCompletionResponse;
import dev.ai4j.openai4j.spi.OpenAiClientBuilderFactory;

import java.util.HashMap;
import java.util.UUID;

/** openai4j 0.23 SPI: reuse the HTTP client and add a fresh header per chat request/retry. */
public final class TrackingOpenAiClientBuilderFactory implements OpenAiClientBuilderFactory {
    public static final String TRACKING_HEADER = "__platform_gateway_track_id";

    @Override
    public OpenAiClient.Builder<?, ?> get() { return new Builder(); }

    private static final class Builder extends OpenAiClient.Builder<OpenAiClient, Builder> {
        @Override
        public OpenAiClient build() {
            DefaultOpenAiClient.Builder delegate = DefaultOpenAiClient.builder();
            // Preserve all options supplied by LangChain4j; only explicitly opted-in chat clients are wrapped.
            delegate.baseUrl = baseUrl;
            delegate.organizationId = organizationId;
            delegate.apiVersion = apiVersion;
            delegate.openAiApiKey = openAiApiKey;
            delegate.azureApiKey = azureApiKey;
            delegate.callTimeout = callTimeout;
            delegate.connectTimeout = connectTimeout;
            delegate.readTimeout = readTimeout;
            delegate.writeTimeout = writeTimeout;
            delegate.proxy = proxy;
            delegate.userAgent = userAgent;
            delegate.logRequests = logRequests;
            delegate.logResponses = logResponses;
            delegate.logLevel = logLevel;
            delegate.logStreamingResponses = logStreamingResponses;
            delegate.persistTo = persistTo;
            delegate.customHeaders = customHeaders == null ? new HashMap<>() : new HashMap<>(customHeaders);
            boolean enabled = "true".equals(delegate.customHeaders.remove(TRACKING_HEADER));
            OpenAiClient client = delegate.build();
            return enabled ? new TrackingClient(client) : client;
        }
    }

    private static final class TrackingClient extends OpenAiClient {
        private final OpenAiClient delegate;

        private TrackingClient(OpenAiClient delegate) { this.delegate = delegate; }

        private OpenAiClientContext tracked(OpenAiClientContext original) {
            String trackId = UUID.randomUUID().toString().replace("-", "");
            ModelTrackIds.record(trackId);
            return OpenAiClientContext.create().addHeaders(original.headers()).addHeader("trackId", trackId);
        }

        @Override
        public SyncOrAsyncOrStreaming<ChatCompletionResponse> chatCompletion(
                OpenAiClientContext context, ChatCompletionRequest request) {
            return delegate.chatCompletion(tracked(context), request);
        }

        @Override
        public SyncOrAsyncOrStreaming<String> chatCompletion(OpenAiClientContext context, String message) {
            return delegate.chatCompletion(tracked(context), message);
        }

        @Override
        public void shutdown() { delegate.shutdown(); }
    }
}
