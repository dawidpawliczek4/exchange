package com.dawidpawliczek.matching.adapter

import com.dawidpawliczek.engine.ports.CommandLog
import java.util.function.Consumer

class InMemoryCommandLog : CommandLog {
    private val entries = ArrayList<ByteArray>()

    @Synchronized
    override fun append(
        position: Long,
        payload: ByteArray,
    ) {
        entries.add(payload.copyOf())
    }

    override fun sync() { }

    @Synchronized
    override fun replay(
        from: Long,
        handler: Consumer<ByteArray>,
    ): Long {
        entries.drop(from.toInt()).forEach { handler.accept(it.copyOf()) }
        return entries.size.toLong()
    }

    override fun discardBefore(position: Long) { }
}
