package chnu.edu.ledger.application;

import chnu.edu.common.id.UuidV7Generator;
import chnu.edu.ledger.application.port.EventPublisher;
import chnu.edu.ledger.application.port.LedgerRepository;
import chnu.edu.ledger.application.port.TransactionRunner;
import chnu.edu.ledger.domain.Account;
import chnu.edu.ledger.domain.AccountType;
import chnu.edu.ledger.domain.EntryType;
import chnu.edu.ledger.domain.JournalEntry;
import chnu.edu.ledger.domain.Reservation;
import chnu.edu.ledger.domain.ReservationStatus;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * Прикладний сервіс резервування під заявки вторинного ринку (2.3, {@code SettlementService}; UC-02, крок 4).
 *
 * <p>Резерв — переказ з рахунку {@code CASH} (купівля) або {@code SHARES} (продаж) на відповідний рахунок
 * резерву парою проводок в одній транзакції з блокуванням рахунку-джерела. Повторний запит для того самого
 * {@code orderId} повертає наявний резерв без повторного списання (ідемпотентність за {@code orderId}).
 */
public final class SettlementService {

    public static final String BUY = "BUY";

    private final LedgerRepository ledger;
    private final EventPublisher events;
    private final TransactionRunner transactions;
    private final UuidV7Generator ids;
    private final Clock clock;

    public SettlementService(LedgerRepository ledger, EventPublisher events, TransactionRunner transactions,
                             UuidV7Generator ids, Clock clock) {
        this.ledger = Objects.requireNonNull(ledger, "ledger");
        this.events = Objects.requireNonNull(events, "events");
        this.transactions = Objects.requireNonNull(transactions, "transactions");
        this.ids = Objects.requireNonNull(ids, "ids");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    /** Результат резервування: {@code created = false} для повторного запиту (HTTP 200 замість 201). */
    public record ReservationResult(Reservation reservation, boolean created) {
    }

    public ReservationResult reserve(UUID orderId, UUID ownerId, UUID instrumentId, String side, long amount) {
        try {
            return transactions.inTransaction(() -> reserveInTransaction(orderId, ownerId, instrumentId, side, amount));
        } catch (DuplicateReservationException e) {
            return transactions.inTransaction(() -> new ReservationResult(ledger.findReservation(orderId)
                    .orElseThrow(() -> e), false));
        }
    }

    private ReservationResult reserveInTransaction(UUID orderId, UUID ownerId, UUID instrumentId, String side,
                                                   long amount) {
        AccountType sourceType = BUY.equals(side) ? AccountType.CASH : AccountType.SHARES;
        UUID sourceInstrument = sourceType.holdsShares() ? instrumentId : null;
        Account source = ledger.lockAccount(ownerId, sourceType, sourceInstrument).orElse(null);

        var existing = ledger.findReservation(orderId);
        if (existing.isPresent()) {
            return new ReservationResult(existing.get(), false);
        }
        if (source == null || !source.canDebit(amount)) {
            throw new InsufficientFundsException("Insufficient " + sourceType + " for order " + orderId);
        }
        Account reserved = ledger.lockOrCreateAccount(ownerId, sourceType.reserved(), sourceInstrument);

        JournalEntry entry = JournalEntry.transfer(ids.next(), EntryType.RESERVATION, orderId,
                "reservation:" + orderId, source, reserved, amount);
        ledger.record(entry, List.of(source.apply(-amount), reserved.apply(amount)));

        Instant now = clock.instant();
        Reservation reservation = new Reservation(ids.next(), orderId, reserved.id(), ownerId, reserved.type(),
                sourceInstrument, amount, ReservationStatus.ACTIVE, now, now);
        ledger.insertReservation(reservation);
        events.publish("Reservation", reservation.id(), "ReservationCreated", payload(reservation, instrumentId));
        return new ReservationResult(reservation, true);
    }

    /** Звільнення резерву після скасування або відхилення заявки (AF-02B, EF-02A, EF-02B); ідемпотентне. */
    public Reservation release(UUID orderId) {
        return transactions.inTransaction(() -> {
            Reservation reservation = ledger.lockReservation(orderId)
                    .orElseThrow(() -> new ReservationNotFoundException("No reservation for order " + orderId));
            if (reservation.status() == ReservationStatus.RELEASED) {
                return reservation;
            }
            if (reservation.status() == ReservationStatus.CONSUMED) {
                throw new ReservationConflictException("Reservation for order " + orderId + " is consumed");
            }
            AccountType reservedType = reservation.accountType();
            Account source = ledger.lockOrCreateAccount(reservation.ownerId(), reservedType.source(),
                    reservation.instrumentId());
            Account reserved = ledger.lockAccount(reservation.ownerId(), reservedType, reservation.instrumentId())
                    .orElseThrow();
            JournalEntry entry = JournalEntry.transfer(ids.next(), EntryType.RESERVATION_RELEASE, orderId,
                    "reservation-release:" + orderId, reserved, source, reservation.amount());
            ledger.record(entry, List.of(reserved.apply(-reservation.amount()), source.apply(reservation.amount())));

            Reservation released = reservation.released(clock.instant());
            ledger.updateReservation(released);
            events.publish("Reservation", released.id(), "ReservationReleased",
                    payload(released, reservation.instrumentId()));
            return released;
        });
    }

    private static Map<String, Object> payload(Reservation reservation, UUID instrumentId) {
        return Map.of("reservationId", reservation.id(), "orderId", reservation.orderId(),
                "ownerId", reservation.ownerId(), "accountId", reservation.accountId(),
                "instrumentId", instrumentId == null ? "" : instrumentId.toString(),
                "amount", reservation.amount(), "status", reservation.status().name());
    }
}
