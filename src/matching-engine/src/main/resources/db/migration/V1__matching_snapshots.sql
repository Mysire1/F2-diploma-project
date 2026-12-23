-- Matching Snapshot DB (2.7.3) with the IM-11 additions:
-- journal_topic, journal_partition, snapshot_orders.quantity and snapshot_known_orders.

CREATE TYPE side AS ENUM ('BUY', 'SELL');

CREATE TABLE order_book_snapshots (
    id                uuid        PRIMARY KEY,
    instrument_id     uuid        NOT NULL,
    journal_topic     varchar(249) NOT NULL,
    journal_partition int         NOT NULL CHECK (journal_partition >= 0),
    journal_offset    bigint      NOT NULL CHECK (journal_offset >= 0),
    last_sequence     bigint      NOT NULL CHECK (last_sequence >= 0),
    created_at        timestamptz NOT NULL,
    CONSTRAINT order_book_snapshots_journal_instrument_uk
        UNIQUE (journal_topic, journal_partition, journal_offset, instrument_id)
);

CREATE INDEX order_book_snapshots_journal_offset_idx
    ON order_book_snapshots (journal_topic, journal_partition, journal_offset DESC);

CREATE TABLE snapshot_orders (
    snapshot_id        uuid   NOT NULL REFERENCES order_book_snapshots (id) ON DELETE CASCADE,
    order_id           uuid   NOT NULL,
    owner_id           uuid   NOT NULL,
    side               side   NOT NULL,
    price_minor        bigint NOT NULL CHECK (price_minor > 0),
    quantity           bigint NOT NULL CHECK (quantity > 0),
    remaining_quantity bigint NOT NULL CHECK (remaining_quantity > 0 AND remaining_quantity <= quantity),
    sequence           bigint NOT NULL CHECK (sequence > 0),
    PRIMARY KEY (snapshot_id, order_id)
);

CREATE TABLE snapshot_known_orders (
    snapshot_id  uuid        NOT NULL REFERENCES order_book_snapshots (id) ON DELETE CASCADE,
    order_id     uuid        NOT NULL,
    owner_id     uuid        NOT NULL,
    submitted_at timestamptz NOT NULL,
    PRIMARY KEY (snapshot_id, order_id)
);
