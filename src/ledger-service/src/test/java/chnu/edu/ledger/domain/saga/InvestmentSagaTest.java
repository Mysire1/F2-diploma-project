package chnu.edu.ledger.domain.saga;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import chnu.edu.ledger.domain.saga.SagaAction.CancelPayment;
import chnu.edu.ledger.domain.saga.SagaAction.ConfirmToEscrow;
import chnu.edu.ledger.domain.saga.SagaAction.FlagForManualReview;
import chnu.edu.ledger.domain.saga.SagaAction.PublishInvestmentFailed;
import chnu.edu.ledger.domain.saga.SagaAction.PublishPaymentPending;
import chnu.edu.ledger.domain.saga.SagaAction.QueryPaymentStatus;
import chnu.edu.ledger.domain.saga.SagaAction.RefundPayment;
import chnu.edu.ledger.domain.saga.SagaAction.RequestPayment;
import chnu.edu.ledger.domain.saga.SagaAction.RetryPaymentAfter;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class InvestmentSagaTest {

    private static final UUID SAGA = new UUID(1, 1);
    private static final UUID INVESTMENT = new UUID(2, 2);
    private static final UUID CAMPAIGN = new UUID(3, 3);
    private static final long AMOUNT = 250_000;
    private static final Instant T0 = Instant.parse("2027-01-15T10:00:00Z");

    private static InvestmentSaga started() {
        InvestmentSaga.Started started = InvestmentSaga.start(SAGA, INVESTMENT, CAMPAIGN, AMOUNT, T0);
        assertThat(started.actions()).containsExactly(new RequestPayment(INVESTMENT, AMOUNT));
        return started.saga();
    }

    private static InvestmentSaga awaiting() {
        InvestmentSaga saga = started();
        assertThat(saga.paymentAccepted("https://psp.local/pay/1"))
                .containsExactly(new PublishPaymentPending(INVESTMENT, "https://psp.local/pay/1"));
        return saga;
    }

    @Test
    @DisplayName("UC-01 Happy Path: STARTED -> AWAITING_PAYMENT -> COMPLETED with escrow postings")
    void happyPath() {
        InvestmentSaga saga = awaiting();
        assertThat(saga.status()).isEqualTo(SagaStatus.AWAITING_PAYMENT);
        assertThat(saga.deadlineAt()).isEqualTo(T0.plus(Duration.ofMinutes(15)));

        assertThat(saga.paymentResult(PaymentStatus.SUCCEEDED, AMOUNT, T0.plusSeconds(60)))
                .containsExactly(new ConfirmToEscrow(INVESTMENT, CAMPAIGN, AMOUNT));
        assertThat(saga.status()).isEqualTo(SagaStatus.COMPLETED);
        assertThat(saga.step()).isEqualTo(SagaStep.DONE);
        assertThat(saga.paymentResult(PaymentStatus.SUCCEEDED, AMOUNT, T0.plusSeconds(61))).isEmpty();
    }

    @Test
    @DisplayName("EF-01A, SRS-FUN-05: three failed payment requests with 2 and 4 s back-off compensate the reservation")
    void paymentProviderUnavailable() {
        InvestmentSaga saga = started();

        assertThat(saga.paymentRequestFailed()).containsExactly(new RetryPaymentAfter(Duration.ofSeconds(2)));
        assertThat(saga.paymentRequestFailed()).containsExactly(new RetryPaymentAfter(Duration.ofSeconds(4)));
        assertThat(saga.paymentRequestFailed())
                .containsExactly(new PublishInvestmentFailed(INVESTMENT, CAMPAIGN, AMOUNT));
        assertThat(saga.status()).isEqualTo(SagaStatus.COMPENSATED);
        assertThat(saga.attempts()).isEqualTo(3);
    }

    @Test
    @DisplayName("AF-01C, SRS-FUN-05: failed payment compensates the reservation")
    void paymentFailed() {
        InvestmentSaga saga = awaiting();

        assertThat(saga.paymentResult(PaymentStatus.FAILED, AMOUNT, T0.plusSeconds(30)))
                .containsExactly(new PublishInvestmentFailed(INVESTMENT, CAMPAIGN, AMOUNT));
        assertThat(saga.status()).isEqualTo(SagaStatus.COMPENSATED);
        assertThat(saga.paymentResult(PaymentStatus.FAILED, AMOUNT, T0.plusSeconds(31))).isEmpty();
    }

    @Test
    @DisplayName("EF-01B: after the deadline the provider status decides between completion and compensation")
    void deadline() {
        InvestmentSaga beforeDeadline = awaiting();
        assertThat(beforeDeadline.deadlineReached(T0.plus(Duration.ofMinutes(14)))).isEmpty();
        assertThat(beforeDeadline.deadlineReached(T0.plus(Duration.ofMinutes(15))))
                .containsExactly(new QueryPaymentStatus(INVESTMENT));

        InvestmentSaga paid = awaiting();
        assertThat(paid.paymentStatusAfterDeadline(PaymentStatus.SUCCEEDED))
                .containsExactly(new ConfirmToEscrow(INVESTMENT, CAMPAIGN, AMOUNT));

        InvestmentSaga unpaid = awaiting();
        assertThat(unpaid.paymentStatusAfterDeadline(PaymentStatus.PENDING)).containsExactly(
                new CancelPayment(INVESTMENT), new PublishInvestmentFailed(INVESTMENT, CAMPAIGN, AMOUNT));
        assertThat(unpaid.status()).isEqualTo(SagaStatus.COMPENSATED);
        assertThat(unpaid.deadlineReached(T0.plus(Duration.ofHours(1)))).isEmpty();
    }

    @Test
    @DisplayName("EF-01B, step 5: payment succeeding after compensation is refunded (REFUNDED)")
    void latePaymentIsRefunded() {
        InvestmentSaga saga = awaiting();
        saga.paymentResult(PaymentStatus.FAILED, AMOUNT, T0.plusSeconds(10));

        assertThat(saga.paymentResult(PaymentStatus.SUCCEEDED, AMOUNT, T0.plus(Duration.ofMinutes(20))))
                .containsExactly(new RefundPayment(INVESTMENT, AMOUNT));
        assertThat(saga.status()).isEqualTo(SagaStatus.REFUNDED);
        assertThat(saga.paymentResult(PaymentStatus.SUCCEEDED, AMOUNT, T0.plus(Duration.ofMinutes(21)))).isEmpty();
    }

    @Test
    @DisplayName("2.4.5: amount mismatch goes to manual review; late webhook before compensation triggers a status query")
    void suspiciousWebhooks() {
        InvestmentSaga saga = awaiting();

        assertThat(saga.paymentResult(PaymentStatus.SUCCEEDED, AMOUNT - 1, T0.plusSeconds(5)))
                .singleElement().isInstanceOf(FlagForManualReview.class);
        assertThat(saga.status()).isEqualTo(SagaStatus.AWAITING_PAYMENT);
        assertThat(saga.step()).isEqualTo(SagaStep.MANUAL_REVIEW);
        assertThat(saga.deadlineReached(T0.plus(Duration.ofHours(1)))).isEmpty();

        InvestmentSaga late = awaiting();
        assertThat(late.paymentResult(PaymentStatus.SUCCEEDED, AMOUNT, T0.plus(Duration.ofMinutes(16))))
                .containsExactly(new QueryPaymentStatus(INVESTMENT));
        assertThat(saga.paymentResult(PaymentStatus.PENDING, AMOUNT, T0.plusSeconds(5))).isEmpty();
    }

    @Test
    @DisplayName("Invalid transitions are rejected; restore keeps the persisted state")
    void invalidTransitions() {
        InvestmentSaga completed = InvestmentSaga.restore(SAGA, INVESTMENT, CAMPAIGN, AMOUNT, T0,
                SagaStatus.COMPLETED, SagaStep.DONE, 1);

        assertThat(completed.sagaId()).isEqualTo(SAGA);
        assertThat(completed.investmentId()).isEqualTo(INVESTMENT);
        assertThat(completed.campaignId()).isEqualTo(CAMPAIGN);
        assertThat(completed.amountMinor()).isEqualTo(AMOUNT);
        assertThatThrownBy(() -> completed.paymentAccepted("x")).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(completed::paymentRequestFailed).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> completed.paymentStatusAfterDeadline(PaymentStatus.SUCCEEDED))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> InvestmentSaga.start(SAGA, INVESTMENT, CAMPAIGN, 0, T0))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> InvestmentSaga.start(SAGA, INVESTMENT, CAMPAIGN, AMOUNT, T0, Duration.ZERO))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(InvestmentSaga.start(SAGA, INVESTMENT, CAMPAIGN, AMOUNT, T0, Duration.ofSeconds(5)).saga()
                .deadlineAt()).isEqualTo(T0.plusSeconds(5));
    }
}
