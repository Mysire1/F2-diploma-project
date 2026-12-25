package chnu.edu.ledger.domain;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

public record Reservation(
        UUID id,
        UUID orderId,
        UUID accountId,
        UUID ownerId,
        AccountType accountType,
        UUID instrumentId,
        long amount,
        long consumed,
        ReservationStatus status,
        Instant createdAt,
        Instant updatedAt) {

    public Reservation {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(orderId, "orderId");
        Objects.requireNonNull(status, "status");
        if (amount <= 0) {
            throw new IllegalArgumentException("Reservation amount must be positive");
        }
        if (consumed < 0 || consumed > amount) {
            throw new IllegalArgumentException("Consumed amount must be between 0 and the reserved amount");
        }
    }

    public long remaining() {
        return amount - consumed;
    }

    public Reservation consume(long part, Instant now) {
        if (status != ReservationStatus.ACTIVE) {
            throw new IllegalStateException("Reservation " + orderId + " is " + status);
        }
        if (part <= 0 || part > remaining()) {
            throw new IllegalArgumentException("Cannot consume " + part + " of " + remaining() + " for " + orderId);
        }
        long next = consumed + part;
        ReservationStatus nextStatus = next == amount ? ReservationStatus.CONSUMED : ReservationStatus.ACTIVE;
        return new Reservation(id, orderId, accountId, ownerId, accountType, instrumentId, amount, next, nextStatus,
                createdAt, now);
    }

    public Reservation released(Instant now) {
        if (status != ReservationStatus.ACTIVE) {
            throw new IllegalStateException("Reservation " + orderId + " is " + status);
        }
        return new Reservation(id, orderId, accountId, ownerId, accountType, instrumentId, amount, consumed,
                ReservationStatus.RELEASED, createdAt, now);
    }
}
