package com.dawidpawliczek.matching.adapter

import com.dawidpawliczek.engine.ports.SnapshotStore
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption
import java.util.Optional

class FileSnapshotStore(
    private val dir: Path,
) : SnapshotStore {
    private val file = dir.resolve("snapshot.bin")
    private val temporary = dir.resolve("snapshot.tmp")

    init {
        Files.createDirectories(dir)
    }

    override fun save(snapshot: ByteArray) {
        FileChannel
            .open(
                temporary,
                StandardOpenOption.CREATE,
                StandardOpenOption.WRITE,
                StandardOpenOption.TRUNCATE_EXISTING,
            ).use { channel ->
                val buffer = ByteBuffer.wrap(snapshot)
                while (buffer.hasRemaining()) channel.write(buffer)
                channel.force(true)
            }
        Files.move(temporary, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        FileChannel.open(dir, StandardOpenOption.READ).use { it.force(true) }
    }

    override fun load(): Optional<ByteArray> = if (Files.exists(file)) Optional.of(Files.readAllBytes(file)) else Optional.empty()
}
