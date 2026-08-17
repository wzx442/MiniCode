package com.minicode.config;

import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;
import org.yaml.snakeyaml.error.YAMLException;

import java.io.IOException;
import java.io.Reader;
import java.net.URI;
import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

public final class ConfigLoader {
    private static final Set<String> PROVIDER_FIELDS = Set.of(
            "name", "protocol", "base_url", "api_key", "model", "thinking");

    private ConfigLoader() {}

    public static AppConfig load(Path path) {
        if (path == null || !Files.isRegularFile(path)) {
            throw new ConfigException("配置文件不存在: " + displayPath(path));
        }

        LoaderOptions options = new LoaderOptions();
        options.setAllowDuplicateKeys(false);
        options.setMaxAliasesForCollections(20);
        options.setCodePointLimit(1_000_000);
        Yaml yaml = new Yaml(new SafeConstructor(options));

        try (Reader reader = Files.newBufferedReader(path, StandardCharsets.UTF_8)) {
            Object document = yaml.load(reader);
            return bind(document);
        } catch (ConfigException exception) {
            throw exception;
        } catch (YAMLException exception) {
            throw new ConfigException("YAML 格式错误: " + safeYamlMessage(exception), exception);
        } catch (IOException exception) {
            throw new ConfigException("无法读取配置文件: " + displayPath(path), exception);
        }
    }

    private static AppConfig bind(Object document) {
        if (!(document instanceof Map<?, ?> root)) {
            throw new ConfigException("配置根节点必须是映射");
        }
        Object rawProviders = root.get("providers");
        if (!(rawProviders instanceof List<?> providerList) || providerList.isEmpty()) {
            throw new ConfigException("providers 必须是非空列表");
        }

        List<ProviderConfig> providers = new ArrayList<>();
        for (int index = 0; index < providerList.size(); index++) {
            Object item = providerList.get(index);
            if (!(item instanceof Map<?, ?> map)) {
                throw new ConfigException("providers[" + index + "] 必须是映射");
            }
            providers.add(bindProvider(map, index));
        }
        return new AppConfig(providers);
    }

    private static ProviderConfig bindProvider(Map<?, ?> map, int index) {
        String prefix = "providers[" + index + "]";
        for (Object rawKey : map.keySet()) {
            String key = String.valueOf(rawKey);
            if (!PROVIDER_FIELDS.contains(key)) {
                throw new ConfigException(prefix + " 包含未知字段: " + key);
            }
        }

        String name = requiredText(map, "name", prefix);
        String protocolText = requiredText(map, "protocol", prefix);
        String apiKey = requiredText(map, "api_key", prefix);
        String model = requiredText(map, "model", prefix);
        ProviderProtocol protocol;
        try {
            protocol = ProviderProtocol.fromConfig(protocolText);
        } catch (IllegalArgumentException exception) {
            throw new ConfigException(prefix + ".protocol " + exception.getMessage());
        }

        URI baseUrl = optionalUri(map.get("base_url"), prefix + ".base_url");
        boolean thinking = optionalBoolean(map.get("thinking"), prefix + ".thinking");
        if (protocol == ProviderProtocol.OPENAI_COMPAT && baseUrl == null) {
            throw new ConfigException(prefix + ".base_url 在 openai-compat 协议下不能为空");
        }
        return new ProviderConfig(name, protocol, baseUrl, apiKey, model, thinking);
    }

    private static String requiredText(Map<?, ?> map, String key, String prefix) {
        Object value = map.get(key);
        if (!(value instanceof String text) || text.isBlank()) {
            throw new ConfigException(prefix + "." + key + " 不能为空");
        }
        return text.trim();
    }

    private static URI optionalUri(Object value, String path) {
        if (value == null || (value instanceof String text && text.isBlank())) {
            return null;
        }
        if (!(value instanceof String text)) {
            throw new ConfigException(path + " 必须是字符串");
        }
        try {
            URI uri = new URI(text.trim());
            String scheme = uri.getScheme();
            if (!uri.isAbsolute() || uri.getHost() == null
                    || !("http".equalsIgnoreCase(scheme) || "https".equalsIgnoreCase(scheme))) {
                throw new ConfigException(path + " 必须是绝对 HTTP(S) 地址");
            }
            return uri;
        } catch (URISyntaxException exception) {
            throw new ConfigException(path + " 不是合法 URI");
        }
    }

    private static boolean optionalBoolean(Object value, String path) {
        if (value == null) {
            return false;
        }
        if (!(value instanceof Boolean bool)) {
            throw new ConfigException(path + " 必须是布尔值");
        }
        return bool;
    }

    private static String displayPath(Path path) {
        return path == null ? "<null>" : path.toAbsolutePath().normalize().toString();
    }

    private static String safeYamlMessage(YAMLException exception) {
        String message = exception.getMessage();
        if (message == null || message.isBlank()) {
            return "无法解析配置";
        }
        return message.lines().findFirst().orElse("无法解析配置");
    }
}
