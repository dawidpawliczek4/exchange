package com.dawidpawliczek.matching.adapter

import com.dawidpawliczek.contracts.Topics
import com.dawidpawliczek.contracts.event.AccountEventCodec
import com.dawidpawliczek.contracts.event.MarketEventCodec
import com.dawidpawliczek.engine.fact.Fact
import com.dawidpawliczek.engine.ports.EngineOutput
import org.apache.kafka.clients.producer.KafkaProducer
import org.apache.kafka.clients.producer.ProducerRecord
import java.time.Duration

class KafkaEngineOutput(
    private val kafkaProducer: KafkaProducer<String, ByteArray>,
    private val translator: FeedTranslator,
) : EngineOutput {
    @Volatile
    private var sendFailure: Exception? = null

    override fun emit(
        timestamp: Long,
        facts: List<Fact>,
    ) {
        failIfSendFailed()
        val translated = translator.translate(timestamp, facts)
        for (event in translated.market) {
            send(ProducerRecord(Topics.EVENTS_MARKET, MARKET_KEY, MarketEventCodec.encode(event)))
        }
        for (event in translated.account) {
            send(ProducerRecord(Topics.EVENTS_ACCOUNT, event.userId().toString(), AccountEventCodec.encode(event)))
        }
    }

    fun flush() {
        kafkaProducer.flush()
        failIfSendFailed()
    }

    override fun checkpoint(): ByteArray {
        flush()
        return translator.snapshotState()
    }

    override fun restore(state: ByteArray) = translator.restoreState(state)

    private fun send(record: ProducerRecord<String, ByteArray>) {
        kafkaProducer.send(record) { _, failure ->
            if (failure != null && sendFailure == null) {
                sendFailure = failure
                kafkaProducer.close(Duration.ZERO)
            }
        }
    }

    private fun failIfSendFailed() {
        sendFailure?.let { throw IllegalStateException("an event was not published", it) }
    }

    private companion object {
        const val MARKET_KEY = "MARKET"
    }
}
