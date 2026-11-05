package com.dawidpawliczek.app.account.adapter.outbound.jdbc

import com.dawidpawliczek.app.account.application.model.DepositStatus
import com.dawidpawliczek.app.account.application.model.OrderStatus
import com.dawidpawliczek.app.account.application.port.outbound.AccountProjectionStore
import com.dawidpawliczek.contracts.Asset
import com.dawidpawliczek.contracts.event.BalanceChanged
import com.dawidpawliczek.contracts.event.OrderAccepted
import com.dawidpawliczek.contracts.event.OrderFilled
import com.dawidpawliczek.contracts.event.OrderRejected
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Repository
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneOffset

@Repository
class JdbcAccountProjectionStore(
    private val jdbc: JdbcClient,
) : AccountProjectionStore {
    override fun ensureUser(
        userId: Long,
        timestamp: Long,
    ) {
        jdbc
            .sql(INSERT_USER)
            .param("userId", userId)
            .param("ts", at(timestamp))
            .update()
    }

    override fun saveBalance(event: BalanceChanged) {
        jdbc
            .sql(UPSERT_BALANCE)
            .param("userId", event.userId)
            .param("asset", event.asset.name)
            .param("available", event.available)
            .param("reserved", event.reserved)
            .param("seq", event.seq)
            .param("ts", at(event.timestamp))
            .update()
    }

    override fun saveDeposit(
        seq: Long,
        timestamp: Long,
        userId: Long,
        clientDepositId: Long,
        asset: Asset,
        quantity: Long,
        status: DepositStatus,
    ) {
        jdbc
            .sql(INSERT_DEPOSIT)
            .param("userId", userId)
            .param("seq", seq)
            .param("clientDepositId", clientDepositId)
            .param("asset", asset.name)
            .param("quantity", quantity)
            .param("status", status.name)
            .param("ts", at(timestamp))
            .update()
    }

    override fun openOrder(event: OrderAccepted) {
        jdbc
            .sql(INSERT_ACCEPTED_ORDER)
            .param("userId", event.userId)
            .param("seq", event.seq)
            .param("clientOrderId", event.clientOrderId)
            .param("orderId", event.orderId)
            .param("side", event.side.name)
            .param("market", event.market)
            .param("price", event.price)
            .param("quantity", event.quantity)
            .param("ts", at(event.timestamp))
            .update()
    }

    override fun rejectOrder(event: OrderRejected) {
        jdbc
            .sql(INSERT_REJECTED_ORDER)
            .param("userId", event.userId)
            .param("seq", event.seq)
            .param("clientOrderId", event.clientOrderId)
            .param("reason", event.reason.name)
            .param("ts", at(event.timestamp))
            .update()
    }

    override fun fillOrder(event: OrderFilled) {
        jdbc
            .sql(INSERT_FILL)
            .param("userId", event.userId)
            .param("seq", event.seq)
            .param("orderId", event.orderId)
            .param("liquidity", event.liquidity.name)
            .param("price", event.price)
            .param("quantity", event.quantity)
            .param("ts", at(event.timestamp))
            .update()
        jdbc
            .sql(FILL_ORDER)
            .param("userId", event.userId)
            .param("orderId", event.orderId)
            .param("quantity", event.quantity)
            .param("seq", event.seq)
            .param("ts", at(event.timestamp))
            .update()
    }

    override fun closeOrder(
        seq: Long,
        timestamp: Long,
        userId: Long,
        orderId: Long,
        status: OrderStatus,
    ) {
        jdbc
            .sql(CLOSE_ORDER)
            .param("userId", userId)
            .param("orderId", orderId)
            .param("status", status.name)
            .param("seq", seq)
            .param("ts", at(timestamp))
            .update()
    }

    private fun at(timestamp: Long): OffsetDateTime = OffsetDateTime.ofInstant(Instant.ofEpochMilli(timestamp), ZoneOffset.UTC)

    private companion object {
        const val INSERT_USER =
            """
            INSERT INTO users (id, created_at)
            VALUES (:userId, :ts)
            ON CONFLICT (id) DO NOTHING
            """

        const val UPSERT_BALANCE =
            """
            INSERT INTO account_balances (user_id, asset, available, reserved, seq, ts)
            VALUES (:userId, :asset, :available, :reserved, :seq, :ts)
            ON CONFLICT (user_id, asset) DO UPDATE
                SET available = EXCLUDED.available,
                    reserved  = EXCLUDED.reserved,
                    seq       = EXCLUDED.seq,
                    ts        = EXCLUDED.ts
                WHERE account_balances.seq < EXCLUDED.seq
            """

        const val INSERT_DEPOSIT =
            """
            INSERT INTO account_deposits (user_id, seq, client_deposit_id, asset, quantity, status, ts)
            VALUES (:userId, :seq, :clientDepositId, :asset, :quantity, :status, :ts)
            ON CONFLICT (user_id, seq) DO NOTHING
            """

        const val INSERT_ACCEPTED_ORDER =
            """
            INSERT INTO account_orders (user_id, seq, client_order_id, order_id, side, market, price, quantity,
                                        status, ts, updated_seq, updated_ts)
            VALUES (:userId, :seq, :clientOrderId, :orderId, :side, :market, :price, :quantity,
                    'OPEN', :ts, :seq, :ts)
            ON CONFLICT (user_id, seq) DO NOTHING
            """

        const val INSERT_REJECTED_ORDER =
            """
            INSERT INTO account_orders (user_id, seq, client_order_id, status, reason, ts, updated_seq, updated_ts)
            VALUES (:userId, :seq, :clientOrderId, 'REJECTED', :reason, :ts, :seq, :ts)
            ON CONFLICT (user_id, seq) DO NOTHING
            """

        const val INSERT_FILL =
            """
            INSERT INTO account_fills (user_id, seq, order_id, liquidity, price, quantity, ts)
            VALUES (:userId, :seq, :orderId, :liquidity, :price, :quantity, :ts)
            ON CONFLICT (user_id, seq) DO NOTHING
            """

        const val FILL_ORDER =
            """
            UPDATE account_orders
            SET filled_quantity = filled_quantity + :quantity,
                status          = CASE
                                      WHEN filled_quantity + :quantity >= quantity THEN 'FILLED'
                                      ELSE 'PARTIALLY_FILLED'
                                  END,
                updated_seq     = :seq,
                updated_ts      = :ts
            WHERE user_id = :userId
              AND order_id = :orderId
              AND updated_seq < :seq
            """

        const val CLOSE_ORDER =
            """
            UPDATE account_orders
            SET status      = :status,
                updated_seq = :seq,
                updated_ts  = :ts
            WHERE user_id = :userId
              AND order_id = :orderId
              AND updated_seq < :seq
            """
    }
}
