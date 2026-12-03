package com.dawidpawliczek.engine.ports;

import java.util.Optional;

public final class NoSnapshotStore implements SnapshotStore {

    @Override
    public void save(byte[] snapshot) {
        throw new IllegalStateException("no snapshot store configured");
    }

    @Override
    public Optional<byte[]> load() {
        return Optional.empty();
    }
}
