CREATE TABLE campaigns (
    campaign_id       uuid        PRIMARY KEY,
    status            varchar(32) NOT NULL,
    title             varchar(200),
    share_price_minor bigint      CHECK (share_price_minor > 0),
    updated_at        timestamptz NOT NULL
);

CREATE TABLE scoring_profiles (
    campaign_id          uuid        PRIMARY KEY,
    founded_on           date        NOT NULL,
    annual_revenue_minor bigint      NOT NULL CHECK (annual_revenue_minor >= 0),
    industry_code        varchar(16) NOT NULL,
    region_code          varchar(8)  NOT NULL,
    target_return_bp     int         NOT NULL CHECK (target_return_bp BETWEEN 0 AND 10000),
    return_cap_bp        int         NOT NULL CHECK (return_cap_bp BETWEEN 10000 AND 50000),
    updated_at           timestamptz NOT NULL,
    version              int         NOT NULL DEFAULT 0
);

CREATE TABLE assessments (
    campaign_id         uuid        PRIMARY KEY REFERENCES scoring_profiles (campaign_id),
    score               int         NOT NULL CHECK (score BETWEEN 0 AND 10000),
    rating_class        char(1)     NOT NULL CHECK (rating_class IN ('A', 'B', 'C', 'D')),
    factor_scores       jsonb       NOT NULL,
    scenarios           int         NOT NULL CHECK (scenarios > 0),
    expected_return_bp  int         NOT NULL,
    loss_probability_bp int         NOT NULL CHECK (loss_probability_bp BETWEEN 0 AND 10000),
    value_at_risk_95_bp int         NOT NULL CHECK (value_at_risk_95_bp >= 0),
    computed_at         timestamptz NOT NULL
);

CREATE TABLE processed_messages (
    consumer_group varchar(128) NOT NULL,
    message_id     uuid         NOT NULL,
    processed_at   timestamptz  NOT NULL,
    PRIMARY KEY (consumer_group, message_id)
);

CREATE INDEX campaigns_status_idx ON campaigns (status);
