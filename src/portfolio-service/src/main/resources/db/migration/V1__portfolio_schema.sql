CREATE TYPE risk_profile AS ENUM ('CONSERVATIVE', 'MODERATE', 'AGGRESSIVE');

CREATE TABLE risk_profiles (
    investor_id           uuid         PRIMARY KEY,
    profile               risk_profile NOT NULL,
    score                 smallint     NOT NULL CHECK (score BETWEEN 5 AND 15),
    answers               jsonb        NOT NULL,
    questionnaire_version int          NOT NULL,
    answered_at           timestamptz  NOT NULL,
    version               int          NOT NULL DEFAULT 0
);
