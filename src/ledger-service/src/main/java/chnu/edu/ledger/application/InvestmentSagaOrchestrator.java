package chnu.edu.ledger.application;

import chnu.edu.common.id.UuidV7Generator;
import chnu.edu.ledger.application.port.EventPublisher;
import chnu.edu.ledger.application.port.LedgerRepository;
import chnu.edu.ledger.application.port.PaymentGateway;
import chnu.edu.ledger.application.port.ProcessedMessages;
import chnu.edu.ledger.application.port.SagaRepository;
import chnu.edu.ledger.application.port.TraceContext;
import chnu.edu.ledger.application.port.TransactionRunner;
import chnu.edu.ledger.domain.Account;
import chnu.edu.ledger.domain.AccountType;
import chnu.edu.ledger.domain.JournalEntry;
import chnu.edu.ledger.domain.OwnerType;
import chnu.edu.ledger.domain.saga.InvestmentSaga;
import chnu.edu.ledger.domain.saga.PaymentStatus;
import chnu.edu.ledger.domain.saga.SagaAction;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public final class InvestmentSagaOrchestrator {

    public static final String CONSUMER_GROUP = "ledger-service-saga";
    public static final String WEBHOOK_CONSUMER = "payment-webhook";
    public static final UUID PLATFORM_ID = new UUID(0, 0);

    private static final Logger log = LoggerFactory.getLogger(InvestmentSagaOrchestrator.class);

    private final SagaRepository sagas;
    private final ProcessedMessages processed;
    private final LedgerRepository ledger;
    private final EventPublisher events;
    private final PaymentGateway payments;
    private final TransactionRunner transactions;
    private final UuidV7Generator ids;
    private final Clock clock;
    private final Duration paymentDeadline;
    private final TraceContext traces;

    public InvestmentSagaOrchestrator(SagaRepository sagas, ProcessedMessages processed, LedgerRepository ledger,
                                      EventPublisher events,
                                      PaymentGateway payments, TransactionRunner transactions, UuidV7Generator ids,
                                      Clock clock, Duration paymentDeadline) {
        this(sagas, processed, ledger, events, payments, transactions, ids, clock, paymentDeadline, TraceContext.NONE);
    }

    public InvestmentSagaOrchestrator(SagaRepository sagas, ProcessedMessages processed, LedgerRepository ledger,
                                      EventPublisher events,
                                      PaymentGateway payments, TransactionRunner transactions, UuidV7Generator ids,
                                      Clock clock, Duration paymentDeadline, TraceContext traces) {
        this.traces = Objects.requireNonNull(traces, "traces");
        this.sagas = Objects.requireNonNull(sagas, "sagas");
        this.processed = Objects.requireNonNull(processed, "processed");
        this.ledger = Objects.requireNonNull(ledger, "ledger");
        this.events = Objects.requireNonNull(events, "events");
        this.payments = Objects.requireNonNull(payments, "payments");
        this.transactions = Objects.requireNonNull(transactions, "transactions");
        this.ids = Objects.requireNonNull(ids, "ids");
        this.clock = Objects.requireNonNull(clock, "clock");
        this.paymentDeadline = Objects.requireNonNull(paymentDeadline, "paymentDeadline");
    }

    public record InvestmentReserved(UUID investmentId, UUID campaignId, UUID investorId, long amountMinor,
                                     long shares) {
    }

    public record PaymentResult(UUID eventId, UUID investmentId, PaymentStatus status, long amountMinor) {
    }

    public boolean start(UUID messageId, InvestmentReserved event) {
        return transactions.inTransaction(() -> {
            Instant now = clock.instant();
            if (!processed.markProcessed(CONSUMER_GROUP, messageId, now)) {
                return false;
            }
            InvestmentSaga.Started started = InvestmentSaga.start(ids.next(), event.investmentId(),
                    event.campaignId(), event.amountMinor(), now, paymentDeadline);
            return sagas.insert(new SagaRecord(started.saga(), event.investorId(), event.shares(), null, null, now,
                    traces.current()), now);
        });
    }

    public int requestDuePayments(int limit) {
        return transactions.inTransaction(() -> {
            Instant now = clock.instant();
            List<SagaRecord> due = sagas.lockDuePaymentRequests(now, limit);
            for (SagaRecord record : due) {
                sagas.update(traces.continueTrace(record.traceparent(), "saga payment request",
                        () -> requestPayment(record, now)), now);
            }
            return due.size();
        });
    }

    public void handlePaymentResult(PaymentResult result) {
        transactions.inTransaction(() -> {
            Instant now = clock.instant();
            if (!processed.markProcessed(WEBHOOK_CONSUMER, result.eventId(), now)) {
                return null;
            }
            SagaRecord record = sagas.lockByInvestment(result.investmentId()).orElse(null);
            if (record == null) {
                log.warn("Payment result {} refers to unknown investment {}", result.eventId(), result.investmentId());
                return null;
            }
            List<SagaAction> actions = record.saga().paymentResult(result.status(), result.amountMinor(), now);
            sagas.update(execute(record, actions, now), now);
            return null;
        });
    }

    public int expireOverdue(int limit) {
        return transactions.inTransaction(() -> {
            Instant now = clock.instant();
            List<SagaRecord> expired = sagas.lockExpired(now, limit);
            for (SagaRecord record : expired) {
                sagas.update(execute(record, record.saga().deadlineReached(now), now), now);
            }
            return expired.size();
        });
    }

    private SagaRecord requestPayment(SagaRecord record, Instant now) {
        InvestmentSaga saga = record.saga();
        try {
            PaymentGateway.Accepted accepted = payments.create(saga.investmentId(), saga.amountMinor());
            SagaRecord withPayment = record.withPayment(accepted.paymentId(), accepted.paymentUrl());
            return execute(withPayment, saga.paymentAccepted(accepted.paymentUrl()), now);
        } catch (PaymentUnavailableException e) {
            log.warn("Payment request for investment {} failed: {}", saga.investmentId(), e.getMessage());
            return execute(record, saga.paymentRequestFailed(), now);
        }
    }

    private SagaRecord execute(SagaRecord record, List<SagaAction> actions, Instant now) {
        SagaRecord current = record;
        for (SagaAction action : actions) {
            current = execute(current, action, now);
        }
        return current;
    }

    private SagaRecord execute(SagaRecord record, SagaAction action, Instant now) {
        InvestmentSaga saga = record.saga();
        switch (action) {
            case SagaAction.RequestPayment request -> {
                return record.withNextAttemptAt(now);
            }
            case SagaAction.RetryPaymentAfter retry -> {
                return record.withNextAttemptAt(now.plus(retry.delay()));
            }
            case SagaAction.PublishPaymentPending pending -> publish(saga, "InvestmentPaymentPending",
                    Map.of("paymentUrl", pending.paymentUrl()));
            case SagaAction.ConfirmToEscrow confirm -> confirm(record, confirm);
            case SagaAction.QueryPaymentStatus query -> {
                PaymentStatus status = payments.status(query.investmentId());
                return execute(record, saga.paymentStatusAfterDeadline(status), now);
            }
            case SagaAction.CancelPayment cancel -> payments.cancel(cancel.investmentId());
            case SagaAction.PublishInvestmentFailed failed -> publish(saga, "InvestmentFailed",
                    Map.of("amountMinor", failed.amountMinor()));
            case SagaAction.RefundPayment refund -> {
                payments.refund(refund.investmentId(), refund.amountMinor());
                publish(saga, "InvestmentRefunded", Map.of("amountMinor", refund.amountMinor()));
            }
            case SagaAction.FlagForManualReview review ->
                    log.warn("Saga {} needs manual review: {}", saga.sagaId(), review.reason());
        }
        return record;
    }

    private void confirm(SagaRecord record, SagaAction.ConfirmToEscrow confirm) {
        UUID campaignId = confirm.campaignId();
        Account escrow = ledger.lockOrCreateAccount(campaignId, OwnerType.PLATFORM, AccountType.ESCROW, null);
        Account clearing = ledger.lockOrCreateAccount(PLATFORM_ID, OwnerType.PLATFORM, AccountType.CLEARING, null);
        Account clearingShares = ledger.lockOrCreateAccount(PLATFORM_ID, OwnerType.PLATFORM, AccountType.CLEARING,
                campaignId);
        Account investorShares = ledger.lockOrCreateAccount(record.investorId(), OwnerType.INVESTOR,
                AccountType.SHARES, campaignId);
        long amount = confirm.amountMinor();
        long shares = record.shares();
        JournalEntry entry = JournalEntry.investment(ids.next(), confirm.investmentId(), escrow, clearing, amount,
                clearingShares, investorShares, shares);
        ledger.record(entry, List.of(escrow.apply(amount), clearing.apply(-amount), clearingShares.apply(-shares),
                investorShares.apply(shares)));
        publish(record.saga(), "InvestmentConfirmed", Map.of("investorId", record.investorId(),
                "amountMinor", amount, "shares", shares, "entryId", entry.id()));
    }

    private void publish(InvestmentSaga saga, String eventType, Map<String, Object> details) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("investmentId", saga.investmentId());
        payload.put("campaignId", saga.campaignId());
        payload.putAll(details);
        events.publish("Investment", saga.investmentId(), eventType, payload);
    }
}
