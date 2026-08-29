package com.mewcode.sandbox;

import java.io.InputStream;
import java.util.concurrent.TimeUnit;

/** Process whose entire sandboxed process tree can be controlled. */
public interface SandboxProcess extends AutoCloseable {
    InputStream combinedOutput();
    boolean waitFor(long timeout, TimeUnit unit) throws InterruptedException, SandboxException;
    int exitValue() throws SandboxException;
    void terminateTree();
    boolean isAlive();
    @Override void close();
}
