package com.dawidpawliczek.agent

import java.sql.DriverManager

private const val INSERT_BOT_ACCOUNTS =
    """
    INSERT INTO users (id, created_at)
    SELECT id, now()
    FROM generate_series(?, ?) AS id
    ON CONFLICT (id) DO NOTHING
    """

fun seedBotAccounts(
    url: String,
    username: String,
    password: String,
    firstId: Long,
    count: Int,
) {
    DriverManager.getConnection(url, username, password).use { connection ->
        connection.prepareStatement(INSERT_BOT_ACCOUNTS).use { statement ->
            statement.setLong(1, firstId)
            statement.setLong(2, firstId + count - 1)
            statement.executeUpdate()
        }
    }
}
