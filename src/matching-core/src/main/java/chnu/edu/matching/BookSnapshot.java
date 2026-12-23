package chnu.edu.matching;

import java.util.List;
import java.util.UUID;

/**
 * Знімок книги заявок одного інструмента (2.7.3): активні заявки в порядку Price-Time Priority,
 * порядковий номер останньої заявки або угоди та відомі ідентифікатори заявок вікна дедуплікації.
 */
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
