package chnu.edu.ledger.adapter.in.web;

import chnu.edu.ledger.domain.Reservation;
import chnu.edu.ledger.domain.ReservationStatus;
import java.time.Instant;
import java.util.UUID;

/** Схема {@code Reservation} контракту. */
public record ReservationResponse(UUID id, UUID orderId, UUID accountId, long amount, ReservationStatus status,
                                  Instant createdAt) {

    static ReservationResponse of(Reservation reservation) {
        return new ReservationResponse(reservation.id(), reservation.orderId(), reservation.accountId(),
                reservation.amount(), reservation.status(), reservation.createdAt());
    }
}
