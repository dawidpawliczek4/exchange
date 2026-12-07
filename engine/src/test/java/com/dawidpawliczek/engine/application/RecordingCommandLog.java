package com.dawidpawliczek.engine.application;

import com.dawidpawliczek.engine.ports.CommandLog;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

final class RecordingCommandLog implements CommandLog {

    private final List<byte[]> entries = new ArrayList<>();
    private final List<Long> positions = new ArrayList<>();
    private long replayedFrom = -1;

    @Override
    public synchronized void append(long position, byte[] payload) {
        positions.add(position);
        entries.add(payload.clone());
    }

    @Override
    public void sync() {}

    @Override
    public synchronized long replay(long from, Consumer<byte[]> handler) {
        replayedFrom = from;
        for (int i = (int) from; i < entries.size(); i++) {
            handler.accept(entries.get(i).clone());
        }
        return entries.size();
    }

    synchronized List<Long> positions() {
        return List.copyOf(positions);
    }

    synchronized long replayedFrom() {
        return replayedFrom;
    }

    synchronized int size() {
        return entries.size();
    }

    synchronized RecordingCommandLog copy() {
        var copy = new RecordingCommandLog();
        for (byte[] entry : entries) {
            copy.entries.add(entry.clone());
        }
        copy.positions.addAll(positions);
        return copy;
    }
}
