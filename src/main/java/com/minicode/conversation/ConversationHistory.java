package com.minicode.conversation;

import java.util.ArrayList;
import java.util.List;

public final class ConversationHistory {
    private final List<ChatMessage> messages = new ArrayList<>();

    public void appendUser(String content) {
        messages.add(new ChatMessage(Role.USER, content));
    }

    public void appendAssistant(String content) {
        messages.add(new ChatMessage(Role.ASSISTANT, content));
    }

    public List<ChatMessage> snapshot() {
        return List.copyOf(messages);
    }
}
