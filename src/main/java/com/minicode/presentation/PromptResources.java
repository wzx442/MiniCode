package com.minicode.presentation;

import java.nio.file.Path;
import java.util.Objects;

public final class PromptResources {
    private static final String SYSTEM_PROMPT = """
            你是 MiniCode 中的终端对话助手。
            请直接、准确地回答用户问题；需要展示结构时使用 Markdown。
            不要声称拥有当前程序未提供的外部能力。
            """.strip();

    public String systemPrompt() {
        return SYSTEM_PROMPT;
    }

    public String banner(String version, Path workingDirectory) {
        Objects.requireNonNull(version, "version");
        Objects.requireNonNull(workingDirectory, "workingDirectory");
        return """
                 /\\_/\\
                ( o.o )   MiniCode %s
                 > ^ <
                %s
                """.formatted(version, workingDirectory.toAbsolutePath().normalize()).stripTrailing();
    }
}
