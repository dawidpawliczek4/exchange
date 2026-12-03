package com.dawidpawliczek.engine.ports;

import java.util.Optional;

public interface SnapshotStore {

    void save(byte[] snapshot);

    Optional<byte[]> load();
}
