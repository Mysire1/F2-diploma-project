package chnu.edu.ledger.domain.saga;

/** Стан Saga інвестування; значення збігаються з ENUM {@code saga_status} (2.7.2). */
public enum SagaStatus {
    STARTED,
    AWAITING_PAYMENT,
    COMPENSATING,
    COMPENSATED,
    COMPLETED,
    REFUNDED
}
