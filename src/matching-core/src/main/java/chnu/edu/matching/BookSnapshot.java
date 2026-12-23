package chnu.edu.matching;

import java.util.List;
import java.util.UUID;

public record BookSnapshot(
        UUID instrumentId,
        long lastSequence,
        List<RestingOrder> orders,
        List<KnownOrder> knownOrders) {

    public BookSnapshot {
        orders = List.copyOf(orders);
        knownOrders = List.copyOf(knownOrders);
    }
}
