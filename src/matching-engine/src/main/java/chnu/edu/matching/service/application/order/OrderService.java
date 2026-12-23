package chnu.edu.matching.service.application.order;

import chnu.edu.common.id.UuidV5;
import chnu.edu.matching.KnownOrder;
import chnu.edu.matching.MatchResult;
import chnu.edu.matching.OrderStatus;
import chnu.edu.matching.OrderType;
import chnu.edu.matching.RestingOrder;
import chnu.edu.matching.Side;
import chnu.edu.matching.command.CancelOrder;
import chnu.edu.matching.command.PlaceOrder;
import chnu.edu.matching.event.EngineEvent;
import chnu.edu.matching.event.OrderRejected;
import chnu.edu.matching.service.application.CommandOutcome;
import chnu.edu.matching.service.application.port.CommandJournal;
import chnu.edu.matching.service.application.port.LedgerReservations;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/**
 * Прикладний сервіс API рушія: подання заявки з резервуванням (DF-2, UC-02) і синхронне скасування.
 * Не залежить від Spring; транспортні деталі ізольовано портами.
 */
public final class OrderService {

    private final LedgerReservations ledger;
    private final CommandJournal journal;
    private final CancelRequests cancels;
    private final Clock clock;
    private final Duration cancelTimeout;

    public OrderService(LedgerReservations ledger, CommandJournal journal, CancelRequests cancels, Clock clock,
                        Duration cancelTimeout) {
        this.ledger = Objects.requireNonNull(ledger, "ledger");
        this.journal = Objects.requireNonNull(journal, "journal");
        this.cancels = Objects.requireNonNull(cancels, "cancels");
        this.clock = Objects.requireNonNull(clock, "clock");
        this.cancelTimeout = Objects.requireNonNull(cancelTimeout, "cancelTimeout");
    }

    /**
     * UC-02, кроки 3–5: {@code orderId := UUIDv5(sub, Idempotency-Key)}, резерв у Ledger, запис команди
     * в журнал. Повторний запит з тим самим ключем дає той самий {@code orderId}: Ledger повертає наявний
     * резерв, а рушій відхиляє повторну команду.
     */
    public OrderView place(PlaceOrderInput input) {
        validatePrice(input);
        UUID orderId = UuidV5.from(input.ownerId(), input.idempotencyKey());
        long price = input.priceMinor() == null ? 0 : input.priceMinor();
        long amount = input.side() == Side.BUY ? Math.multiplyExact(price, input.quantity()) : input.quantity();

        try {
            ledger.reserve(orderId, input.ownerId(), input.instrumentId(), input.side(), amount);
        } catch (DependencyUnavailableException e) {
            if (e.outcomeUnknown()) {
                ledger.releaseEventually(orderId);
            }
            throw e;
        }

        Instant submittedAt = clock.instant();
        try {
            journal.append(input.instrumentId(), new PlaceOrder(orderId, input.ownerId(), input.side(), input.type(),
                    price, input.quantity(), submittedAt));
        } catch (DependencyUnavailableException e) {
            ledger.releaseEventually(orderId);
            throw e;
        }
        return new OrderView(orderId, input.instrumentId(), input.side(), input.type(), input.priceMinor(),
                input.quantity(), input.quantity(), OrderStatus.NEW, submittedAt);
    }

    /** AF-02B, кроки 2–4: скасування залишку активної заявки власника; резерв звільняється за подією. */
    public OrderView cancel(UUID ownerId, UUID instrumentId, UUID orderId) {
        CompletableFuture<CommandOutcome> applied = cancels.expect(orderId, ownerId);
        try {
            journal.append(instrumentId, new CancelOrder(orderId, ownerId));
        } catch (RuntimeException e) {
            cancels.forget(orderId, ownerId);
            throw e;
        }
        CommandOutcome outcome = cancels.await(applied, orderId, ownerId, cancelTimeout);
        MatchResult result = outcome.result();
        if (result.status() == OrderStatus.CANCELLED && outcome.orderBefore().isPresent()) {
            RestingOrder before = outcome.orderBefore().get();
            Instant createdAt = outcome.knownOrder().map(KnownOrder::submittedAt).orElse(null);
            return new OrderView(orderId, instrumentId, before.side(), OrderType.LIMIT, before.priceMinor(),
                    before.quantity(), 0, OrderStatus.CANCELLED, createdAt);
        }
        if (rejectedBecause(result, OrderRejected.Reason.ORDER_NOT_ACTIVE)) {
            throw new OrderNotActiveException("Order " + orderId + " is already filled or cancelled");
        }
        throw new OrderNotFoundException("Order " + orderId + " not found");
    }

    private static void validatePrice(PlaceOrderInput input) {
        boolean hasPrice = input.priceMinor() != null;
        if (input.type() == OrderType.LIMIT && !hasPrice) {
            throw new InvalidOrderException("priceMinor", "priceMinor is required for LIMIT orders");
        }
        if (input.type() == OrderType.MARKET && input.side() == Side.BUY && !hasPrice) {
            throw new InvalidOrderException("priceMinor",
                    "priceMinor (protection price) is required for MARKET BUY orders");
        }
    }

    private static boolean rejectedBecause(MatchResult result, OrderRejected.Reason reason) {
        for (EngineEvent event : result.events()) {
            if (event instanceof OrderRejected rejected && rejected.reason() == reason) {
                return true;
            }
        }
        return false;
    }
}
