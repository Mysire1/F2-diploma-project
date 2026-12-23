package chnu.edu.matching;

import java.util.UUID;

public record RestingOrder(
        UUID orderId,
        UUID ownerId,
        Side side,
        long priceMinor,
        long remainingQuantity,
        long sequence) {
}
