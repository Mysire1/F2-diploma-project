package chnu.edu.ledger.domain;

import java.util.Objects;
import java.util.UUID;

/**
 * Рахунок з матеріалізованим залишком (2.7.2). Рахунок з {@code instrumentId} обліковується в частках,
 * без нього — у копійках (IM-16). Залишок усіх рахунків, крім {@code CLEARING}, не може стати від'ємним;
 * списання понад залишок відхиляється до запису проводок.
 */
public record Account(UUID id, UUID ownerId, AccountType type, UUID instrumentId, long balance) {

    public Account {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(ownerId, "ownerId");
        Objects.requireNonNull(type, "type");
        if (type.holdsShares() && instrumentId == null) {
            throw new IllegalArgumentException(type + " account requires an instrument");
        }
    }

    public Unit unit() {
        return instrumentId == null ? Unit.MONEY : Unit.SHARES;
    }

    public boolean canDebit(long amount) {
        return type == AccountType.CLEARING || balance >= amount;
    }

    public Account apply(long delta) {
        long next = Math.addExact(balance, delta);
        if (next < 0 && type != AccountType.CLEARING) {
            throw new IllegalStateException("Balance of " + type + " account " + id + " would become negative");
        }
        return new Account(id, ownerId, type, instrumentId, next);
    }
}
