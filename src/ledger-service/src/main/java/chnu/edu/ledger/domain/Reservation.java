package chnu.edu.ledger.domain;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/** Резерв коштів або часток під заявку вторинного ринку (таблиця {@code reservations}, SRS-FUN-14). */
public record Reservation(
        UUID id,
        UUID orderId,
        UUID accountId,
        UUID ownerId,
        AccountType accountType,
        UUID instrumentId,
        long amount,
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
    }

    public Reservation released(Instant now) {
        if (status != ReservationStatus.ACTIVE) {
            throw new IllegalStateException("Reservation " + orderId + " is " + status);
        }
        return new Reservation(id, orderId, accountId, ownerId, accountType, instrumentId, amount,
                ReservationStatus.RELEASED, createdAt, now);
    }
}
