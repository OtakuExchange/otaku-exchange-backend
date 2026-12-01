-- Limit orders for binary (two-pool) events.
--
-- An order is simply "buy <quantity> shares of <market_pool> at <= <price> cents".
-- The chosen pool encodes the direction; there is no buy/sell side. Two orders
-- match when they sit on opposite pools of the same event and their prices sum
-- to >= 100, minting a complete set (100c collateral split between the buyers).
--
-- Money is escrowed via users.locked_balance: cost is locked on placement,
-- consumed on fill, and released on cancel. Holding both pools of an event
-- auto-merges the overlap back into cash (100c per complete set).
--
-- Safe to run more than once (IF NOT EXISTS). Assumes the users, events and
-- market_pools tables already exist.

BEGIN;

CREATE TABLE IF NOT EXISTS orders (
    id              UUID        PRIMARY KEY,
    user_id         UUID        NOT NULL REFERENCES users(id)        ON DELETE CASCADE,
    event_id        UUID        NOT NULL REFERENCES events(id)       ON DELETE CASCADE,
    market_pool_id  UUID        NOT NULL REFERENCES market_pools(id) ON DELETE CASCADE,
    price           INTEGER     NOT NULL CHECK (price BETWEEN 1 AND 99),  -- cents per share
    quantity        BIGINT      NOT NULL CHECK (quantity > 0),            -- shares requested
    filled_quantity BIGINT      NOT NULL DEFAULT 0 CHECK (filled_quantity >= 0),
    status          TEXT        NOT NULL DEFAULT 'open',  -- open | partially_filled | filled | cancelled
    created_at      TIMESTAMP   NOT NULL,
    updated_at      TIMESTAMP   NOT NULL
);

CREATE INDEX IF NOT EXISTS idx_orders_user_id        ON orders (user_id);
CREATE INDEX IF NOT EXISTS idx_orders_event_id       ON orders (event_id);
CREATE INDEX IF NOT EXISTS idx_orders_market_pool_id ON orders (market_pool_id);
-- Hot path: the matching engine scans resting orders for an event by status + price.
CREATE INDEX IF NOT EXISTS idx_orders_book           ON orders (event_id, status, price);

CREATE TABLE IF NOT EXISTS trades (
    id             UUID        PRIMARY KEY,
    event_id       UUID        NOT NULL REFERENCES events(id)        ON DELETE CASCADE,
    maker_order_id UUID        NOT NULL REFERENCES orders(id)        ON DELETE CASCADE,
    taker_order_id UUID        NOT NULL REFERENCES orders(id)        ON DELETE CASCADE,
    maker_user_id  UUID        NOT NULL REFERENCES users(id)         ON DELETE CASCADE,
    taker_user_id  UUID        NOT NULL REFERENCES users(id)         ON DELETE CASCADE,
    maker_pool_id  UUID        NOT NULL REFERENCES market_pools(id)  ON DELETE CASCADE,
    taker_pool_id  UUID        NOT NULL REFERENCES market_pools(id)  ON DELETE CASCADE,
    maker_price    INTEGER     NOT NULL,  -- cents the maker paid per share
    taker_price    INTEGER     NOT NULL,  -- cents the taker paid per share (100 - maker_price)
    quantity       BIGINT      NOT NULL CHECK (quantity > 0),
    created_at     TIMESTAMP   NOT NULL
);

CREATE INDEX IF NOT EXISTS idx_trades_event_id      ON trades (event_id);
CREATE INDEX IF NOT EXISTS idx_trades_maker_user_id ON trades (maker_user_id);
CREATE INDEX IF NOT EXISTS idx_trades_taker_user_id ON trades (taker_user_id);

CREATE TABLE IF NOT EXISTS positions (
    id             UUID        PRIMARY KEY,
    user_id        UUID        NOT NULL REFERENCES users(id)        ON DELETE CASCADE,
    event_id       UUID        NOT NULL REFERENCES events(id)       ON DELETE CASCADE,
    market_pool_id UUID        NOT NULL REFERENCES market_pools(id) ON DELETE CASCADE,
    quantity       BIGINT      NOT NULL DEFAULT 0 CHECK (quantity >= 0),  -- shares held
    avg_price      INTEGER     NOT NULL DEFAULT 0,                        -- weighted avg cents/share
    created_at     TIMESTAMP   NOT NULL,
    updated_at     TIMESTAMP   NOT NULL,
    CONSTRAINT uq_positions_user_pool UNIQUE (user_id, market_pool_id)
);

CREATE INDEX IF NOT EXISTS idx_positions_user_id        ON positions (user_id);
CREATE INDEX IF NOT EXISTS idx_positions_event_id       ON positions (event_id);
CREATE INDEX IF NOT EXISTS idx_positions_market_pool_id ON positions (market_pool_id);

COMMIT;
