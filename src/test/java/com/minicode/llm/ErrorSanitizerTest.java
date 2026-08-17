package com.minicode.llm;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class ErrorSanitizerTest {
    private static final String SECRET = "sk-unique-secret";

    @Test
    void removesKnownSecretShapesAndStackLines() {
        RuntimeException error = new RuntimeException(
                "HTTP 401 Bearer " + SECRET + " api_key=" + SECRET
                        + " {\"authorization\":\"" + SECRET + "\"}\n at hidden.Stack");

        String sanitized = ErrorSanitizer.sanitize(error, SECRET);

        assertTrue(sanitized.contains("HTTP 401"));
        assertFalse(sanitized.contains(SECRET));
        assertFalse(sanitized.contains("\n"));
        assertTrue(sanitized.contains("[REDACTED]"));
    }

    @Test
    void suppliesFallbackAndTruncatesLongMessages() {
        String fallback = ErrorSanitizer.sanitize(new RuntimeException(), SECRET);
        assertTrue(fallback.contains("请求失败"));

        String longResult = ErrorSanitizer.sanitize(new RuntimeException("x".repeat(1000)), SECRET);
        assertTrue(longResult.length() < 450);
    }
}
