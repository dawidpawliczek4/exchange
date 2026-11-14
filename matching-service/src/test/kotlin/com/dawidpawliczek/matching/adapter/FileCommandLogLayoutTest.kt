package com.dawidpawliczek.matching.adapter

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.io.TempDir
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.Arguments
import org.junit.jupiter.params.provider.MethodSource
import java.nio.file.Files
import java.nio.file.Path
import java.util.HexFormat
import java.util.stream.Stream

class FileCommandLogLayoutTest {
    @TempDir
    lateinit var dir: Path

    private fun journal(): Path = dir.resolve("journal.bin")

    @ParameterizedTest(name = "{0}")
    @MethodSource("fixtures")
    fun `append writes the pinned frame`(
        name: String,
        payload: String,
        layout: String,
    ) {
        val log = FileCommandLog(journal())
        log.append(HEX.parseHex(payload))
        log.sync()
        log.close()

        assertEquals(pinned(layout), HEX.formatHex(Files.readAllBytes(journal())))
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("fixtures")
    fun `replay reads the pinned frame`(
        name: String,
        payload: String,
        layout: String,
    ) {
        Files.write(journal(), HEX.parseHex(pinned(layout)))

        val log = FileCommandLog(journal())
        val replayed = mutableListOf<String>()
        log.replay { replayed.add(HEX.formatHex(it)) }
        log.close()

        assertEquals(listOf(payload), replayed)
    }

    companion object {
        private val HEX = HexFormat.of()

        private fun pinned(layout: String) = layout.replace(Regex("\\s"), "")

        @JvmStatic
        fun fixtures(): Stream<Arguments> =
            Stream.of(
                Arguments.of(
                    "crc check value",
                    "313233343536373839",
                    """
                    00000009
                    cbf43926
                    313233343536373839
                    """,
                ),
                Arguments.of(
                    "cancel record",
                    "001112131415161718212223242526272831323334353637384142434445464748",
                    """
                    00000021
                    57d059a0
                    001112131415161718212223242526272831323334353637384142434445464748
                    """,
                ),
            )
    }
}
