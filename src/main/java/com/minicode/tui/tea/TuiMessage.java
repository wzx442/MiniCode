package com.minicode.tui.tea;

import com.minicode.llm.LlmEvent;

import java.time.Instant;

public sealed interface TuiMessage {
    record KeyPressed(KeyStroke key) implements TuiMessage {}
    record WindowResized(int width, int height) implements TuiMessage {}
    record StreamReceived(LlmEvent event) implements TuiMessage {}
    record Tick(Instant now) implements TuiMessage {}
    record QuitRequested() implements TuiMessage {}
}
