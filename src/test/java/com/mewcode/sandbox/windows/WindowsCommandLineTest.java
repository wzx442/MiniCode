package com.mewcode.sandbox.windows;

import org.junit.jupiter.api.Test;

import java.util.List;
import com.sun.jna.Native;

import static org.junit.jupiter.api.Assertions.assertEquals;

class WindowsCommandLineTest {
    @Test void quotesEmptyAndWhitespace() {
        assertEquals("\"\"", WindowsCommandLine.quote(""));
        assertEquals("\"two words\"", WindowsCommandLine.quote("two words"));
    }

    @Test void escapesQuotesAndTrailingBackslashes() {
        assertEquals("\"a\\\"b\"", WindowsCommandLine.quote("a\"b"));
        assertEquals("\"path with space\\\\\"", WindowsCommandLine.quote("path with space\\"));
    }

    @Test void preservesUnicodeDollarAndNewlinesAsOneArgument() {
        assertEquals("\"你好 $x\nnext\"", WindowsCommandLine.quote("你好 $x\nnext"));
    }

    @Test void buildsBashArgv() {
        assertEquals("C:\\Git\\bash.exe -c \"echo hello\"",
                WindowsCommandLine.build(List.of("C:\\Git\\bash.exe", "-c", "echo hello")));
    }

    @Test void nativeStructuresMatchWindowsX64Abi() {
        if (Native.POINTER_SIZE == 8) {
            assertEquals(112, new WindowsNativeApi.STARTUPINFOEX().size());
            assertEquals(24, new WindowsNativeApi.SECURITY_CAPABILITIES().size());
            assertEquals(16, new WindowsNativeApi.SID_AND_ATTRIBUTES().size());
        }
    }
}
