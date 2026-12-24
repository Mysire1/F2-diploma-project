ALTER TABLE reservations
    ADD COLUMN consumed bigint NOT NULL DEFAULT 0,
    ADD CONSTRAINT reservations_consumed_chk CHECK (consumed >= 0 AND consumed <= amount);
