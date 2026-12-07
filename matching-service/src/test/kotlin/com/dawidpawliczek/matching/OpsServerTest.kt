package com.dawidpawliczek.matching

import com.dawidpawliczek.engine.application.CheckpointResult
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.util.concurrent.CompletableFuture

class OpsServerTest {
    private val client = HttpClient.newHttpClient()

    private fun withServer(
        checkpoint: () -> CompletableFuture<CheckpointResult> = { CompletableFuture.completedFuture(CheckpointResult(7, 120, 3)) },
        block: (OpsServer) -> Unit,
    ) = OpsServer(0, { "exchange_commands_processed_total 4.0\n" }, checkpoint).use(block)

    private fun send(
        server: OpsServer,
        method: String,
        path: String,
    ): HttpResponse<String> =
        client.send(
            HttpRequest
                .newBuilder(URI.create("http://localhost:${server.port}$path"))
                .method(method, HttpRequest.BodyPublishers.noBody())
                .build(),
            HttpResponse.BodyHandlers.ofString(),
        )

    @Test
    fun metricsAreServedAsText() =
        withServer { server ->
            val response = send(server, "GET", "/metrics")

            assertEquals(200, response.statusCode())
            assertEquals("exchange_commands_processed_total 4.0\n", response.body())
            assertEquals("text/plain; version=0.0.4; charset=utf-8", response.headers().firstValue("Content-Type").get())
        }

    @Test
    fun aCheckpointRequestReturnsItsResult() =
        withServer { server ->
            val response = send(server, "POST", "/checkpoint")

            assertEquals(200, response.statusCode())
            assertEquals("checkpoint at journal position 7: 120 bytes in 3 ms\n", response.body())
        }

    @Test
    fun aFailedCheckpointIsAServerError() =
        withServer(checkpoint = { CompletableFuture.failedFuture(IllegalStateException("engine stopped")) }) { server ->
            val response = send(server, "POST", "/checkpoint")

            assertEquals(500, response.statusCode())
            assertEquals("checkpoint failed: engine stopped\n", response.body())
        }

    @Test
    fun checkpointRejectsOtherMethods() {
        var requested = false
        withServer(checkpoint = {
            requested = true
            CompletableFuture.completedFuture(CheckpointResult(7, 120, 3))
        }) { server ->
            val response = send(server, "GET", "/checkpoint")

            assertEquals(405, response.statusCode())
            assertEquals("POST", response.headers().firstValue("Allow").get())
            assertEquals(false, requested)
        }
    }
}
