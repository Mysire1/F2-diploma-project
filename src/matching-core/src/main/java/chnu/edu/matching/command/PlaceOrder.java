package chnu.edu.matching.command;

import chnu.edu.matching.OrderType;
import chnu.edu.matching.Side;
import java.util.UUID;

/**
 * Подання заявки (вхід алгоритму 2.6.4): {@code o = (id, ownerId, side, type, p, q)}.
 *
 * @param priceMinor ціна однієї частки в копійках; для {@link OrderType#MARKET} не використовується
 * @param quantity кількість часток
 */
public record PlaceOrder(
        UUID orderId,
        UUID ownerId,
        Side side,
        OrderType type,
        long priceMinor,
        long quantity) implements EngineCommand {

    public static PlaceOrder limit(UUID orderId, UUID ownerId, Side side, long priceMinor, long quantity) {
        return new PlaceOrder(orderId, ownerId, side, OrderType.LIMIT, priceMinor, quantity);
    }

    public static PlaceOrder market(UUID orderId, UUID ownerId, Side side, long quantity) {
        return new PlaceOrder(orderId, ownerId, side, OrderType.MARKET, 0, quantity);
    }
}
