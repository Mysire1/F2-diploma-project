package chnu.edu.matching.event;

import chnu.edu.matching.OrderType;
import chnu.edu.matching.Side;
import java.util.UUID;

/**
 * Заявку прийнято до зведення.
 *
 * @param sequence порядковий номер у книзі інструмента; задає пріоритет часу
 */
public record OrderAccepted(
        UUID instrumentId,
        UUID orderId,
        UUID ownerId,
        Side side,
        OrderType type,
        long priceMinor,
        long quantity,
        long sequence) implements EngineEvent {
}
