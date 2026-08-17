package com.minicode.tui.tea;

public interface Model extends AutoCloseable {
    Command init();
    UpdateResult update(TuiMessage message);
    String view();

    @Override
    default void close() {}
}
