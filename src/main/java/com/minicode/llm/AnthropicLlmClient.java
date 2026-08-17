package com.minicode.llm;

import com.anthropic.client.AnthropicClient;
import com.anthropic.client.okhttp.AnthropicOkHttpClient;
import com.anthropic.core.http.StreamResponse;
import com.anthropic.models.messages.MessageCreateParams;
import com.anthropic.models.messages.RawContentBlockDelta;
import com.anthropic.models.messages.RawMessageStreamEvent;
import com.minicode.config.ProviderConfig;
import com.minicode.conversation.ChatMessage;
import com.minicode.conversation.Role;

import java.util.Objects;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

public final class AnthropicLlmClient implements LlmClient {
    private static final long MAX_OUTPUT_TOKENS = 8192L;
    private static final long THINKING_BUDGET_TOKENS = 1024L;

    private final ProviderConfig provider;
    private final AnthropicClient client;
    private final AtomicBoolean closed = new AtomicBoolean();

    public AnthropicLlmClient(ProviderConfig provider) {
        this.provider = Objects.requireNonNull(provider, "provider");
        AnthropicOkHttpClient.Builder builder = AnthropicOkHttpClient.builder()
                .apiKey(provider.apiKey())
                .maxRetries(0);
        if (provider.baseUrl() != null) {
            builder.baseUrl(provider.baseUrl().toString());
        }
        this.client = builder.build();
    }

    @Override
    public void stream(ChatRequest request, Consumer<LlmEvent> sink) {
        Objects.requireNonNull(request, "request");
        Objects.requireNonNull(sink, "sink");
        if (closed.get()) {
            sink.accept(new LlmEvent.Failed("客户端已关闭"));
            return;
        }

        try {
            MessageCreateParams params = createParams(request);
            try (StreamResponse<RawMessageStreamEvent> response = client.messages().createStreaming(params)) {
                response.stream().forEach(event -> emitText(event, sink));
            }
            sink.accept(new LlmEvent.Completed());
        } catch (RuntimeException exception) {
            sink.accept(new LlmEvent.Failed(ErrorSanitizer.sanitize(exception, provider.apiKey())));
        }
    }

    private MessageCreateParams createParams(ChatRequest request) {
        MessageCreateParams.Builder builder = MessageCreateParams.builder()
                .model(provider.model())
                .maxTokens(MAX_OUTPUT_TOKENS)
                .system(request.systemPrompt());
        for (ChatMessage message : request.messages()) {
            if (message.role() == Role.USER) {
                builder.addUserMessage(message.content());
            } else {
                builder.addAssistantMessage(message.content());
            }
        }
        if (provider.thinking()) {
            builder.enabledThinking(THINKING_BUDGET_TOKENS);
        }
        return builder.build();
    }

    private static void emitText(RawMessageStreamEvent event, Consumer<LlmEvent> sink) {
        event.contentBlockDelta().ifPresent(blockEvent -> {
            RawContentBlockDelta delta = blockEvent.delta();
            if (delta.isText()) {
                String text = delta.asText().text();
                if (!text.isEmpty()) {
                    sink.accept(new LlmEvent.TextDelta(text));
                }
            }
        });
    }

    @Override
    public void close() {
        if (closed.compareAndSet(false, true)) {
            client.close();
        }
    }
}
