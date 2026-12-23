package chnu.edu.matching.command;

import chnu.edu.matching.OrderType;
import chnu.edu.matching.Side;
import java.time.Instant;
import java.util.UUID;

/**
 * Подання заявки (вхід алгоритму 2.6.4): {@code o = (id, ownerId, side, type, p, q)}.
 *
 * @param priceMinor ціна однієї частки в копійках; для {@link OrderType#MARKET} — гранична ціна захисту
 *                   (обов'язкова для купівлі, IM-12) або 0, якщо обмеження немає
 * @param quantity кількість часток
 * @param submittedAt час запису команди в журнал; задає вікно дедуплікації {@code orderId} (IM-11).
 *                    Береться з команди, а не з годинника рушія, тому відтворення журналу детерміноване
 */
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

    /** Ринкова заявка з граничною ціною захисту: виконується за будь-якою ціною, не гіршою за {@code limitMinor}. */
    public static PlaceOrder market(UUID orderId, UUID ownerId, Side side, long limitMinor, long quantity,
                                    Instant submittedAt) {
        return new PlaceOrder(orderId, ownerId, side, OrderType.MARKET, limitMinor, quantity, submittedAt);
    }
}
