-- Campaign DB (2.7.1) with the index plan of 2.7.5 and processed_messages (IM-17).

CREATE TYPE contract_type AS ENUM ('FORWARD', 'REVENUE_SHARE');
CREATE TYPE campaign_status AS ENUM ('DRAFT', 'FUNDRAISING', 'ESCROW', 'STAGES_IN_PROGRESS', 'SALES',
    'DISTRIBUTION', 'COMPLETED', 'CANCELLED');
CREATE TYPE stage_status AS ENUM ('PENDING', 'SUBMITTED', 'APPROVED', 'REJECTED');
CREATE TYPE investment_status AS ENUM ('RESERVED', 'PAYMENT_PENDING', 'CONFIRMED', 'CANCELLED', 'FAILED');

CREATE TABLE issuers (
    id            uuid         PRIMARY KEY,
    user_id       uuid         NOT NULL,
    legal_name    varchar(255) NOT NULL,
    region_code   varchar(8)   NOT NULL,
    industry_code varchar(16)  NOT NULL,
    founded_on    date         NOT NULL,
    created_at    timestamptz  NOT NULL,
    updated_at    timestamptz  NOT NULL,
    version       int          NOT NULL DEFAULT 0,
    CONSTRAINT issuers_user_uk UNIQUE (user_id)
);

CREATE TABLE campaigns (
    id                  uuid            PRIMARY KEY,
    issuer_id           uuid            NOT NULL REFERENCES issuers (id),
    title               varchar(200)    NOT NULL,
    contract_type       contract_type   NOT NULL,
    status              campaign_status NOT NULL,
    target_amount_minor bigint          NOT NULL,
    share_price_minor   bigint          NOT NULL,
    total_shares        bigint          NOT NULL,
    currency            char(3)         NOT NULL,
    funding_deadline    timestamptz     NOT NULL,
    created_at          timestamptz     NOT NULL,
    updated_at          timestamptz     NOT NULL,
    deleted_at          timestamptz,
    version             int             NOT NULL DEFAULT 0,
    CONSTRAINT campaigns_amounts_chk CHECK (target_amount_minor > 0 AND share_price_minor > 0),
    CONSTRAINT campaigns_target_multiple_chk CHECK (target_amount_minor % share_price_minor = 0),
    CONSTRAINT campaigns_total_shares_chk CHECK (total_shares = target_amount_minor / share_price_minor),
    CONSTRAINT campaigns_soft_delete_chk CHECK (deleted_at IS NULL OR status = 'DRAFT')
);

CREATE TABLE contract_terms (
    campaign_id            uuid PRIMARY KEY REFERENCES campaigns (id),
    product_unit           varchar(16),
    product_quantity_milli bigint,
    discount_bp            int,
    revenue_share_bp       int,
    return_cap_bp          int
);

CREATE TABLE work_stages (
    id           uuid         PRIMARY KEY,
    campaign_id  uuid         NOT NULL REFERENCES campaigns (id),
    seq          smallint     NOT NULL,
    title        varchar(200) NOT NULL,
    tranche_bp   int          NOT NULL CHECK (tranche_bp BETWEEN 1 AND 10000),
    status       stage_status NOT NULL,
    verifier_id  uuid,
    submitted_at timestamptz,
    decided_at   timestamptz,
    version      int          NOT NULL DEFAULT 0,
    CONSTRAINT work_stages_campaign_seq_uk UNIQUE (campaign_id, seq)
);

CREATE TABLE investments (
    id              uuid              PRIMARY KEY,
    campaign_id     uuid              NOT NULL REFERENCES campaigns (id),
    investor_id     uuid              NOT NULL,
    amount_minor    bigint            NOT NULL,
    shares          bigint            NOT NULL,
    status          investment_status NOT NULL,
    idempotency_key varchar(64)       NOT NULL,
    payment_url     varchar(2048),
    saga_id         uuid,
    created_at      timestamptz       NOT NULL,
    updated_at      timestamptz       NOT NULL,
    version         int               NOT NULL DEFAULT 0,
    CONSTRAINT investments_investor_key_uk UNIQUE (investor_id, idempotency_key),
    CONSTRAINT investments_positive_chk CHECK (amount_minor > 0 AND shares > 0)
);

CREATE TABLE campaign_transitions (
    id          bigint          GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    campaign_id uuid            NOT NULL REFERENCES campaigns (id),
    from_status campaign_status NOT NULL,
    to_status   campaign_status NOT NULL,
    actor_id    uuid            NOT NULL,
    reason      varchar(500),
    occurred_at timestamptz     NOT NULL
);

CREATE TABLE campaign_outbox (
    id             uuid         PRIMARY KEY,
    aggregate_type varchar(64)  NOT NULL,
    aggregate_id   uuid         NOT NULL,
    event_type     varchar(128) NOT NULL,
    payload        jsonb        NOT NULL,
    traceparent    varchar(55),
    created_at     timestamptz  NOT NULL,
    published_at   timestamptz
);

-- IM-17: Idempotent Consumer for Saga events (SRS-NFR-REL-02).
CREATE TABLE processed_messages (
    consumer_group varchar(128) NOT NULL,
    message_id     uuid         NOT NULL,
    processed_at   timestamptz  NOT NULL,
    PRIMARY KEY (consumer_group, message_id)
);

-- The sum of tranche_bp of a campaign must be 10000 when fundraising starts (2.7.1).
CREATE FUNCTION campaigns_tranches_complete() RETURNS trigger
    LANGUAGE plpgsql AS
$$
BEGIN
    IF NEW.status = 'FUNDRAISING' AND OLD.status = 'DRAFT'
        AND (SELECT COALESCE(SUM(tranche_bp), 0) FROM work_stages WHERE campaign_id = NEW.id) <> 10000 THEN
        RAISE EXCEPTION 'tranches of campaign % do not sum to 10000 bp', NEW.id USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
END;
$$;

CREATE TRIGGER campaigns_tranches_complete
    BEFORE UPDATE OF status ON campaigns
    FOR EACH ROW EXECUTE FUNCTION campaigns_tranches_complete();

CREATE INDEX campaigns_status_deadline_idx ON campaigns (status, funding_deadline);
CREATE INDEX investments_campaign_status_idx ON investments (campaign_id, status);
CREATE INDEX investments_investor_created_idx ON investments (investor_id, created_at DESC);
CREATE INDEX campaign_outbox_unpublished_idx ON campaign_outbox (created_at) WHERE published_at IS NULL;
CREATE INDEX campaign_transitions_campaign_idx ON campaign_transitions (campaign_id, occurred_at);
