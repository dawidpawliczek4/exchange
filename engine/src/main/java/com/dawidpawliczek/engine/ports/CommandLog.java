package com.dawidpawliczek.engine.ports;

import java.util.function.Consumer;

public interface CommandLog {
    void append(long position, byte[] payload);

    void sync();

    long replay(long from, Consumer<byte[]> handler);

    default void close() {}
}
