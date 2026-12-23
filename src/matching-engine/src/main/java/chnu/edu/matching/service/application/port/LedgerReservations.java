package chnu.edu.matching.service.application.port;

import chnu.edu.matching.Side;
import java.util.UUID;

/**
 * Вихідний порт: резервування коштів або часток під заявку в Ledger & Escrow Service
 * ({@code POST/DELETE /internal/v1/reservations}, SRS-FUN-14). Тайм-аут 2 с і Circuit Breaker
 * (SRS-NFR-REL-06) забезпечує адаптер.
 */
public interface LedgerReservations {

    /**
     * Створює або повертає наявний резерв для {@code orderId}.
     *
     * @param amount для BUY — копійки (ціна × кількість), для SELL — кількість часток
     * @throws chnu.edu.matching.service.application.order.InsufficientFundsException нестача коштів або часток
     * @throws chnu.edu.matching.service.application.order.DependencyUnavailableException тайм-аут, 5xx,
     *         розімкнений Circuit Breaker; результат невідомий, якщо {@code outcomeUnknown()}
     */
    void reserve(UUID orderId, UUID ownerId, UUID instrumentId, Side side, long amount);

    /** Звільняє резерв; відсутній резерв (404) вважається успіхом. */
    void release(UUID orderId);

    /** Ставить звільнення резерву в чергу повторних спроб (компенсація EF-02A, EF-02B). */
    void releaseEventually(UUID orderId);
}
