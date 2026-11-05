package com.dawidpawliczek.app.account.adapter.outbound.jdbc

import com.dawidpawliczek.app.account.application.model.AccountOrder
import com.dawidpawliczek.app.account.application.model.AssetBalance
import com.dawidpawliczek.app.account.application.model.Deposit
import com.dawidpawliczek.app.account.application.model.DepositStatus
import com.dawidpawliczek.app.account.application.model.Fill
import com.dawidpawliczek.app.account.application.model.OrderStatus
import com.dawidpawliczek.app.account.application.port.outbound.AccountRepository
import com.dawidpawliczek.contracts.Asset
import com.dawidpawliczek.contracts.Liquidity
import com.dawidpawliczek.contracts.RejectReason
import com.dawidpawliczek.contracts.Side
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Repository
import java.sql.ResultSet

@Repository
class JdbcAccountRepository(
    private val jdbc: JdbcClient,
) : AccountRepository {
    override fun balances(userId: Long): List<AssetBalance> =
        jdbc
            .sql(SELECT_BALANCES)
            .param("userId", userId)
            .query { rs, _ ->
                AssetBalance(
                    asset = Asset.valueOf(rs.getString("asset")),
                    available = rs.getLong("available"),
                    reserved = rs.getLong("reserved"),
                    seq = rs.getLong("seq"),
                )
            }.list()

    override fun orders(
        userId: Long,
        open: Boolean,
        clientOrderId: Long?,
        limit: Int,
    ): List<AccountOrder> {
        val sql =
            buildString {
                append(SELECT_ORDERS)
                if (open) append(" AND status IN ('OPEN', 'PARTIALLY_FILLED')")
                if (clientOrderId != null) append(" AND client_order_id = :clientOrderId")
                append(" ORDER BY seq DESC LIMIT :limit")
            }
        var query = jdbc.sql(sql).param("userId", userId).param("limit", limit)
        if (clientOrderId != null) query = query.param("clientOrderId", clientOrderId)
        return withFills(userId, query.query { rs, _ -> order(rs) }.list())
    }

    override fun order(
        userId: Long,
        orderId: Long,
    ): AccountOrder? {
        val found =
            jdbc
                .sql("$SELECT_ORDERS AND order_id = :orderId ORDER BY seq DESC LIMIT 1")
                .param("userId", userId)
                .param("orderId", orderId)
                .query { rs, _ -> order(rs) }
                .list()
        return withFills(userId, found).firstOrNull()
    }

    override fun deposits(
        userId: Long,
        clientDepositId: Long?,
        limit: Int,
    ): List<Deposit> {
        val sql =
            buildString {
                append(SELECT_DEPOSITS)
                if (clientDepositId != null) append(" AND client_deposit_id = :clientDepositId")
                append(" ORDER BY seq DESC LIMIT :limit")
            }
        var query = jdbc.sql(sql).param("userId", userId).param("limit", limit)
        if (clientDepositId != null) query = query.param("clientDepositId", clientDepositId)
        return query
            .query { rs, _ ->
                Deposit(
                    seq = rs.getLong("seq"),
                    clientDepositId = rs.getLong("client_deposit_id"),
                    asset = Asset.valueOf(rs.getString("asset")),
                    quantity = rs.getLong("quantity"),
                    status = DepositStatus.valueOf(rs.getString("status")),
                    timestamp = rs.getLong("ts_ms"),
                )
            }.list()
    }

    private fun withFills(
        userId: Long,
        orders: List<AccountOrder>,
    ): List<AccountOrder> {
        val orderIds = orders.mapNotNull { it.orderId }
        if (orderIds.isEmpty()) return orders
        val fills =
            jdbc
                .sql(SELECT_FILLS)
                .param("userId", userId)
                .param("orderIds", orderIds)
                .query { rs, _ ->
                    rs.getLong("order_id") to
                        Fill(
                            seq = rs.getLong("seq"),
                            liquidity = Liquidity.valueOf(rs.getString("liquidity")),
                            price = rs.getLong("price"),
                            quantity = rs.getLong("quantity"),
                            timestamp = rs.getLong("ts_ms"),
                        )
                }.list()
                .groupBy({ it.first }, { it.second })
        return orders.map { it.copy(fills = fills[it.orderId].orEmpty()) }
    }

    private fun order(rs: ResultSet) =
        AccountOrder(
            seq = rs.getLong("seq"),
            clientOrderId = rs.getLong("client_order_id"),
            orderId = rs.nullableLong("order_id"),
            side = rs.getString("side")?.let(Side::valueOf),
            market = rs.getBoolean("market").takeUnless { rs.wasNull() },
            price = rs.nullableLong("price"),
            quantity = rs.nullableLong("quantity"),
            filledQuantity = rs.getLong("filled_quantity"),
            status = OrderStatus.valueOf(rs.getString("status")),
            reason = rs.getString("reason")?.let(RejectReason::valueOf),
            timestamp = rs.getLong("ts_ms"),
            updatedAt = rs.getLong("updated_ts_ms"),
            fills = emptyList(),
        )

    private fun ResultSet.nullableLong(column: String): Long? = getLong(column).takeUnless { wasNull() }

    private companion object {
        const val SELECT_BALANCES =
            """
            SELECT asset, available, reserved, seq
            FROM account_balances
            WHERE user_id = :userId
            """

        const val SELECT_ORDERS =
            """
            SELECT seq, client_order_id, order_id, side, market, price, quantity, filled_quantity, status, reason,
                   (extract(epoch FROM ts) * 1000)::bigint         AS ts_ms,
                   (extract(epoch FROM updated_ts) * 1000)::bigint AS updated_ts_ms
            FROM account_orders
            WHERE user_id = :userId
            """

        const val SELECT_FILLS =
            """
            SELECT order_id, seq, liquidity, price, quantity,
                   (extract(epoch FROM ts) * 1000)::bigint AS ts_ms
            FROM account_fills
            WHERE user_id = :userId AND order_id IN (:orderIds)
            ORDER BY seq
            """

        const val SELECT_DEPOSITS =
            """
            SELECT seq, client_deposit_id, asset, quantity, status,
                   (extract(epoch FROM ts) * 1000)::bigint AS ts_ms
            FROM account_deposits
            WHERE user_id = :userId
            """
    }
}
