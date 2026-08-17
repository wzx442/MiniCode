package com.minicode.presentation;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class MarkdownRendererTest {
    private final MarkdownRenderer renderer = new MarkdownRenderer();

    @Test
    void rendersCommonMarkdownAtRequestedWidths() {
        String markdown = "**强调**\n\n- 列表项\n\n```java\nint n = 1;\n```";

        String wide = renderer.render(markdown, 80);
        String narrow = renderer.render(markdown, 10);

        assertTrue(wide.contains("强调"));
        assertTrue(wide.contains("列表项"));
        assertTrue(wide.contains("int n = 1"));
        assertTrue(narrow.contains("强调"));
    }

    @Test
    void stripsUntrustedControlSequencesButKeepsUnicodeAndWhitespace() {
        String dangerous = "青猫\u001B[2J\u0007\n下一行\t值";
        String sanitized = renderer.sanitize(dangerous);
        String rendered = renderer.render(dangerous, 60);

        assertEquals("青猫[2J\n下一行\t值", sanitized);
        assertFalse(rendered.contains("\u001B[2J"));
        assertTrue(rendered.contains("青猫"));
        assertTrue(rendered.contains("下一行"));
    }
}
