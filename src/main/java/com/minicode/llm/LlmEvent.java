package com.minicode.llm;

import java.util.Objects;

public sealed interface LlmEvent {
    record TextDelta(String text) implements LlmEvent {
        public TextDelta {
            Objects.requireNonNull(text, "text");
            if (text.isEmpty()) {
                throw new IllegalArgumentException("text 不能为空");
            }
        }
    }

    record Completed() implements LlmEvent {}

    record Failed(String displayMessage) implements LlmEvent {
        public Failed {
            Objects.requireNonNull(displayMessage, "displayMessage");
            if (displayMessage.isBlank()) {
                throw new IllegalArgumentException("displayMessage 不能为空");
            }
        }
    }
}
