package chnu.edu.ledger.domain;

import java.util.Objects;
import java.util.UUID;

public record Posting(UUID accountId, Unit unit, long amount) {

    public Posting {
        Objects.requireNonNull(accountId, "accountId");
        Objects.requireNonNull(unit, "unit");
        if (amount == 0) {
            throw new IllegalArgumentException("Posting amount must not be zero");
        }
    }
}
