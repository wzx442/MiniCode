package com.mewcode.sandbox.windows;

import java.util.List;

/** Windows CreateProcessW command-line quoting compatible with CommandLineToArgvW. */
public final class WindowsCommandLine {
    private WindowsCommandLine() {}

    public static String build(List<String> arguments) {
        if (arguments == null || arguments.isEmpty()) throw new IllegalArgumentException("arguments must not be empty");
        return arguments.stream().map(WindowsCommandLine::quote).collect(java.util.stream.Collectors.joining(" "));
    }

    public static String quote(String argument) {
        if (argument == null) throw new NullPointerException("argument");
        if (!argument.isEmpty() && argument.chars().noneMatch(c -> Character.isWhitespace(c) || c == '"')) {
            return argument;
        }
        StringBuilder result = new StringBuilder("\"");
        int slashes = 0;
        for (int i = 0; i < argument.length(); i++) {
            char c = argument.charAt(i);
            if (c == '\\') {
                slashes++;
            } else if (c == '"') {
                result.append("\\".repeat(slashes * 2 + 1)).append('"');
                slashes = 0;
            } else {
                result.append("\\".repeat(slashes)).append(c);
                slashes = 0;
            }
        }
        result.append("\\".repeat(slashes * 2)).append('"');
        return result.toString();
    }

    public static char[] mutableBuffer(String commandLine) {
        char[] buffer = new char[commandLine.length() + 1];
        commandLine.getChars(0, commandLine.length(), buffer, 0);
        return buffer;
    }
}
