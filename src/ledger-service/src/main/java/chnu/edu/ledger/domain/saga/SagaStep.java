package chnu.edu.ledger.domain.saga;

public enum SagaStep {
    REQUEST_PAYMENT,
    AWAIT_PAYMENT,
    COMPENSATE,
    MANUAL_REVIEW,
    DONE
}
