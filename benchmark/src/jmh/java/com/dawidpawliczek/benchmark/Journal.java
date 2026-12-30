package com.dawidpawliczek.benchmark;

import com.dawidpawliczek.engine.ports.CommandLog;
import com.dawidpawliczek.matching.adapter.FileCommandSegmentedLog;
import com.dawidpawliczek.matching.adapter.InMemoryCommandLog;
import com.dawidpawliczek.matching.adapter.SyncMode;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.Objects;

public record Journal(CommandLog log, Path dir) implements AutoCloseable {

    public enum Wal {
        Memory,
        FileNone,
        FileBatch,
        FileRecord
    }

    private static final Path WAL_DIR =
            Path.of(Objects.requireNonNull(System.getProperty("wal.dir"))).toAbsolutePath();

    private static final long SEGMENT_BYTES = 64L * 1024 * 1024;

    static Journal open(Wal wal) throws IOException {
        Path dir = Files.createTempDirectory(WAL_DIR, "journal-");
        CommandLog log =
                switch (wal) {
                    case Memory -> new InMemoryCommandLog();
                    case FileNone -> new FileCommandSegmentedLog(dir, SEGMENT_BYTES, SyncMode.NONE);
                    case FileBatch -> new FileCommandSegmentedLog(dir, SEGMENT_BYTES, SyncMode.BATCH);
                    case FileRecord -> new FileCommandSegmentedLog(dir, SEGMENT_BYTES, SyncMode.RECORD);
                };
        return new Journal(log, dir);
    }

    @Override
    public void close() throws IOException {
        log.close();
        try (var paths = Files.walk(dir)) {
            for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) {
                Files.delete(path);
            }
        }
    }
}
