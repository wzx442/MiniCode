package com.minicode.tui;

import java.util.Objects;

public record ChatEntry(Kind kind, String content) {
    public enum Kind { USER, ASSISTANT, ERROR }

    public ChatEntry {
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(content, "content");
    }
}
