package chnu.edu.ledger.domain.saga;

/** Результат платежу від платіжного провайдера (вебхук або запит статусу). */
public enum PaymentStatus {
    SUCCEEDED,
    FAILED,
    PENDING
}
