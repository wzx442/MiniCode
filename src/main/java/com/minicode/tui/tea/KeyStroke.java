package com.minicode.tui.tea;

import java.util.Objects;

public record KeyStroke(Type type, String text) {
    public enum Type {
        CHARACTER,
        UP,
        DOWN,
        LEFT,
        RIGHT,
        ENTER,
        ALT_ENTER,
        BACKSPACE,
        CTRL_C,
        SCROLL_UP,
        SCROLL_DOWN
    }

    public KeyStroke {
        Objects.requireNonNull(type, "type");
        text = text == null ? "" : text;
        if (type == Type.CHARACTER && text.isEmpty()) {
            throw new IllegalArgumentException("字符按键必须包含文本");
        }
    }

    public static KeyStroke character(String text) {
        return new KeyStroke(Type.CHARACTER, text);
    }

    public static KeyStroke of(Type type) {
        return new KeyStroke(type, "");
    }
}
