package chnu.edu.matching;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

public final class MatchingEngine {
    private final Map<String, OrderBook> books = new HashMap<>();
    private final Set<Long> usedOrderIds = new HashSet<>();
    private long nextSequence = 1;
    private long nextTradeId = 1;

    public ExecutionReport submit(String instrumentId, NewOrder request) {
        if (request == null) {
            return ExecutionReport.rejected(0, 0, "Request is null");
        }
        String reason = validate(instrumentId, request);
        if (reason != null) {
            return ExecutionReport.rejected(request.orderId(), request.quantity(), reason);
        }
        usedOrderIds.add(request.orderId());

        OrderBook book = books.computeIfAbsent(instrumentId, id -> new OrderBook());
        Order order = new Order(request, nextSequence++);
        List<Trade> trades = book.match(order, () -> nextTradeId++);

        OrderStatus status;
        if (order.isFilled()) {
            status = OrderStatus.FILLED;
        } else if (order.getType() == OrderType.LIMIT) {
            book.rest(order);
            status = order.filledQuantity() > 0 ? OrderStatus.PARTIALLY_FILLED : OrderStatus.NEW;
        } else {
            status = OrderStatus.CANCELLED;
        }
        return new ExecutionReport(order.getOrderId(), status, order.filledQuantity(),
                order.getRemaining(), trades, null);
    }

    public boolean cancel(String instrumentId, long orderId) {
        OrderBook book = books.get(instrumentId);
        return book != null && book.cancel(orderId);
    }

    public OrderBook book(String instrumentId) {
        OrderBook book = books.get(instrumentId);
        return book != null ? book : new OrderBook();
    }

    private String validate(String instrumentId, NewOrder request) {
        if (instrumentId == null || instrumentId.isBlank()) {
            return "Instrument id must not be empty";
        }
        if (request.side() == null) {
            return "Side must not be null";
        }
        if (request.type() == null) {
            return "Order type must not be null";
        }
        if (request.quantity() <= 0) {
            return "Quantity must be positive";
        }
        if (request.type() == OrderType.LIMIT && request.price() <= 0) {
            return "Limit price must be positive";
        }
        if (usedOrderIds.contains(request.orderId())) {
            return "Duplicate order id " + request.orderId();
        }
        return null;
    }
}
