package chnu.edu.matching;

import chnu.edu.matching.command.PlaceOrder;
import java.util.UUID;

/** Заявка всередині рушія з поточним невиконаним залишком. Змінюється лише потоком своєї книги. */
final class Order {
    private final UUID orderId;
    private final UUID ownerId;
    private final Side side;
    private final OrderType type;
    private final long priceMinor;
    private final long quantity;
    private final long sequence;
    private long remaining;

    Order(PlaceOrder command, long sequence) {
        this.orderId = command.orderId();
        this.ownerId = command.ownerId();
        this.side = command.side();
        this.type = command.type();
        this.priceMinor = command.type() == OrderType.LIMIT ? command.priceMinor() : 0;
        this.quantity = command.quantity();
        this.sequence = sequence;
        this.remaining = command.quantity();
    }

    /** Відновлення заявки зі знімка. */
    Order(RestingOrder resting) {
        this.orderId = resting.orderId();
        this.ownerId = resting.ownerId();
        this.side = resting.side();
        this.type = OrderType.LIMIT;
        this.priceMinor = resting.priceMinor();
        this.quantity = resting.quantity();
        this.sequence = resting.sequence();
        this.remaining = resting.remainingQuantity();
    }

    UUID orderId() {
        return orderId;
    }

    UUID ownerId() {
        return ownerId;
    }

    Side side() {
        return side;
    }

    OrderType type() {
        return type;
    }

    long priceMinor() {
        return priceMinor;
    }

    long remaining() {
        return remaining;
    }

    long filled() {
        return quantity - remaining;
    }

    boolean isFilled() {
        return remaining == 0;
    }

    /** Зменшує залишок на {@code qty}; кидає {@link IllegalArgumentException}, якщо {@code qty ∉ [1..remaining]}. */
    void fill(long qty) {
        if (qty <= 0 || qty > remaining) {
            throw new IllegalArgumentException(
                    "Invalid fill quantity " + qty + " for order " + orderId + " (remaining " + remaining + ")");
        }
        remaining -= qty;
    }

    RestingOrder view() {
        return new RestingOrder(orderId, ownerId, side, priceMinor, quantity, remaining, sequence);
    }
}
