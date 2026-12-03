package com.dawidpawliczek.matching.adapter

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path

class FileSnapshotStoreTest {
    @TempDir
    lateinit var dir: Path

    private fun payload(seed: Int): ByteArray = ByteArray(64) { (seed + it).toByte() }

    @Test
    fun loadIsEmptyBeforeTheFirstSave() {
        assertFalse(FileSnapshotStore(dir).load().isPresent)
    }

    @Test
    fun saveAndLoadRoundTripAcrossInstances() {
        FileSnapshotStore(dir).save(payload(1))

        assertEquals(payload(1).toList(), FileSnapshotStore(dir).load().get().toList())
    }

    @Test
    fun saveReplacesTheSnapshotAndLeavesNoTemporaryFile() {
        val store = FileSnapshotStore(dir)
        store.save(payload(1))
        store.save(payload(2))

        assertEquals(payload(2).toList(), store.load().get().toList())
        assertEquals(listOf("snapshot.bin"), Files.list(dir).use { files -> files.map { it.fileName.toString() }.toList() })
    }

    @Test
    fun aLeftoverTemporaryFileIsIgnored() {
        Files.write(dir.resolve("snapshot.tmp"), payload(9))

        assertFalse(FileSnapshotStore(dir).load().isPresent)
    }

    @Test
    fun createsAMissingDirectory() {
        val nested = dir.resolve("data").resolve("snapshots")
        FileSnapshotStore(nested).save(payload(3))

        assertTrue(Files.exists(nested.resolve("snapshot.bin")))
    }
}
