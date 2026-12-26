package chnu.edu.matching.command;

import chnu.edu.matching.OrderType;
import chnu.edu.matching.Side;
import java.time.Instant;
import java.util.UUID;

public record PlaceOrder(
        UUID orderId,
        UUID ownerId,
        Side side,
        OrderType type,
        long priceMinor,
        long quantity,
        Instant submittedAt) implements EngineCommand {

    public static PlaceOrder limit(UUID orderId, UUID ownerId, Side side, long priceMinor, long quantity,
                                   Instant submittedAt) {
        return new PlaceOrder(orderId, ownerId, side, OrderType.LIMIT, priceMinor, quantity, submittedAt);
    }

    public static PlaceOrder market(UUID orderId, UUID ownerId, Side side, long quantity, Instant submittedAt) {
        return new PlaceOrder(orderId, ownerId, side, OrderType.MARKET, 0, quantity, submittedAt);
    }

    public static PlaceOrder market(UUID orderId, UUID ownerId, Side side, long limitMinor, long quantity,
                                    Instant submittedAt) {
        return new PlaceOrder(orderId, ownerId, side, OrderType.MARKET, limitMinor, quantity, submittedAt);
    }
}
