package com.dawidpawliczek.benchmark;

import com.dawidpawliczek.engine.ports.CommandLog;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

public final class InMemoryCommandLog implements CommandLog {

    private final List<byte[]> entries = new ArrayList<>();

    @Override
    public synchronized void append(long position, byte[] payload) {
        entries.add(payload.clone());
    }

    @Override
    public void sync() {}

    @Override
    public synchronized long replay(long from, Consumer<byte[]> handler) {
        for (int i = (int) from; i < entries.size(); i++) {
            handler.accept(entries.get(i).clone());
        }
        return entries.size();
    }

    @Override
    public void discardBefore(long position) {}
}
