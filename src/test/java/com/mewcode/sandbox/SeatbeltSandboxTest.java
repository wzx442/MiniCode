package com.mewcode.sandbox;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class SeatbeltSandboxTest {
    @Test void profileKeepsDenyAfterAllowAndBlocksNetwork() {
        String profile = SeatbeltSandbox.buildProfile(new SandboxConfig(
                List.of("/project"), List.of("/project/.mewcode/config.yaml"), false));
        assertTrue(profile.indexOf("(allow file-write*") < profile.indexOf("(deny file-write*"));
        assertTrue(profile.contains("(deny network*)"));
    }

    @Test void enabledNetworkKeepsExistingSemantics() {
        assertTrue(SeatbeltSandbox.buildProfile(new SandboxConfig(List.of(), List.of(), true))
                .contains("(allow network*)"));
    }
}
