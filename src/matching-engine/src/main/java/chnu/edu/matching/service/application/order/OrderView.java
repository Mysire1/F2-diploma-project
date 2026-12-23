package chnu.edu.matching.service.application.order;

import chnu.edu.matching.OrderStatus;
import chnu.edu.matching.OrderType;
import chnu.edu.matching.Side;
import java.time.Instant;
import java.util.UUID;

/** Представлення заявки, що відповідає схемі {@code Order} контракту {@code openapi.yaml}. */
public record OrderView(
        UUID id,
        UUID instrumentId,
        Side side,
        OrderType type,
        Long priceMinor,
        long quantity,
        long remainingQuantity,
        OrderStatus status,
        Instant createdAt) {
}
