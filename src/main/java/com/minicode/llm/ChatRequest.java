package com.minicode.llm;

import com.minicode.conversation.ChatMessage;

import java.util.List;
import java.util.Objects;

public record ChatRequest(String systemPrompt, List<ChatMessage> messages) {
    public ChatRequest {
        Objects.requireNonNull(systemPrompt, "systemPrompt");
        Objects.requireNonNull(messages, "messages");
        if (systemPrompt.isBlank()) {
            throw new IllegalArgumentException("systemPrompt 不能为空");
        }
        messages = List.copyOf(messages);
    }
}
