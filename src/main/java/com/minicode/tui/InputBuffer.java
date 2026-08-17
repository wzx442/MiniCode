package com.minicode.tui;

public final class InputBuffer {
    private final StringBuilder text = new StringBuilder();
    private int cursor;

    public String text() {
        return text.toString();
    }

    public boolean isBlank() {
        return text.toString().isBlank();
    }

    public int cursor() {
        return cursor;
    }

    public void insert(String value) {
        if (value == null || value.isEmpty()) {
            return;
        }
        text.insert(cursor, value);
        cursor += value.length();
    }

    public void insertNewline() {
        insert("\n");
    }

    public void backspace() {
        if (cursor == 0) {
            return;
        }
        int previous = text.offsetByCodePoints(cursor, -1);
        text.delete(previous, cursor);
        cursor = previous;
    }

    public void moveLeft() {
        if (cursor > 0) {
            cursor = text.offsetByCodePoints(cursor, -1);
        }
    }

    public void moveRight() {
        if (cursor < text.length()) {
            cursor = text.offsetByCodePoints(cursor, 1);
        }
    }

    public String takeAndClear() {
        String value = text();
        clear();
        return value;
    }

    public void clear() {
        text.setLength(0);
        cursor = 0;
    }
}
