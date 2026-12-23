package chnu.edu.matching;

/** Заявка всередині рушія з поточним невиконаним залишком. */
public final class Order {
    private final long orderId;
    private final String traderId;
    private final Side side;
    private final OrderType type;
    private final long price;
    private final long quantity;
    private final long sequence;
    private long remaining;

    Order(NewOrder request, long sequence) {
        this.orderId = request.orderId();
        this.traderId = request.traderId();
        this.side = request.side();
        this.type = request.type();
        this.price = request.price();
        this.quantity = request.quantity();
        this.sequence = sequence;
        this.remaining = request.quantity();
    }

    public long getOrderId() {
        return orderId;
    }

    public String getTraderId() {
        return traderId;
    }

    public Side getSide() {
        return side;
    }

    public OrderType getType() {
        return type;
    }

    public long getPrice() {
        return price;
    }

    public long getQuantity() {
        return quantity;
    }

    public long getSequence() {
        return sequence;
    }

    public long getRemaining() {
        return remaining;
    }

    /** Зменшує залишок на {@code qty}; кидає {@link IllegalArgumentException}, якщо qty <= 0 або qty > remaining. */
    public void fill(long qty) {
        if (qty <= 0 || qty > remaining) {
            throw new IllegalArgumentException(
                    "Invalid fill quantity " + qty + " for order " + orderId + " (remaining " + remaining + ")");
        }
        remaining -= qty;
    }

    public boolean isFilled() {
        return remaining == 0;
    }

    public long filledQuantity() {
        return quantity - remaining;
    }
}
