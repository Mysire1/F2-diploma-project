package chnu.edu.ledger.application;

import chnu.edu.common.id.UuidV7Generator;
import chnu.edu.ledger.application.port.EventPublisher;
import chnu.edu.ledger.application.port.LedgerRepository;
import chnu.edu.ledger.application.port.ProcessedMessages;
import chnu.edu.ledger.application.port.TransactionRunner;
import chnu.edu.ledger.domain.Account;
import chnu.edu.ledger.domain.AccountType;
import chnu.edu.ledger.domain.EntryType;
import chnu.edu.ledger.domain.JournalEntry;
import chnu.edu.ledger.domain.Reservation;
import chnu.edu.ledger.domain.ReservationStatus;
import chnu.edu.ledger.domain.TradeSettlement;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

public final class SettlementService {

    public static final String BUY = "BUY";
    public static final String MATCHING_CONSUMER = "ledger-service-settlement";

    private final LedgerRepository ledger;
    private final ProcessedMessages processed;
    private final EventPublisher events;
    private final TransactionRunner transactions;
    private final UuidV7Generator ids;
    private final Clock clock;

    public SettlementService(LedgerRepository ledger, ProcessedMessages processed, EventPublisher events,
                             TransactionRunner transactions, UuidV7Generator ids, Clock clock) {
        this.ledger = Objects.requireNonNull(ledger, "ledger");
        this.processed = Objects.requireNonNull(processed, "processed");
        this.events = Objects.requireNonNull(events, "events");
        this.transactions = Objects.requireNonNull(transactions, "transactions");
        this.ids = Objects.requireNonNull(ids, "ids");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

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
                sourceInstrument, amount, 0, ReservationStatus.ACTIVE, now, now);
        ledger.insertReservation(reservation);
        events.publish("Reservation", reservation.id(), "ReservationCreated", payload(reservation, instrumentId));
        return new ReservationResult(reservation, true);
    }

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
            return releaseRemainder(reservation);
        });
    }

    public record TradeExecuted(UUID tradeId, UUID instrumentId, UUID buyOrderId, UUID sellOrderId, long priceMinor,
                                long buyPriceMinor, long quantity) {
    }

    public boolean settle(TradeExecuted trade) {
        return transactions.inTransaction(() -> {
            Instant now = clock.instant();
            if (!processed.markProcessed(MATCHING_CONSUMER, trade.tradeId(), now)) {
                return false;
            }
            TradeSettlement settlement = new TradeSettlement(trade.tradeId(), trade.priceMinor(),
                    trade.buyPriceMinor(), trade.quantity());
            Reservation buy = activeReservation(trade.buyOrderId(), AccountType.RESERVED_CASH, null);
            Reservation sell = activeReservation(trade.sellOrderId(), AccountType.RESERVED_SHARES,
                    trade.instrumentId());
            if (buy.ownerId().equals(sell.ownerId())) {
                throw new SettlementRejectedException("Trade " + trade.tradeId() + " has the same buyer and seller");
            }
            if (buy.remaining() < settlement.buyerReservedUse() || sell.remaining() < trade.quantity()) {
                throw new SettlementRejectedException("Reservations do not cover trade " + trade.tradeId());
            }
            UUID instrument = trade.instrumentId();
            Map<String, Account> accounts = lockInOrder(List.of(
                    new AccountKey("buyerReserved", buy.ownerId(), AccountType.RESERVED_CASH, null),
                    new AccountKey("buyerCash", buy.ownerId(), AccountType.CASH, null),
                    new AccountKey("buyerShares", buy.ownerId(), AccountType.SHARES, instrument),
                    new AccountKey("sellerReserved", sell.ownerId(), AccountType.RESERVED_SHARES, instrument),
                    new AccountKey("sellerCash", sell.ownerId(), AccountType.CASH, null)));
            Account buyerReserved = accounts.get("buyerReserved");
            Account buyerCash = accounts.get("buyerCash");
            Account buyerShares = accounts.get("buyerShares");
            Account sellerReserved = accounts.get("sellerReserved");
            Account sellerCash = accounts.get("sellerCash");
            JournalEntry entry = settlement.entry(ids.next(), buyerReserved, buyerCash, buyerShares, sellerReserved,
                    sellerCash);
            ledger.record(entry, List.of(buyerReserved.apply(-settlement.buyerReservedUse()),
                    buyerCash.apply(settlement.priceImprovement()), buyerShares.apply(trade.quantity()),
                    sellerReserved.apply(-trade.quantity()), sellerCash.apply(settlement.cost())));
            ledger.updateReservation(buy.consume(settlement.buyerReservedUse(), now));
            ledger.updateReservation(sell.consume(trade.quantity(), now));
            Map<String, Object> payload = new LinkedHashMap<>();
            payload.put("tradeId", trade.tradeId());
            payload.put("instrumentId", instrument);
            payload.put("buyOrderId", trade.buyOrderId());
            payload.put("sellOrderId", trade.sellOrderId());
            payload.put("buyerId", buy.ownerId());
            payload.put("sellerId", sell.ownerId());
            payload.put("priceMinor", trade.priceMinor());
            payload.put("quantity", trade.quantity());
            payload.put("priceImprovementMinor", settlement.priceImprovement());
            payload.put("entryId", entry.id());
            events.publish("Trade", trade.tradeId(), "TradeSettled", payload);
            return true;
        });
    }

    public boolean releaseOnEngineEvent(UUID messageId, UUID orderId) {
        return transactions.inTransaction(() -> {
            if (!processed.markProcessed(MATCHING_CONSUMER, messageId, clock.instant())) {
                return false;
            }
            Reservation reservation = ledger.lockReservation(orderId).orElse(null);
            if (reservation == null || reservation.status() != ReservationStatus.ACTIVE) {
                return false;
            }
            releaseRemainder(reservation);
            return true;
        });
    }

    private Reservation releaseRemainder(Reservation reservation) {
        UUID orderId = reservation.orderId();
        AccountType reservedType = reservation.accountType();
        Account source = ledger.lockOrCreateAccount(reservation.ownerId(), reservedType.source(),
                reservation.instrumentId());
        Account reserved = ledger.lockAccount(reservation.ownerId(), reservedType, reservation.instrumentId())
                .orElseThrow();
        long remaining = reservation.remaining();
        JournalEntry entry = JournalEntry.transfer(ids.next(), EntryType.RESERVATION_RELEASE, orderId,
                "reservation-release:" + orderId, reserved, source, remaining);
        ledger.record(entry, List.of(reserved.apply(-remaining), source.apply(remaining)));
        Reservation released = reservation.released(clock.instant());
        ledger.updateReservation(released);
        events.publish("Reservation", released.id(), "ReservationReleased",
                payload(released, reservation.instrumentId()));
        return released;
    }

    private Reservation activeReservation(UUID orderId, AccountType type, UUID instrumentId) {
        Reservation reservation = ledger.lockReservation(orderId)
                .orElseThrow(() -> new SettlementRejectedException("No reservation for order " + orderId));
        if (reservation.status() != ReservationStatus.ACTIVE || reservation.accountType() != type
                || (instrumentId != null && !instrumentId.equals(reservation.instrumentId()))) {
            throw new SettlementRejectedException("Reservation for order " + orderId + " cannot settle a trade");
        }
        return reservation;
    }

    private record AccountKey(String role, UUID ownerId, AccountType type, UUID instrumentId) {
    }

    private Map<String, Account> lockInOrder(List<AccountKey> keys) {
        List<AccountKey> ordered = new ArrayList<>(keys);
        ordered.sort(Comparator.comparing(AccountKey::ownerId).thenComparing(AccountKey::type));
        Map<String, Account> locked = new HashMap<>();
        for (AccountKey key : ordered) {
            locked.put(key.role(), ledger.lockOrCreateAccount(key.ownerId(), key.type(), key.instrumentId()));
        }
        return locked;
    }

    private static Map<String, Object> payload(Reservation reservation, UUID instrumentId) {
        return Map.of("reservationId", reservation.id(), "orderId", reservation.orderId(),
                "ownerId", reservation.ownerId(), "accountId", reservation.accountId(),
                "instrumentId", instrumentId == null ? "" : instrumentId.toString(),
                "amount", reservation.amount(), "status", reservation.status().name());
    }
}
