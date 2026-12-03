package com.dawidpawliczek.engine.ports;

import com.dawidpawliczek.engine.fact.Fact;
import java.util.List;

public interface EngineOutput {
    void emit(long timestamp, List<Fact> facts);

    default byte[] checkpoint() {
        return new byte[0];
    }

    default void restore(byte[] state) {}
}
