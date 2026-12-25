CREATE TYPE distribution_status AS ENUM ('PREPARED', 'PAYING', 'COMPLETED', 'FAILED');
CREATE TYPE payout_status AS ENUM ('PENDING', 'PAID', 'FAILED');

CREATE TABLE campaigns (
    campaign_id    uuid        PRIMARY KEY,
    issuer_user_id uuid        NOT NULL,
    status         varchar(32) NOT NULL,
    updated_at     timestamptz NOT NULL
);

CREATE TABLE distributions (
    id                 uuid                PRIMARY KEY,
    instrument_id      uuid                NOT NULL,
    total_amount_minor bigint              NOT NULL CHECK (total_amount_minor >= 0),
    total_shares       bigint              NOT NULL DEFAULT 0 CHECK (total_shares >= 0),
    record_date        date                NOT NULL,
    status             distribution_status NOT NULL,
    created_by         uuid                NOT NULL,
    idempotency_key    varchar(64)         NOT NULL,
    created_at         timestamptz         NOT NULL,
    version            int                 NOT NULL DEFAULT 0,
    CONSTRAINT distributions_idempotency_uk UNIQUE (instrument_id, idempotency_key)
);

CREATE TABLE holder_snapshots (
    distribution_id uuid   NOT NULL REFERENCES distributions (id),
    holder_id       uuid   NOT NULL,
    shares          bigint NOT NULL CHECK (shares > 0),
    PRIMARY KEY (distribution_id, holder_id)
);

CREATE TABLE payouts (
    distribution_id     uuid          NOT NULL,
    holder_id           uuid          NOT NULL,
    amount_minor        bigint        NOT NULL CHECK (amount_minor >= 0),
    remainder_numerator bigint        NOT NULL,
    idempotency_key     varchar(128)  NOT NULL,
    status              payout_status NOT NULL,
    paid_at             timestamptz,
    PRIMARY KEY (distribution_id, holder_id),
    FOREIGN KEY (distribution_id, holder_id) REFERENCES holder_snapshots (distribution_id, holder_id),
    CONSTRAINT payouts_idempotency_uk UNIQUE (idempotency_key),
    CONSTRAINT payouts_paid_chk CHECK ((paid_at IS NOT NULL) = (status = 'PAID'))
);

CREATE TABLE distribution_outbox (
    id             uuid         PRIMARY KEY,
    aggregate_type varchar(64)  NOT NULL,
    aggregate_id   uuid         NOT NULL,
    event_type     varchar(128) NOT NULL,
    payload        jsonb        NOT NULL,
    traceparent    varchar(55),
    created_at     timestamptz  NOT NULL,
    published_at   timestamptz
);

CREATE TABLE processed_messages (
    consumer_group varchar(128) NOT NULL,
    message_id     uuid         NOT NULL,
    processed_at   timestamptz  NOT NULL,
    PRIMARY KEY (consumer_group, message_id)
);

CREATE INDEX distributions_status_idx ON distributions (status, created_at);
CREATE INDEX payouts_pending_idx ON payouts (distribution_id) WHERE status = 'PENDING';
CREATE INDEX distribution_outbox_unpublished_idx ON distribution_outbox (created_at) WHERE published_at IS NULL;
