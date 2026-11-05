CREATE EXTENSION IF NOT EXISTS timescaledb;

CREATE TABLE users
(
    id         BIGSERIAL PRIMARY KEY,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL
);

CREATE TABLE credentials
(
    id            BIGSERIAL PRIMARY KEY,
    email         VARCHAR(255) NOT NULL UNIQUE,
    password_hash VARCHAR(255) NOT NULL,
    user_id       BIGINT       NOT NULL UNIQUE REFERENCES users (id) ON DELETE CASCADE
);

CREATE TABLE sessions
(
    id         BIGSERIAL PRIMARY KEY,
    token_hash VARCHAR(255) NOT NULL UNIQUE,
    expires_at TIMESTAMPTZ  NOT NULL,
    user_id    BIGINT       NOT NULL REFERENCES users (id) ON DELETE CASCADE
);

CREATE TABLE trades
(
    ts             TIMESTAMPTZ NOT NULL,
    seq            BIGINT      NOT NULL,
    maker_order_id BIGINT      NOT NULL,
    taker_order_id BIGINT      NOT NULL,
    taker_side     TEXT        NOT NULL CHECK (taker_side IN ('BUY', 'SELL')),
    price          BIGINT      NOT NULL,
    quantity       BIGINT      NOT NULL,
    PRIMARY KEY (ts, seq)
);

SELECT create_hypertable('trades', by_range('ts', INTERVAL '1 day'));

CREATE MATERIALIZED VIEW candles_5s
    WITH (timescaledb.continuous, timescaledb.materialized_only = false) AS
SELECT time_bucket(INTERVAL '5 seconds', ts) AS bucket,
       first(price, seq)                     AS open,
       max(price)                            AS high,
       min(price)                            AS low,
       last(price, seq)                      AS close,
       sum(quantity)                         AS volume,
       sum(quantity * price)                 AS quote_volume,
       count(*)                              AS trade_count
FROM trades
GROUP BY bucket
WITH NO DATA;

SELECT add_continuous_aggregate_policy('candles_5s',
                                       start_offset => NULL,
                                       end_offset => INTERVAL '10 seconds',
                                       schedule_interval => INTERVAL '15 seconds');

CREATE TABLE account_balances
(
    user_id   BIGINT      NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    asset     TEXT        NOT NULL CHECK (asset IN ('QUOTE', 'BASE')),
    available BIGINT      NOT NULL,
    reserved  BIGINT      NOT NULL,
    seq       BIGINT      NOT NULL,
    ts        TIMESTAMPTZ NOT NULL,
    PRIMARY KEY (user_id, asset)
);

CREATE TABLE account_orders
(
    user_id         BIGINT      NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    seq             BIGINT      NOT NULL,
    client_order_id BIGINT      NOT NULL,
    order_id        BIGINT,
    side            TEXT CHECK (side IN ('BUY', 'SELL')),
    market          BOOLEAN,
    price           BIGINT,
    quantity        BIGINT,
    filled_quantity BIGINT      NOT NULL DEFAULT 0,
    status          TEXT        NOT NULL CHECK (status IN ('OPEN', 'PARTIALLY_FILLED', 'FILLED', 'CANCELLED', 'EXPIRED', 'REJECTED')),
    reason          TEXT,
    ts              TIMESTAMPTZ NOT NULL,
    updated_seq     BIGINT      NOT NULL,
    updated_ts      TIMESTAMPTZ NOT NULL,
    PRIMARY KEY (user_id, seq)
);

CREATE INDEX account_orders_order_id ON account_orders (user_id, order_id);
CREATE INDEX account_orders_client_order_id ON account_orders (user_id, client_order_id);

CREATE TABLE account_fills
(
    user_id   BIGINT      NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    seq       BIGINT      NOT NULL,
    order_id  BIGINT      NOT NULL,
    liquidity TEXT        NOT NULL CHECK (liquidity IN ('MAKER', 'TAKER')),
    price     BIGINT      NOT NULL,
    quantity  BIGINT      NOT NULL,
    ts        TIMESTAMPTZ NOT NULL,
    PRIMARY KEY (user_id, seq)
);

CREATE INDEX account_fills_order_id ON account_fills (user_id, order_id);

CREATE TABLE account_deposits
(
    user_id           BIGINT      NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    seq               BIGINT      NOT NULL,
    client_deposit_id BIGINT      NOT NULL,
    asset             TEXT        NOT NULL CHECK (asset IN ('QUOTE', 'BASE')),
    quantity          BIGINT      NOT NULL,
    status            TEXT        NOT NULL CHECK (status IN ('ACCEPTED', 'REJECTED')),
    ts                TIMESTAMPTZ NOT NULL,
    PRIMARY KEY (user_id, seq)
);

CREATE INDEX account_deposits_client_deposit_id ON account_deposits (user_id, client_deposit_id);
