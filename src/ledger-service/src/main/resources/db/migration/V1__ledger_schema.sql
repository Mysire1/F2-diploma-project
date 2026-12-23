-- Ledger DB (2.7.2) with the index plan of 2.7.5.

CREATE TYPE owner_type AS ENUM ('INVESTOR', 'ISSUER', 'PLATFORM');
CREATE TYPE account_type AS ENUM ('CASH', 'ESCROW', 'CLEARING', 'SHARES', 'RESERVED_CASH', 'RESERVED_SHARES');
CREATE TYPE entry_type AS ENUM ('INVESTMENT', 'TRANCHE_RELEASE', 'TRADE_SETTLEMENT', 'PAYOUT', 'REFUND',
    'RESERVATION', 'RESERVATION_RELEASE');
CREATE TYPE tranche_status AS ENUM ('LOCKED', 'RELEASED', 'REFUNDED');
CREATE TYPE reservation_status AS ENUM ('ACTIVE', 'CONSUMED', 'RELEASED');
CREATE TYPE saga_status AS ENUM ('STARTED', 'AWAITING_PAYMENT', 'COMPENSATING', 'COMPENSATED', 'COMPLETED',
    'REFUNDED');

CREATE TABLE accounts (
    id            uuid         PRIMARY KEY,
    owner_id      uuid         NOT NULL,
    owner_type    owner_type   NOT NULL,
    account_type  account_type NOT NULL,
    instrument_id uuid,
    currency      char(3),
    balance_minor bigint       NOT NULL DEFAULT 0,
    created_at    timestamptz  NOT NULL,
    version       int          NOT NULL DEFAULT 0,
    CONSTRAINT accounts_owner_type_currency_instrument_uk
        UNIQUE NULLS NOT DISTINCT (owner_id, account_type, currency, instrument_id),
    CONSTRAINT accounts_balance_non_negative_chk CHECK (account_type = 'CLEARING' OR balance_minor >= 0),
    -- Share accounts are kept in shares of one instrument, money accounts in a currency. A CLEARING account
    -- may be kept in shares (IM-16): its negative balance equals the shares issued for the instrument.
    CONSTRAINT accounts_units_chk CHECK (
        (currency IS NULL AND instrument_id IS NOT NULL
            AND account_type IN ('SHARES', 'RESERVED_SHARES', 'CLEARING'))
        OR (currency IS NOT NULL AND instrument_id IS NULL
            AND account_type NOT IN ('SHARES', 'RESERVED_SHARES')))
);

CREATE TABLE journal_entries (
    id              uuid         PRIMARY KEY,
    entry_type      entry_type   NOT NULL,
    reference_id    uuid         NOT NULL,
    idempotency_key varchar(128) NOT NULL,
    created_at      timestamptz  NOT NULL,
    CONSTRAINT journal_entries_idempotency_key_uk UNIQUE (idempotency_key)
);

CREATE TABLE postings (
    id           bigint      GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    entry_id     uuid        NOT NULL REFERENCES journal_entries (id),
    account_id   uuid        NOT NULL REFERENCES accounts (id),
    amount_minor bigint      NOT NULL CHECK (amount_minor <> 0),
    created_at   timestamptz NOT NULL
);

-- SRS-NFR-REL-01: the postings of every journal entry must sum to zero at COMMIT.
CREATE FUNCTION postings_entry_balanced() RETURNS trigger
    LANGUAGE plpgsql AS
$$
BEGIN
    IF (SELECT COALESCE(SUM(amount_minor), 0) FROM postings WHERE entry_id = NEW.entry_id) <> 0 THEN
        RAISE EXCEPTION 'journal entry % is not balanced', NEW.entry_id USING ERRCODE = 'check_violation';
    END IF;
    RETURN NULL;
END;
$$;

CREATE CONSTRAINT TRIGGER postings_entry_balanced
    AFTER INSERT ON postings
    DEFERRABLE INITIALLY DEFERRED
    FOR EACH ROW EXECUTE FUNCTION postings_entry_balanced();

CREATE TABLE escrow_tranches (
    id                uuid           PRIMARY KEY,
    campaign_id       uuid           NOT NULL,
    stage_id          uuid           NOT NULL,
    escrow_account_id uuid           NOT NULL REFERENCES accounts (id),
    amount_minor      bigint         NOT NULL CHECK (amount_minor > 0),
    status            tranche_status NOT NULL,
    released_entry_id uuid           REFERENCES journal_entries (id),
    released_at       timestamptz,
    version           int            NOT NULL DEFAULT 0,
    CONSTRAINT escrow_tranches_stage_uk UNIQUE (stage_id),
    CONSTRAINT escrow_tranches_released_chk CHECK ((released_entry_id IS NOT NULL) = (status = 'RELEASED'))
);

CREATE TABLE reservations (
    id         uuid               PRIMARY KEY,
    account_id uuid               NOT NULL REFERENCES accounts (id),
    order_id   uuid               NOT NULL,
    amount     bigint             NOT NULL CHECK (amount > 0),
    status     reservation_status NOT NULL,
    created_at timestamptz        NOT NULL,
    updated_at timestamptz        NOT NULL,
    version    int                NOT NULL DEFAULT 0,
    CONSTRAINT reservations_order_uk UNIQUE (order_id)
);

CREATE TABLE saga_instances (
    id           uuid        PRIMARY KEY,
    saga_type    varchar(64) NOT NULL,
    business_key uuid        NOT NULL,
    current_step varchar(64) NOT NULL,
    status       saga_status NOT NULL,
    attempts     smallint    NOT NULL DEFAULT 0,
    deadline_at  timestamptz NOT NULL,
    payload      jsonb       NOT NULL,
    created_at   timestamptz NOT NULL,
    updated_at   timestamptz NOT NULL,
    version      int         NOT NULL DEFAULT 0,
    CONSTRAINT saga_instances_business_key_uk UNIQUE (business_key)
);

CREATE TABLE processed_messages (
    consumer_group varchar(128) NOT NULL,
    message_id     uuid         NOT NULL,
    processed_at   timestamptz  NOT NULL,
    PRIMARY KEY (consumer_group, message_id)
);

CREATE TABLE idempotency_keys (
    principal_id    uuid        NOT NULL,
    idempotency_key varchar(64) NOT NULL,
    request_hash    varchar(64) NOT NULL,
    response_status smallint    NOT NULL,
    response_body   jsonb,
    created_at      timestamptz NOT NULL,
    expires_at      timestamptz NOT NULL,
    PRIMARY KEY (principal_id, idempotency_key)
);

CREATE TABLE ledger_outbox (
    id             uuid         PRIMARY KEY,
    aggregate_type varchar(64)  NOT NULL,
    aggregate_id   uuid         NOT NULL,
    event_type     varchar(128) NOT NULL,
    payload        jsonb        NOT NULL,
    traceparent    varchar(55),
    created_at     timestamptz  NOT NULL,
    published_at   timestamptz
);

CREATE INDEX postings_account_idx ON postings (account_id, id);
CREATE INDEX postings_entry_idx ON postings (entry_id);
CREATE INDEX journal_entries_reference_idx ON journal_entries (reference_id);
CREATE INDEX reservations_active_account_idx ON reservations (account_id) WHERE status = 'ACTIVE';
CREATE INDEX saga_instances_deadline_idx ON saga_instances (deadline_at)
    WHERE status IN ('STARTED', 'AWAITING_PAYMENT');
CREATE INDEX idempotency_keys_expires_idx ON idempotency_keys USING brin (expires_at);
CREATE INDEX ledger_outbox_unpublished_idx ON ledger_outbox (created_at) WHERE published_at IS NULL;
