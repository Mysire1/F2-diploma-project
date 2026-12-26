package chnu.edu.matching;

import chnu.edu.matching.event.EngineEvent;
import java.util.List;
import java.util.UUID;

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
