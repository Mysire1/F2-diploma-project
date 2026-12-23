package chnu.edu.matching;

import chnu.edu.matching.event.EngineEvent;
import java.util.List;
import java.util.UUID;

/**
 * Результат обробки однієї команди (вихід алгоритму 2.6.4): статус заявки, виконана й невиконана
 * кількість та події в порядку виникнення.
 */
public record MatchResult(
        UUID orderId,
        OrderStatus status,
        long filledQuantity,
        long remainingQuantity,
        List<EngineEvent> events) {

    public MatchResult {
        events = List.copyOf(events);
    }
}
