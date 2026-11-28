package com.dawidpawliczek.app.marketData.repository

import com.dawidpawliczek.contracts.event.TradeEvent
import org.springframework.jdbc.core.BatchPreparedStatementSetter
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Repository
import java.sql.PreparedStatement
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneOffset

@Repository
class TradeTapeRepository(
    private val jdbc: JdbcTemplate,
) {
    fun append(trades: List<TradeEvent>) {
        jdbc.batchUpdate(
            INSERT,
            object : BatchPreparedStatementSetter {
                override fun setValues(
                    ps: PreparedStatement,
                    i: Int,
                ) {
                    val event = trades[i]
                    ps.setObject(1, OffsetDateTime.ofInstant(Instant.ofEpochMilli(event.timestamp), ZoneOffset.UTC))
                    ps.setLong(2, event.seq)
                    ps.setLong(3, event.makerOrderId)
                    ps.setLong(4, event.takerOrderId)
                    ps.setString(5, event.takerSide.name)
                    ps.setLong(6, event.price)
                    ps.setLong(7, event.quantity)
                }

                override fun getBatchSize(): Int = trades.size
            },
        )
    }

    private companion object {
        const val INSERT =
            """
            INSERT INTO trades (ts, seq, maker_order_id, taker_order_id, taker_side, price, quantity)
            VALUES (?, ?, ?, ?, ?, ?, ?)
            ON CONFLICT DO NOTHING
            """
    }
}
