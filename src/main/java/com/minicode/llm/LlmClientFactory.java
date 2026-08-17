package com.minicode.llm;

import com.minicode.config.ConfigException;
import com.minicode.config.ProviderConfig;
import com.minicode.config.ProviderProtocol;

import java.util.Objects;

public final class LlmClientFactory {
    private LlmClientFactory() {}

    public static LlmClient create(ProviderConfig provider) {
        Objects.requireNonNull(provider, "provider");
        if (provider.protocol() == ProviderProtocol.OPENAI_COMPAT && provider.baseUrl() == null) {
            throw new ConfigException("openai-compat provider 必须配置 base_url");
        }
        return switch (provider.protocol()) {
            case ANTHROPIC -> new AnthropicLlmClient(provider);
            case OPENAI, OPENAI_COMPAT -> new OpenAiLlmClient(provider);
        };
    }
}
