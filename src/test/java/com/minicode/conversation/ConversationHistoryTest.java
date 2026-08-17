package com.minicode.conversation;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class ConversationHistoryTest {
    @Test
    void keepsOrderAndReturnsStableImmutableSnapshots() {
        ConversationHistory history = new ConversationHistory();
        history.appendUser("第一问");
        List<ChatMessage> first = history.snapshot();
        history.appendAssistant("第一答");
        history.appendUser("第二问");

        assertEquals(List.of(new ChatMessage(Role.USER, "第一问")), first);
        assertEquals(List.of(Role.USER, Role.ASSISTANT, Role.USER),
                history.snapshot().stream().map(ChatMessage::role).toList());
        assertThrows(UnsupportedOperationException.class,
                () -> history.snapshot().add(new ChatMessage(Role.ASSISTANT, "非法修改")));
    }

    @Test
    void rejectsEmptyMessages() {
        ConversationHistory history = new ConversationHistory();
        assertThrows(IllegalArgumentException.class, () -> history.appendUser(""));
        assertThrows(NullPointerException.class, () -> history.appendAssistant(null));
    }
}
