package com.minicode.config;

import java.util.List;
import java.util.Objects;

public record AppConfig(List<ProviderConfig> providers) {
    public AppConfig {
        Objects.requireNonNull(providers, "providers");
        providers = List.copyOf(providers);
        if (providers.isEmpty()) {
            throw new IllegalArgumentException("providers 不能为空");
        }
    }
}
