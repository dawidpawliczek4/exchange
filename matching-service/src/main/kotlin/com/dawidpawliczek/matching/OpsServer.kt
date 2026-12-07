package com.dawidpawliczek.matching

import com.dawidpawliczek.engine.application.CheckpointResult
import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CompletionException

class OpsServer(
    bindPort: Int,
    private val metrics: () -> String,
    private val checkpoint: () -> CompletableFuture<CheckpointResult>,
) : AutoCloseable {
    private val server = HttpServer.create(InetSocketAddress(bindPort), 0)

    val port: Int
        get() = server.address.port

    init {
        server.createContext("/metrics") { respond(it, 200, metrics(), "text/plain; version=0.0.4; charset=utf-8") }
        server.createContext("/checkpoint", ::handleCheckpoint)
        server.start()
    }

    override fun close() = server.stop(0)

    private fun handleCheckpoint(http: HttpExchange) {
        if (http.requestMethod != "POST") {
            http.responseHeaders.add("Allow", "POST")
            respond(http, 405, "use POST\n")
            return
        }
        try {
            val result = checkpoint().join()
            respond(
                http,
                200,
                "checkpoint at journal position ${result.journalPosition()}: ${result.bytes()} bytes in ${result.millis()} ms\n",
            )
        } catch (e: Exception) {
            val cause = if (e is CompletionException) e.cause ?: e else e
            respond(http, 500, "checkpoint failed: ${cause.message}\n")
        }
    }

    private fun respond(
        http: HttpExchange,
        status: Int,
        body: String,
        contentType: String = "text/plain; charset=utf-8",
    ) {
        val bytes = body.toByteArray()
        http.responseHeaders.add("Content-Type", contentType)
        http.sendResponseHeaders(status, bytes.size.toLong())
        http.responseBody.use { it.write(bytes) }
    }
}
