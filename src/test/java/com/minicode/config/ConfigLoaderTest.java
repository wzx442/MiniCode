package com.minicode.config;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

class ConfigLoaderTest {
    private static final String SECRET = "unique-secret-value";

    @TempDir
    Path tempDir;

    @Test
    void loadsAllProtocolsAndOptionalFields() throws IOException {
        Path file = write("""
                providers:
                  - name: Claude
                    protocol: anthropic
                    api_key: %s
                    model: claude-test
                    thinking: true
                  - name: OpenAI
                    protocol: openai
                    api_key: openai-secret
                    model: gpt-test
                  - name: Compatible
                    protocol: openai-compat
                    base_url: https://api.deepseek.com
                    api_key: compat-secret
                    model: compat-test
                """.formatted(SECRET));

        AppConfig config = ConfigLoader.load(file);

        assertEquals(3, config.providers().size());
        assertEquals(ProviderProtocol.ANTHROPIC, config.providers().getFirst().protocol());
        assertTrue(config.providers().getFirst().thinking());
        assertEquals("https://api.deepseek.com", config.providers().getLast().baseUrl().toString());
        assertThrows(UnsupportedOperationException.class,
                () -> config.providers().add(config.providers().getFirst()));
        assertFalse(config.providers().getFirst().toString().contains(SECRET));
    }

    @Test
    void treatsExplicitBlankBaseUrlsAsSdkDefaultsForOfficialProtocols() throws IOException {
        Path file = write("""
                providers:
                  - name: Claude
                    protocol: anthropic
                    base_url:
                    api_key: anthropic-placeholder
                    model: claude-test
                  - name: OpenAI
                    protocol: openai
                    base_url: "  "
                    api_key: openai-placeholder
                    model: gpt-test
                """);

        AppConfig config = ConfigLoader.load(file);

        assertNull(config.providers().getFirst().baseUrl());
        assertNull(config.providers().getLast().baseUrl());
    }

    @Test
    void loadsPublishedExampleAsDeepSeekCompatibleProvider() {
        AppConfig config = ConfigLoader.load(Path.of(".minicode", "config.yaml.example"));

        assertEquals(1, config.providers().size());
        ProviderConfig provider = config.providers().getFirst();
        assertEquals("DeepSeek", provider.name());
        assertEquals(ProviderProtocol.OPENAI_COMPAT, provider.protocol());
        assertEquals("https://api.deepseek.com", provider.baseUrl().toString());
        assertEquals("deepseek-v4-flash", provider.model());
        assertFalse(provider.thinking());
        assertTrue(provider.apiKey().startsWith("replace-with-"));
    }

    @Test
    void rejectsMissingFileWithoutStackData() {
        ConfigException error = assertThrows(ConfigException.class,
                () -> ConfigLoader.load(tempDir.resolve("missing.yaml")));
        assertTrue(error.getMessage().contains("配置文件不存在"));
    }

    @Test
    void rejectsBrokenYaml() throws IOException {
        ConfigException error = assertThrows(ConfigException.class,
                () -> ConfigLoader.load(write("providers: [")));
        assertTrue(error.getMessage().contains("YAML 格式错误"));
    }

    @Test
    void rejectsEmptyProviders() throws IOException {
        assertMessage("providers 必须是非空列表", "providers: []");
    }

    @Test
    void rejectsEachMissingRequiredField() throws IOException {
        for (String field : new String[]{"name", "protocol", "api_key", "model"}) {
            assertMessage("providers[0]." + field + " 不能为空", providerWithout(field));
        }
    }

    @Test
    void rejectsInvalidProtocolAndUris() throws IOException {
        assertMessage("protocol 必须是", validProvider().replace("protocol: anthropic", "protocol: other"));
        assertMessage("必须是绝对 HTTP(S) 地址",
                validProvider().replace("    model: test-model\n", "    model: test-model\n    base_url: relative/path\n"));
        assertMessage("openai-compat 协议下不能为空",
                validProvider().replace("protocol: anthropic", "protocol: openai-compat"));
        assertMessage("openai-compat 协议下不能为空", """
                providers:
                  - name: Compatible
                    protocol: openai-compat
                    base_url:
                    api_key: placeholder
                    model: test-model
                """);
    }

    @Test
    void rejectsUnknownFieldsAndNonBooleanThinking() throws IOException {
        assertMessage("未知字段", validProvider() + "    extra: value\n");
        assertMessage("thinking 必须是布尔值", validProvider() + "    thinking: yes-please\n");
    }

    private void assertMessage(String expected, String yaml) throws IOException {
        ConfigException error = assertThrows(ConfigException.class, () -> ConfigLoader.load(write(yaml)));
        assertTrue(error.getMessage().contains(expected), error::getMessage);
        assertFalse(error.getMessage().contains(SECRET));
    }

    private Path write(String content) throws IOException {
        Path path = tempDir.resolve("config-" + System.nanoTime() + ".yaml");
        return Files.writeString(path, content);
    }

    private String validProvider() {
        return """
                providers:
                  - name: Test
                    protocol: anthropic
                    api_key: %s
                    model: test-model
                """.formatted(SECRET);
    }

    private String valueFor(String field) {
        return switch (field) {
            case "name" -> "Test";
            case "protocol" -> "anthropic";
            case "api_key" -> SECRET;
            case "model" -> "test-model";
            default -> throw new IllegalArgumentException(field);
        };
    }

    private String providerWithout(String omittedField) {
        StringBuilder yaml = new StringBuilder("providers:\n");
        boolean first = true;
        for (String field : new String[]{"name", "protocol", "api_key", "model"}) {
            if (field.equals(omittedField)) {
                continue;
            }
            yaml.append(first ? "  - " : "    ")
                    .append(field).append(": ").append(valueFor(field)).append('\n');
            first = false;
        }
        return yaml.toString();
    }
}
