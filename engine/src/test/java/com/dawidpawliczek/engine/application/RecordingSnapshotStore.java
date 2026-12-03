package com.dawidpawliczek.engine.application;

import com.dawidpawliczek.engine.ports.SnapshotStore;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.Optional;

final class RecordingSnapshotStore implements SnapshotStore {

    private byte[] stored;
    private boolean failing;

    RecordingSnapshotStore() {}

    RecordingSnapshotStore(byte[] stored) {
        this.stored = stored.clone();
    }

    @Override
    public synchronized void save(byte[] snapshot) {
        if (failing) {
            throw new UncheckedIOException(new IOException("disk full"));
        }
        stored = snapshot.clone();
    }

    @Override
    public synchronized Optional<byte[]> load() {
        return Optional.ofNullable(stored).map(byte[]::clone);
    }

    synchronized byte[] stored() {
        return stored == null ? null : stored.clone();
    }

    synchronized void failSaves(boolean failing) {
        this.failing = failing;
    }
}
