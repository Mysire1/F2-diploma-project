package chnu.edu.ledger.domain.saga;

import java.time.Duration;
import java.util.UUID;

public sealed interface SagaAction {

    record RequestPayment(UUID investmentId, long amountMinor) implements SagaAction {
    }

    record RetryPaymentAfter(Duration delay) implements SagaAction {
    }

    record PublishPaymentPending(UUID investmentId, String paymentUrl) implements SagaAction {
    }

    record ConfirmToEscrow(UUID investmentId, UUID campaignId, long amountMinor) implements SagaAction {
    }

    record QueryPaymentStatus(UUID investmentId) implements SagaAction {
    }

    record CancelPayment(UUID investmentId) implements SagaAction {
    }

    record PublishInvestmentFailed(UUID investmentId, UUID campaignId, long amountMinor) implements SagaAction {
    }

    record RefundPayment(UUID investmentId, long amountMinor) implements SagaAction {
    }

    record FlagForManualReview(UUID investmentId, String reason) implements SagaAction {
    }
}
