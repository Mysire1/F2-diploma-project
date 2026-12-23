package chnu.edu.matching;

import java.util.UUID;

/**
 * Незмінне представлення заявки, що стоїть у книзі. Поля відповідають таблиці {@code snapshot_orders}
 * Matching Snapshot DB (2.7.3).
 */
public record RestingOrder(
        UUID orderId,
        UUID ownerId,
        Side side,
        long priceMinor,
        long remainingQuantity,
        long sequence) {
}
