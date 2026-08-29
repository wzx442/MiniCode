package com.mewcode.sandbox;

import java.util.Objects;

/** Result of probing whether a sandbox implementation can enforce its policy. */
public record SandboxAvailability(boolean available, SandboxFailureStage stage, String message) {
    public SandboxAvailability {
        message = Objects.requireNonNullElse(message, "");
        if (available && stage != null) {
            throw new IllegalArgumentException("An available sandbox cannot have a failure stage");
        }
        if (!available && stage == null) {
            throw new IllegalArgumentException("An unavailable sandbox requires a failure stage");
        }
    }

    public static SandboxAvailability ready() {
        return new SandboxAvailability(true, null, "available");
    }

    public static SandboxAvailability unavailable(SandboxFailureStage stage, String message) {
        return new SandboxAvailability(false, Objects.requireNonNull(stage), message);
    }
}
