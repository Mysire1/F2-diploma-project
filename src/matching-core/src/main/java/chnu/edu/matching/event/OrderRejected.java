package chnu.edu.matching.event;

import java.util.UUID;

public record OrderRejected(
        UUID instrumentId,
        UUID orderId,
        UUID ownerId,
        Reason reason) implements EngineEvent {

    public enum Reason {
        INVALID_ORDER,
        INVALID_QUANTITY,
        INVALID_PRICE,
        DUPLICATE_ORDER_ID,
        ORDER_NOT_FOUND,
        ORDER_NOT_ACTIVE
    }
}
