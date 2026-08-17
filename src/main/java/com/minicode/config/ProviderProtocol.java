package com.minicode.config;

import java.util.Locale;

public enum ProviderProtocol {
    ANTHROPIC,
    OPENAI,
    OPENAI_COMPAT;

    public static ProviderProtocol fromConfig(String value) {
        if (value == null) {
            throw new IllegalArgumentException("protocol 不能为空");
        }
        return switch (value.trim().toLowerCase(Locale.ROOT)) {
            case "anthropic" -> ANTHROPIC;
            case "openai" -> OPENAI;
            case "openai-compat" -> OPENAI_COMPAT;
            default -> throw new IllegalArgumentException("protocol 必须是 anthropic、openai 或 openai-compat");
        };
    }
}
