package com.minicode.llm;

import java.util.function.Consumer;

public interface LlmClient extends AutoCloseable {
    void stream(ChatRequest request, Consumer<LlmEvent> sink);

    @Override
    void close();
}
