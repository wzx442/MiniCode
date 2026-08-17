package com.minicode.config;

import java.net.URI;
import java.util.Objects;

public final class ProviderConfig {
    private final String name;
    private final ProviderProtocol protocol;
    private final URI baseUrl;
    private final String apiKey;
    private final String model;
    private final boolean thinking;

    public ProviderConfig(String name, ProviderProtocol protocol, URI baseUrl, String apiKey, String model, boolean thinking) {
        this.name = Objects.requireNonNull(name, "name");
        this.protocol = Objects.requireNonNull(protocol, "protocol");
        this.baseUrl = baseUrl;
        this.apiKey = Objects.requireNonNull(apiKey, "apiKey");
        this.model = Objects.requireNonNull(model, "model");
        this.thinking = thinking;
    }

    public String name() { return name; }
    public ProviderProtocol protocol() { return protocol; }
    public URI baseUrl() { return baseUrl; }
    public String apiKey() { return apiKey; }
    public String model() { return model; }
    public boolean thinking() { return thinking; }

    @Override
    public String toString() {
        return "ProviderConfig[name=" + name + ", protocol=" + protocol + ", baseUrl=" + baseUrl
                + ", apiKey=[REDACTED], model=" + model + ", thinking=" + thinking + "]";
    }
}
