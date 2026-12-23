package chnu.edu.matching.service.application.order;

import chnu.edu.matching.OrderType;
import chnu.edu.matching.Side;
import java.util.UUID;

public record PlaceOrderInput(
        UUID ownerId,
        UUID instrumentId,
        String idempotencyKey,
        Side side,
        OrderType type,
        Long priceMinor,
        long quantity) {
}
