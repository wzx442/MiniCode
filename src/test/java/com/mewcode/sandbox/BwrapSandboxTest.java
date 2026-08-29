package com.mewcode.sandbox;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class BwrapSandboxTest {
    @Test void wrapperKeepsRootReadonlyAndDenyAfterAllow() {
        String wrapped = BwrapSandbox.wrap("printf ok", new SandboxConfig(
                List.of("/project"), List.of("/project/config"), false));
        assertTrue(wrapped.contains("--ro-bind / /"));
        assertTrue(wrapped.indexOf("--bind /project /project")
                < wrapped.indexOf("--ro-bind /project/config /project/config"));
        assertTrue(wrapped.contains("--unshare-net"));
    }

    @Test void networkEnabledDoesNotUnshareNetwork() {
        assertFalse(BwrapSandbox.wrap("true", new SandboxConfig(List.of(), List.of(), true))
                .contains("--unshare-net"));
    }
}
