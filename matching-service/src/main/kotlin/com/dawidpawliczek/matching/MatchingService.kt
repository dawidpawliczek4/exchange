package com.dawidpawliczek.matching

import java.nio.file.Path

fun main() {
    val dataDir = Path.of(System.getenv("DATA_DIR") ?: ".")
    val runner =
        MatchingRunner(
            bootstrapServers = System.getenv("KAFKA_BOOTSTRAP_SERVERS") ?: "localhost:9092",
            journalPath = dataDir.resolve("journal.bin"),
            snapshotDir = dataDir,
            heartbeatPath = Path.of("/tmp/alive"),
            metricsPort = 9400,
        )
    Runtime.getRuntime().addShutdownHook(Thread { runner.close() })
    runner.start()
    runner.awaitTermination()
}
