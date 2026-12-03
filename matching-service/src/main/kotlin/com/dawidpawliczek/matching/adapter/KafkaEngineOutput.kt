package com.dawidpawliczek.matching.adapter

import com.dawidpawliczek.contracts.Topics
import com.dawidpawliczek.contracts.event.AccountEventCodec
import com.dawidpawliczek.contracts.event.MarketEventCodec
import com.dawidpawliczek.engine.fact.Fact
import com.dawidpawliczek.engine.ports.EngineOutput
import org.apache.kafka.clients.producer.KafkaProducer
import org.apache.kafka.clients.producer.ProducerRecord

class KafkaEngineOutput(
    private val kafkaProducer: KafkaProducer<String, ByteArray>,
    private val translator: FeedTranslator,
) : EngineOutput {
    override fun emit(
        timestamp: Long,
        facts: List<Fact>,
    ) {
        val translated = translator.translate(timestamp, facts)
        for (event in translated.market) {
            kafkaProducer.send(ProducerRecord(Topics.EVENTS_MARKET, MARKET_KEY, MarketEventCodec.encode(event)))
        }
        for (event in translated.account) {
            kafkaProducer.send(ProducerRecord(Topics.EVENTS_ACCOUNT, event.userId().toString(), AccountEventCodec.encode(event)))
        }
    }

    override fun checkpoint(): ByteArray {
        kafkaProducer.flush()
        return translator.snapshotState()
    }

    override fun restore(state: ByteArray): Unit =
        throw UnsupportedOperationException("feed sequence numbers are not restored from a snapshot yet")

    private companion object {
        const val MARKET_KEY = "MARKET"
    }
}
