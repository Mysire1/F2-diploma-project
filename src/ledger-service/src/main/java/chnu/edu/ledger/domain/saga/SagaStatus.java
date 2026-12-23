package chnu.edu.ledger.domain.saga;

public enum SagaStatus {
    STARTED,
    AWAITING_PAYMENT,
    COMPENSATING,
    COMPENSATED,
    COMPLETED,
    REFUNDED
}
