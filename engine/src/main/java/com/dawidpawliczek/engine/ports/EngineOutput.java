package com.dawidpawliczek.engine.ports;

import com.dawidpawliczek.engine.fact.Fact;
import java.util.List;

public interface EngineOutput {
    void emit(long timestamp, List<Fact> facts);

    default byte[] checkpoint() {
        return new byte[0];
    }

    // todo implement that function in impls
    default void writeFromCheckpoint(byte[] state) { }
}
