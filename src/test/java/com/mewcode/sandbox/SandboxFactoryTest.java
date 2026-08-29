package com.mewcode.sandbox;

import com.mewcode.sandbox.windows.WindowsSandbox;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class SandboxFactoryTest {
    @Test void selectsMacOs() { assertInstanceOf(SeatbeltSandbox.class, SandboxFactory.createForOs("Mac OS X")); }
    @Test void selectsLinux() { assertInstanceOf(BwrapSandbox.class, SandboxFactory.createForOs("Linux")); }
    @Test void selectsWindowsWithoutLoadingDlls() { assertInstanceOf(WindowsSandbox.class, SandboxFactory.createForOs("Windows 11")); }
    @Test void rejectsUnknownPlatform() { assertNull(SandboxFactory.createForOs("Plan 9")); }
}
