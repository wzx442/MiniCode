package com.minicode.tui.tea;

import java.util.Objects;

public record UpdateResult(Model model, Command command) {
    public UpdateResult {
        Objects.requireNonNull(model, "model");
        command = command == null ? Command.none() : command;
    }
}
