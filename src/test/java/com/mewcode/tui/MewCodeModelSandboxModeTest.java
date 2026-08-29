package com.mewcode.tui;

import com.mewcode.permission.PermissionChecker;
import com.mewcode.permission.PermissionMode;
import com.mewcode.sandbox.*;
import com.mewcode.tool.ToolRegistry;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

class MewCodeModelSandboxModeTest {
    @Test void defaultsOffAndSwitchesAllThreeModes() throws Exception {
        MewCodeModel model = new MewCodeModel(List.of(), List.of(), List.of(), false);
        set(model, "registry", ToolRegistry.createDefault());
        set(model, "permChecker", new PermissionChecker(PermissionMode.DEFAULT,
                Path.of(System.getProperty("user.dir"))));
        set(model, "sandboxInstance", new AvailableFakeSandbox());

        assertEquals("已关闭", status(model));
        switchMode(model, 1);
        assertEquals("已开启（沙箱 + 自动放行）", status(model));
        switchMode(model, 2);
        assertEquals("已开启（沙箱 + 常规权限）", status(model));
        switchMode(model, 3);
        assertEquals("已关闭", status(model));
    }

    private static String status(MewCodeModel model) throws Exception {
        Method method = MewCodeModel.class.getDeclaredMethod("getSandboxStatus");
        method.setAccessible(true);
        return (String) method.invoke(model);
    }

    private static void switchMode(MewCodeModel model, int mode) throws Exception {
        Method method = MewCodeModel.class.getDeclaredMethod("switchSandboxMode", int.class);
        method.setAccessible(true);
        method.invoke(model, mode);
    }

    private static void set(MewCodeModel model, String name, Object value) throws Exception {
        Field field = MewCodeModel.class.getDeclaredField(name);
        field.setAccessible(true);
        field.set(model, value);
    }

    private static final class AvailableFakeSandbox implements Sandbox {
        public SandboxAvailability availability() { return SandboxAvailability.ready(); }
        public SandboxProcess launch(SandboxLaunchRequest request) {
            throw new AssertionError("Mode switching must not launch a process");
        }
    }
}
