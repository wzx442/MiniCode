package com.minicode.llm;

import java.util.Objects;
import java.util.regex.Pattern;

public final class ErrorSanitizer {
    private static final Pattern BEARER = Pattern.compile("(?i)(bearer\\s+)[^\\s,;\\]\\}\"]+");
    private static final Pattern API_KEY_FIELD = Pattern.compile(
            "(?i)((?:api[_-]?key|x-api-key)\\s*[=:]\\s*[\\\"]?)[^\\s,;\\]\\}\"]+");
    private static final Pattern JSON_SECRET = Pattern.compile(
            "(?i)([\\\"](?:api[_-]?key|authorization)[\\\"]\\s*:\\s*[\\\"])[^\\\"]+");

    private ErrorSanitizer() {}

    public static String sanitize(Throwable error, String apiKey) {
        Objects.requireNonNull(error, "error");
        String type = error.getClass().getSimpleName();
        if (type.isBlank()) {
            type = "请求错误";
        }
        String message = error.getMessage();
        if (message == null || message.isBlank()) {
            message = "请求失败，请检查配置与网络后重试";
        }
        message = message.replace('\r', ' ').replace('\n', ' ');
        message = BEARER.matcher(message).replaceAll("$1[REDACTED]");
        message = API_KEY_FIELD.matcher(message).replaceAll("$1[REDACTED]");
        message = JSON_SECRET.matcher(message).replaceAll("$1[REDACTED]");
        if (apiKey != null && !apiKey.isEmpty()) {
            message = message.replaceAll(Pattern.quote(apiKey), "[REDACTED]");
        }
        message = message.replaceAll("\\s{2,}", " ").trim();
        if (message.length() > 400) {
            message = message.substring(0, 397) + "...";
        }
        return type + ": " + message;
    }
}
