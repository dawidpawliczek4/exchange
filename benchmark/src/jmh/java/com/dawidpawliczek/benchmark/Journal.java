package com.dawidpawliczek.benchmark;

import com.dawidpawliczek.engine.ports.CommandLog;
import com.dawidpawliczek.matching.adapter.FileCommandSegmentedLog;
import com.dawidpawliczek.matching.adapter.SyncMode;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Comparator;

record Journal(CommandLog log, Path dir) implements AutoCloseable {

    private static final Path WAL_DIR = Paths.get(System.getProperty("wal.dir", System.getProperty("java.io.tmpdir")))
            .toAbsolutePath();

    private static final long SEGMENT_BYTES = 64L * 1024 * 1024;

    static Journal open(String wal) throws IOException {
        return switch (wal) {
            case "memory" -> new Journal(new InMemoryCommandLog(), null);
            case "file-none" -> onDisk(SyncMode.NONE);
            case "file-batch" -> onDisk(SyncMode.BATCH);
            case "file-record" -> onDisk(SyncMode.RECORD);
            default -> throw new IllegalArgumentException("unknown wal variant: " + wal);
        };
    }

    private static Journal onDisk(SyncMode syncMode) throws IOException {
        Files.createDirectories(WAL_DIR);
        Path dir = Files.createTempDirectory(WAL_DIR, "benchmark-journal");
        return new Journal(new FileCommandSegmentedLog(dir, SEGMENT_BYTES, syncMode), dir);
    }

    @Override
    public void close() throws IOException {
        log.close();
        if (dir == null) {
            return;
        }
        try (var paths = Files.walk(dir)) {
            for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) {
                Files.delete(path);
            }
        }
    }
}
