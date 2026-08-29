package com.mewcode.sandbox;

import java.nio.file.Path;
import java.util.Objects;

/** Immutable command launch request shared by every OS implementation. */
public record SandboxLaunchRequest(String command, Path workDir, SandboxConfig config) {
    public SandboxLaunchRequest {
        if (command == null || command.isBlank()) throw new IllegalArgumentException("command must not be blank");
        workDir = Objects.requireNonNull(workDir, "workDir").toAbsolutePath().normalize();
        config = Objects.requireNonNull(config, "config");
    }
}
