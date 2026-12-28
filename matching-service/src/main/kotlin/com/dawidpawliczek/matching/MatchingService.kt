package com.dawidpawliczek.matching

import com.dawidpawliczek.matching.adapter.SyncMode
import java.lang.System.Logger.Level
import java.nio.file.Path
import kotlin.system.exitProcess

fun main() {
    val dataDir = Path.of(System.getenv("DATA_DIR") ?: ".")
    val runner =
        MatchingRunner(
            bootstrapServers = System.getenv("KAFKA_BOOTSTRAP_SERVERS") ?: "localhost:9092",
            dataDir = dataDir,
            heartbeatPath = Path.of("/tmp/alive"),
            metricsPort = 9400,
            checkpointEveryRecords = System.getenv("CHECKPOINT_EVERY_RECORDS")?.toLong() ?: 1_000_000,
            syncMode = SyncMode.valueOf((System.getenv("WAL_SYNC") ?: "batch").uppercase()),
        )
    Runtime.getRuntime().addShutdownHook(Thread { runner.close() })
    try {
        runner.start()
        runner.awaitTermination()
    } catch (e: Exception) {
        System.getLogger("MatchingService").log(Level.ERROR, "matching service failed", e)
        exitProcess(1)
    }
}
