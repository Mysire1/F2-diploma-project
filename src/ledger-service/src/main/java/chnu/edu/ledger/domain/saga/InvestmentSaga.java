package chnu.edu.ledger.domain.saga;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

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

    public static Started start(UUID sagaId, UUID investmentId, UUID campaignId, long amountMinor, Instant now) {
        return start(sagaId, investmentId, campaignId, amountMinor, now, PAYMENT_DEADLINE);
    }

    public static Started start(UUID sagaId, UUID investmentId, UUID campaignId, long amountMinor, Instant now,
                                Duration paymentDeadline) {
        if (paymentDeadline.isNegative() || paymentDeadline.isZero()) {
            throw new IllegalArgumentException("paymentDeadline must be positive");
        }
        InvestmentSaga saga = new InvestmentSaga(sagaId, investmentId, campaignId, amountMinor,
                now.plus(paymentDeadline), SagaStatus.STARTED, SagaStep.REQUEST_PAYMENT, 0);
        return new Started(saga, List.of(new SagaAction.RequestPayment(investmentId, amountMinor)));
    }

    public static InvestmentSaga restore(UUID sagaId, UUID investmentId, UUID campaignId, long amountMinor,
                                         Instant deadlineAt, SagaStatus status, SagaStep step, int attempts) {
        return new InvestmentSaga(sagaId, investmentId, campaignId, amountMinor, deadlineAt, status, step, attempts);
    }

    public record Started(InvestmentSaga saga, List<SagaAction> actions) {
    }

    public List<SagaAction> paymentAccepted(String paymentUrl) {
        require(SagaStatus.STARTED);
        status = SagaStatus.AWAITING_PAYMENT;
        step = SagaStep.AWAIT_PAYMENT;
        return List.of(new SagaAction.PublishPaymentPending(investmentId, paymentUrl));
    }

    public List<SagaAction> paymentRequestFailed() {
        require(SagaStatus.STARTED);
        attempts++;
        if (attempts < MAX_PAYMENT_ATTEMPTS) {
            return List.of(new SagaAction.RetryPaymentAfter(Duration.ofSeconds(1L << attempts)));
        }
        return compensate();
    }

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
                step = SagaStep.MANUAL_REVIEW;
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

    public List<SagaAction> deadlineReached(Instant now) {
        boolean active = status == SagaStatus.STARTED || status == SagaStatus.AWAITING_PAYMENT;
        if (!active || step == SagaStep.MANUAL_REVIEW || now.isBefore(deadlineAt)) {
            return List.of();
        }
        return List.of(new SagaAction.QueryPaymentStatus(investmentId));
    }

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
