package chnu.edu.ledger.domain.saga;

import java.time.Duration;
import java.util.UUID;

/**
 * Дія, яку прикладний шар Ledger має виконати після переходу автомата Saga. Автомат лише обчислює дії;
 * виклики платіжного провайдера, проводки й публікацію подій виконують адаптери (2.3).
 */
public sealed interface SagaAction {

    /** Створити платіж у провайдера ({@code PAYMENT.CREATE}, ключ ідемпотентності — {@code investmentId}). */
    record RequestPayment(UUID investmentId, long amountMinor) implements SagaAction {
    }

    /** Повторити {@link RequestPayment} через {@code delay} (експоненційна затримка {@code 2^attempts} с). */
    record RetryPaymentAfter(Duration delay) implements SagaAction {
    }

    /** Подія {@code InvestmentPaymentPending} з адресою сторінки оплати. */
    record PublishPaymentPending(UUID investmentId, String paymentUrl) implements SagaAction {
    }

    /** Проводки {@code ESCROW(c) +a}, {@code CLEARING −a} і подія {@code InvestmentConfirmed}. */
    record ConfirmToEscrow(UUID investmentId, UUID campaignId, long amountMinor) implements SagaAction {
    }

    /** Запит статусу платежу після дедлайну ({@code PAYMENT.STATUS}). */
    record QueryPaymentStatus(UUID investmentId) implements SagaAction {
    }

    /** Скасування платежу ({@code PAYMENT.CANCEL}). */
    record CancelPayment(UUID investmentId) implements SagaAction {
    }

    /** Подія {@code InvestmentFailed}: Campaign Service повертає суму в залишок кампанії. */
    record PublishInvestmentFailed(UUID investmentId, UUID campaignId, long amountMinor) implements SagaAction {
    }

    /** Повернення коштів, що надійшли після компенсації ({@code PAYMENT.REFUND}), і подія {@code InvestmentRefunded}. */
    record RefundPayment(UUID investmentId, long amountMinor) implements SagaAction {
    }

    /** Розбіжність суми вебхука з Saga: ручна перевірка замість підтвердження (2.4.5). */
    record FlagForManualReview(UUID investmentId, String reason) implements SagaAction {
    }
}
