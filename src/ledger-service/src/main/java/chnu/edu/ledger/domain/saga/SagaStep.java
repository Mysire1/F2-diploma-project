package chnu.edu.ledger.domain.saga;

/** Поточний крок Saga (стовпець {@code current_step}). */
public enum SagaStep {
    REQUEST_PAYMENT,
    AWAIT_PAYMENT,
    COMPENSATE,
    DONE
}
