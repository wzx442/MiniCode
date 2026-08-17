package com.minicode.presentation;

import com.github.ajalt.mordant.markdown.Markdown;
import com.github.ajalt.mordant.input.InputEvent;
import com.github.ajalt.mordant.input.MouseTracking;
import com.github.ajalt.mordant.rendering.AnsiLevel;
import com.github.ajalt.mordant.rendering.Size;
import com.github.ajalt.mordant.rendering.Theme;
import com.github.ajalt.mordant.terminal.PrintRequest;
import com.github.ajalt.mordant.terminal.Terminal;
import com.github.ajalt.mordant.terminal.TerminalInfo;
import com.github.ajalt.mordant.terminal.TerminalInterface;
import kotlin.time.TimeMark;

public final class MarkdownRenderer {
    private static final int MIN_WIDTH = 20;

    public String render(String markdown, int width) {
        String safe = sanitize(markdown == null ? "" : markdown);
        int safeWidth = Math.max(MIN_WIDTH, width);
        Terminal terminal = new Terminal(
                AnsiLevel.ANSI256,
                Theme.Companion.getDefault(),
                safeWidth,
                null,
                null,
                null,
                null,
                4,
                null,
                new RenderTerminalInterface(safeWidth));
        return terminal.render(new Markdown(safe, false, null));
    }

    public String sanitize(String text) {
        StringBuilder result = new StringBuilder(text.length());
        text.codePoints().forEach(codePoint -> {
            if (codePoint == '\n' || codePoint == '\t' || codePoint >= 0x20 && codePoint != 0x7F) {
                result.appendCodePoint(codePoint);
            }
        });
        return result.toString();
    }

    private static final class RenderTerminalInterface implements TerminalInterface {
        private final int width;

        private RenderTerminalInterface(int width) {
            this.width = width;
        }

        @Override
        public TerminalInfo info(AnsiLevel ansiLevel, Boolean hyperlinks, Boolean interactive, Boolean supportsAnsiCursor) {
            return new TerminalInfo(AnsiLevel.ANSI256, false, false, false, false);
        }

        @Override
        public void completePrintRequest(PrintRequest request) {}

        @Override
        public String readLineOrNull(boolean hideInput) { return null; }

        @Override
        public Size getTerminalSize() { return new Size(width, 24); }

        @Override
        public InputEvent readInputEvent(TimeMark timeout, MouseTracking mouseTracking) { return null; }

        @Override
        public AutoCloseable enterRawMode(MouseTracking mouseTracking) { return () -> {}; }

        @Override
        public boolean shouldAutoUpdateSize() { return false; }
    }
}
