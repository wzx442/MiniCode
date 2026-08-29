package com.mewcode.sandbox;

import java.util.Objects;

/** A fail-closed sandbox error with a stable stage and optional native error code. */
public class SandboxException extends Exception {
    private final SandboxFailureStage stage;
    private final Integer nativeErrorCode;

    public SandboxException(SandboxFailureStage stage, String message) {
        this(stage, message, null, null);
    }

    public SandboxException(SandboxFailureStage stage, String message, Throwable cause) {
        this(stage, message, null, cause);
    }

    public SandboxException(SandboxFailureStage stage, String message, Integer nativeErrorCode, Throwable cause) {
        super(message, cause);
        this.stage = Objects.requireNonNull(stage, "stage");
        this.nativeErrorCode = nativeErrorCode;
    }

    public SandboxFailureStage stage() { return stage; }
    public Integer nativeErrorCode() { return nativeErrorCode; }
}
