package com.minicode.presentation;

public final class Styles {
    public static final String RESET = "\u001B[0m";
    public static final String USER = "\u001B[38;5;81m";
    public static final String ASSISTANT = "\u001B[38;5;252m";
    public static final String ERROR = "\u001B[38;5;203m";
    public static final String BORDER = "\u001B[38;5;240m";
    public static final String MUTED = "\u001B[38;5;245m";
    public static final String STATUS = "\u001B[48;5;236m\u001B[38;5;255m";

    private Styles() {}

    public static String wrap(String style, String text) {
        return style + text + RESET;
    }
}
