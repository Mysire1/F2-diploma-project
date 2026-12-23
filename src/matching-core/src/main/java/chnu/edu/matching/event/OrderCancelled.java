package chnu.edu.matching.event;

import java.util.UUID;

public record OrderCancelled(
        UUID instrumentId,
        UUID orderId,
        UUID ownerId,
        long cancelledQuantity,
        Reason reason) implements EngineEvent {

    public enum Reason {
        OWNER_REQUEST,
        NO_LIQUIDITY,
        SELF_TRADE_PREVENTION
    }
}
