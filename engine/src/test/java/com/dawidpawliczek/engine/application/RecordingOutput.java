package com.dawidpawliczek.engine.application;

import com.dawidpawliczek.engine.fact.Fact;
import com.dawidpawliczek.engine.ports.EngineOutput;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;

final class RecordingOutput implements EngineOutput {

    record Emitted(long timestamp, List<Fact> facts) {}

    private final List<Emitted> emitted = new ArrayList<>();
    private long factCount = 0;

    @Override
    public synchronized void emit(long timestamp, List<Fact> facts) {
        factCount += facts.size();
        emitted.add(new Emitted(timestamp, List.copyOf(facts)));
    }

    @Override
    public synchronized byte[] checkpoint() {
        return ByteBuffer.allocate(Long.BYTES).putLong(factCount).array();
    }

    @Override
    public synchronized void restore(byte[] state) {
        factCount = ByteBuffer.wrap(state).getLong();
    }

    synchronized long factCount() {
        return factCount;
    }

    synchronized List<Emitted> drainEmitted() {
        var out = List.copyOf(emitted);
        emitted.clear();
        return out;
    }

    List<Fact> drainAll() {
        return drainEmitted().stream().flatMap(e -> e.facts().stream()).toList();
    }
}
