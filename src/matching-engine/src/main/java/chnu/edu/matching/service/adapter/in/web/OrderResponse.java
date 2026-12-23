package chnu.edu.matching.service.adapter.in.web;

import chnu.edu.matching.OrderStatus;
import chnu.edu.matching.OrderType;
import chnu.edu.matching.Side;
import chnu.edu.matching.service.application.order.OrderView;
import java.time.Instant;
import java.util.UUID;

/** Схема {@code Order} контракту. */
public record OrderResponse(
        UUID id,
        UUID instrumentId,
        Side side,
        OrderType type,
        Long priceMinor,
        long quantity,
        long remainingQuantity,
        OrderStatus status,
        Instant createdAt) {

    static OrderResponse of(OrderView view) {
        return new OrderResponse(view.id(), view.instrumentId(), view.side(), view.type(), view.priceMinor(),
                view.quantity(), view.remainingQuantity(), view.status(), view.createdAt());
    }
}
