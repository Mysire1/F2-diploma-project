package chnu.edu.matching.service.application.order;

import chnu.edu.matching.OrderType;
import chnu.edu.matching.Side;
import java.util.UUID;

/** Перевірені вхідні дані подання заявки; власник береться лише з claim {@code sub} (2.4.3). */
public record PlaceOrderInput(
        UUID ownerId,
        UUID instrumentId,
        String idempotencyKey,
        Side side,
        OrderType type,
        Long priceMinor,
        long quantity) {
}
