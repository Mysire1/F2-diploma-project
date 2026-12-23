package chnu.edu.ledger.domain.saga;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * Скінченний автомат Saga інвестування (алгоритм 2.6.5, кроки 5–10) без залежностей від інфраструктури.
 *
 * <p>Кожен метод змінює стан і повертає дії для прикладного шару. Час передається параметром
 * ({@code now} з інжектованого {@code Clock}), тому переходи детерміновані й перевіряються модульними
 * тестами. Недопустимий для поточного стану виклик кидає {@link IllegalStateException}.
 */
public final class InvestmentSaga {

    public static final int MAX_PAYMENT_ATTEMPTS = 3;
    public static final Duration PAYMENT_DEADLINE = Duration.ofMinutes(15);

    private final UUID sagaId;
    private final UUID investmentId;
    private final UUID campaignId;
    private final long amountMinor;
    private final Instant deadlineAt;
    private SagaStatus status;
    private SagaStep step;
    private int attempts;

    private InvestmentSaga(UUID sagaId, UUID investmentId, UUID campaignId, long amountMinor, Instant deadlineAt,
                           SagaStatus status, SagaStep step, int attempts) {
        this.sagaId = Objects.requireNonNull(sagaId, "sagaId");
        this.investmentId = Objects.requireNonNull(investmentId, "investmentId");
        this.campaignId = Objects.requireNonNull(campaignId, "campaignId");
        if (amountMinor <= 0) {
            throw new IllegalArgumentException("amountMinor must be positive");
        }
        this.amountMinor = amountMinor;
        this.deadlineAt = Objects.requireNonNull(deadlineAt, "deadlineAt");
        this.status = Objects.requireNonNull(status, "status");
        this.step = Objects.requireNonNull(step, "step");
        this.attempts = attempts;
    }

    /** Крок 5: подія {@code InvestmentReserved} створює Saga з дедлайном {@code now + τ}. */
    public static Started start(UUID sagaId, UUID investmentId, UUID campaignId, long amountMinor, Instant now) {
        InvestmentSaga saga = new InvestmentSaga(sagaId, investmentId, campaignId, amountMinor,
                now.plus(PAYMENT_DEADLINE), SagaStatus.STARTED, SagaStep.REQUEST_PAYMENT, 0);
        return new Started(saga, List.of(new SagaAction.RequestPayment(investmentId, amountMinor)));
    }

    /** Відновлення з {@code saga_instances}. */
    public static InvestmentSaga restore(UUID sagaId, UUID investmentId, UUID campaignId, long amountMinor,
                                         Instant deadlineAt, SagaStatus status, SagaStep step, int attempts) {
        return new InvestmentSaga(sagaId, investmentId, campaignId, amountMinor, deadlineAt, status, step, attempts);
    }

    public record Started(InvestmentSaga saga, List<SagaAction> actions) {
    }

    /** Крок 6.2: провайдер прийняв платіж і повернув адресу сторінки оплати. */
    public List<SagaAction> paymentAccepted(String paymentUrl) {
        require(SagaStatus.STARTED);
        status = SagaStatus.AWAITING_PAYMENT;
        step = SagaStep.AWAIT_PAYMENT;
        return List.of(new SagaAction.PublishPaymentPending(investmentId, paymentUrl));
    }

    /** Кроки 6.3, 7: тайм-аут, помилка або розімкнений Circuit Breaker під час створення платежу. */
    public List<SagaAction> paymentRequestFailed() {
        require(SagaStatus.STARTED);
        attempts++;
        if (attempts < MAX_PAYMENT_ATTEMPTS) {
            return List.of(new SagaAction.RetryPaymentAfter(Duration.ofSeconds(1L << attempts)));
        }
        return compensate();
    }

    /** Крок 8 і 10: результат платежу з вебхука; повторну доставку відкидає Idempotent Consumer. */
    public List<SagaAction> paymentResult(PaymentStatus result, long paidAmountMinor, Instant now) {
        Objects.requireNonNull(result, "result");
        if (status == SagaStatus.COMPENSATED) {
            if (result == PaymentStatus.SUCCEEDED) {
                status = SagaStatus.REFUNDED;
                step = SagaStep.DONE;
                return List.of(new SagaAction.RefundPayment(investmentId, paidAmountMinor));
            }
            return List.of();
        }
        if (status == SagaStatus.COMPLETED || status == SagaStatus.REFUNDED) {
            return List.of();
        }
        require(SagaStatus.STARTED, SagaStatus.AWAITING_PAYMENT);
        if (result == PaymentStatus.SUCCEEDED) {
            if (paidAmountMinor != amountMinor) {
                return List.of(new SagaAction.FlagForManualReview(investmentId,
                        "Paid " + paidAmountMinor + " but saga expects " + amountMinor));
            }
            if (now.isAfter(deadlineAt)) {
                return List.of(new SagaAction.QueryPaymentStatus(investmentId));
            }
            return complete();
        }
        if (result == PaymentStatus.FAILED) {
            return compensate();
        }
        return List.of();
    }

    /** Крок 8: дедлайн минув без результату — запит статусу в провайдера. */
    public List<SagaAction> deadlineReached(Instant now) {
        boolean active = status == SagaStatus.STARTED || status == SagaStatus.AWAITING_PAYMENT;
        if (!active || now.isBefore(deadlineAt)) {
            return List.of();
        }
        return List.of(new SagaAction.QueryPaymentStatus(investmentId));
    }

    /** Крок 8: відповідь на запит статусу після дедлайну. */
    public List<SagaAction> paymentStatusAfterDeadline(PaymentStatus providerStatus) {
        require(SagaStatus.STARTED, SagaStatus.AWAITING_PAYMENT);
        if (providerStatus == PaymentStatus.SUCCEEDED) {
            return complete();
        }
        List<SagaAction> actions = new ArrayList<>();
        actions.add(new SagaAction.CancelPayment(investmentId));
        actions.addAll(compensate());
        return List.copyOf(actions);
    }

    private List<SagaAction> complete() {
        status = SagaStatus.COMPLETED;
        step = SagaStep.DONE;
        return List.of(new SagaAction.ConfirmToEscrow(investmentId, campaignId, amountMinor));
    }

    /** Крок 9: компенсація; стан COMPENSATING фіксується разом із COMPENSATED в одній транзакції. */
    private List<SagaAction> compensate() {
        status = SagaStatus.COMPENSATING;
        step = SagaStep.COMPENSATE;
        List<SagaAction> actions = List.of(new SagaAction.PublishInvestmentFailed(investmentId, campaignId,
                amountMinor));
        status = SagaStatus.COMPENSATED;
        step = SagaStep.DONE;
        return actions;
    }

    private void require(SagaStatus... allowed) {
        for (SagaStatus candidate : allowed) {
            if (status == candidate) {
                return;
            }
        }
        throw new IllegalStateException("Saga " + sagaId + " is " + status);
    }

    public UUID sagaId() {
        return sagaId;
    }

    public UUID investmentId() {
        return investmentId;
    }

    public UUID campaignId() {
        return campaignId;
    }

    public long amountMinor() {
        return amountMinor;
    }

    public Instant deadlineAt() {
        return deadlineAt;
    }

    public SagaStatus status() {
        return status;
    }

    public SagaStep step() {
        return step;
    }

    public int attempts() {
        return attempts;
    }
}
