package com.minicode.llm;

import com.minicode.config.ProviderConfig;
import com.minicode.config.ProviderProtocol;
import com.minicode.conversation.ChatMessage;
import com.minicode.conversation.Role;
import com.openai.client.OpenAIClient;
import com.openai.client.okhttp.OpenAIOkHttpClient;
import com.openai.core.http.StreamResponse;
import com.openai.models.chat.completions.ChatCompletionChunk;
import com.openai.models.chat.completions.ChatCompletionCreateParams;

import java.util.Objects;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

public final class OpenAiLlmClient implements LlmClient {
    private static final long MAX_OUTPUT_TOKENS = 8192L;

    private final ProviderConfig provider;
    private final OpenAIClient client;
    private final AtomicBoolean closed = new AtomicBoolean();

    public OpenAiLlmClient(ProviderConfig provider) {
        this.provider = Objects.requireNonNull(provider, "provider");
        OpenAIOkHttpClient.Builder builder = OpenAIOkHttpClient.builder()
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
            ChatCompletionCreateParams params = createParams(request);
            try (StreamResponse<ChatCompletionChunk> response =
                         client.chat().completions().createStreaming(params)) {
                response.stream().forEach(chunk -> chunk.choices().forEach(choice ->
                        choice.delta().content().filter(text -> !text.isEmpty())
                                .ifPresent(text -> sink.accept(new LlmEvent.TextDelta(text)))));
            }
            sink.accept(new LlmEvent.Completed());
        } catch (RuntimeException exception) {
            sink.accept(new LlmEvent.Failed(ErrorSanitizer.sanitize(exception, provider.apiKey())));
        }
    }

    private ChatCompletionCreateParams createParams(ChatRequest request) {
        ChatCompletionCreateParams.Builder builder = ChatCompletionCreateParams.builder()
                .model(provider.model())
                .addSystemMessage(request.systemPrompt());
        if (provider.protocol() == ProviderProtocol.OPENAI_COMPAT) {
            builder.maxTokens(MAX_OUTPUT_TOKENS);
        } else {
            builder.maxCompletionTokens(MAX_OUTPUT_TOKENS);
        }
        for (ChatMessage message : request.messages()) {
            if (message.role() == Role.USER) {
                builder.addUserMessage(message.content());
            } else {
                builder.addAssistantMessage(message.content());
            }
        }
        return builder.build();
    }

    @Override
    public void close() {
        if (closed.compareAndSet(false, true)) {
            client.close();
        }
    }
}
