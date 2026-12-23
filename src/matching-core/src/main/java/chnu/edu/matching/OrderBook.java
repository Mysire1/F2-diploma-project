package chnu.edu.matching;

import chnu.edu.common.id.UuidV5;
import chnu.edu.matching.command.CancelOrder;
import chnu.edu.matching.command.PlaceOrder;
import chnu.edu.matching.event.EngineEvent;
import chnu.edu.matching.event.OrderAccepted;
import chnu.edu.matching.event.OrderCancelled;
import chnu.edu.matching.event.OrderRejected;
import chnu.edu.matching.event.TradeExecuted;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.NavigableMap;
import java.util.OptionalLong;
import java.util.TreeMap;
import java.util.UUID;

/**
 * Книга заявок одного інструмента: алгоритм 2.6.4 з Self-Trade Prevention у режимі скасування
 * залишку вхідної заявки (IM-10).
 *
 * <p>Рівні цін зберігаються у {@link TreeMap} (bid — за спаданням, ask — за зростанням), заявки рівня —
 * у черзі FIFO {@link ArrayDeque}, активні заявки — в індексі {@link HashMap} для скасування за
 * {@code orderId}. Книгу змінює один потік (Single Writer, SRS-NFR-SCAL-02), тому синхронізація не
 * потрібна. Публічні методи лише читають стан; зміни виконуються через {@link MatchingEngine}.
 */
public final class OrderBook {

    private enum Stop { FILLED, NO_CROSS, BOOK_EXHAUSTED, SELF_TRADE }

    private final UUID instrumentId;
    private final NavigableMap<Long, ArrayDeque<Order>> bids = new TreeMap<>(Comparator.reverseOrder());
    private final NavigableMap<Long, ArrayDeque<Order>> asks = new TreeMap<>();
    private final Map<UUID, Order> active = new HashMap<>();
    private final Map<UUID, UUID> ownersOfKnownOrders = new HashMap<>();
    private long lastSequence;

    OrderBook(UUID instrumentId) {
        this.instrumentId = instrumentId;
    }

    public UUID instrumentId() {
        return instrumentId;
    }

    /** Порядковий номер останньої прийнятої заявки або угоди (поле {@code last_sequence} знімка). */
    public long lastSequence() {
        return lastSequence;
    }

    public OptionalLong bestBid() {
        return bids.isEmpty() ? OptionalLong.empty() : OptionalLong.of(bids.firstKey());
    }

    public OptionalLong bestAsk() {
        return asks.isEmpty() ? OptionalLong.empty() : OptionalLong.of(asks.firstKey());
    }

    public boolean contains(UUID orderId) {
        return active.containsKey(orderId);
    }

    /** Сумарний невиконаний обсяг на рівні ціни. */
    public long volumeAt(Side side, long priceMinor) {
        ArrayDeque<Order> level = levels(side).get(priceMinor);
        long volume = 0;
        if (level != null) {
            for (Order order : level) {
                volume = Math.addExact(volume, order.remaining());
            }
        }
        return volume;
    }

    /** Заявки рівня ціни в порядку пріоритету часу (FIFO). */
    public List<RestingOrder> ordersAt(Side side, long priceMinor) {
        ArrayDeque<Order> level = levels(side).get(priceMinor);
        return level == null ? List.of() : level.stream().map(Order::view).toList();
    }

    /** Усі активні заявки: спершу bid, потім ask, кожна сторона — у порядку Price-Time Priority. */
    public List<RestingOrder> restingOrders() {
        List<RestingOrder> orders = new ArrayList<>(active.size());
        for (NavigableMap<Long, ArrayDeque<Order>> side : List.of(bids, asks)) {
            side.values().forEach(level -> level.forEach(order -> orders.add(order.view())));
        }
        return orders;
    }

    MatchResult place(PlaceOrder command) {
        OrderRejected.Reason invalid = validate(command);
        if (invalid != null) {
            return rejected(command.orderId(), command.ownerId(), invalid);
        }
        ownersOfKnownOrders.put(command.orderId(), command.ownerId());
        Order order = new Order(command, ++lastSequence);
        List<EngineEvent> events = new ArrayList<>();
        events.add(new OrderAccepted(instrumentId, order.orderId(), order.ownerId(), order.side(),
                order.type(), order.priceMinor(), command.quantity(), lastSequence));

        Stop stop = match(order, events);
        OrderStatus status;
        if (stop == Stop.FILLED) {
            status = OrderStatus.FILLED;
        } else if (stop == Stop.SELF_TRADE || order.type() == OrderType.MARKET) {
            OrderCancelled.Reason reason = stop == Stop.SELF_TRADE
                    ? OrderCancelled.Reason.SELF_TRADE_PREVENTION
                    : OrderCancelled.Reason.NO_LIQUIDITY;
            events.add(new OrderCancelled(instrumentId, order.orderId(), order.ownerId(), order.remaining(), reason));
            return new MatchResult(order.orderId(), OrderStatus.CANCELLED, order.filled(), 0, events);
        } else {
            rest(order);
            status = order.filled() > 0 ? OrderStatus.PARTIALLY_FILLED : OrderStatus.NEW;
        }
        return new MatchResult(order.orderId(), status, order.filled(), order.remaining(), events);
    }

    MatchResult cancel(CancelOrder command) {
        if (command.orderId() == null || command.ownerId() == null) {
            return rejected(command.orderId(), command.ownerId(), OrderRejected.Reason.INVALID_ORDER);
        }
        if (!command.ownerId().equals(ownersOfKnownOrders.get(command.orderId()))) {
            return rejected(command.orderId(), command.ownerId(), OrderRejected.Reason.ORDER_NOT_FOUND);
        }
        Order order = active.remove(command.orderId());
        if (order == null) {
            return rejected(command.orderId(), command.ownerId(), OrderRejected.Reason.ORDER_NOT_ACTIVE);
        }
        NavigableMap<Long, ArrayDeque<Order>> side = levels(order.side());
        ArrayDeque<Order> level = side.get(order.priceMinor());
        level.remove(order);
        if (level.isEmpty()) {
            side.remove(order.priceMinor());
        }
        OrderCancelled event = new OrderCancelled(instrumentId, order.orderId(), order.ownerId(),
                order.remaining(), OrderCancelled.Reason.OWNER_REQUEST);
        return new MatchResult(order.orderId(), OrderStatus.CANCELLED, order.filled(), 0, List.of(event));
    }

    /** Крок 3 алгоритму 2.6.4; повертає причину зупинки зведення. */
    private Stop match(Order incoming, List<EngineEvent> events) {
        NavigableMap<Long, ArrayDeque<Order>> opposite = levels(incoming.side().opposite());
        while (incoming.remaining() > 0 && !opposite.isEmpty()) {
            Map.Entry<Long, ArrayDeque<Order>> best = opposite.firstEntry();
            long levelPrice = best.getKey();
            if (incoming.type() == OrderType.LIMIT && !crosses(incoming, levelPrice)) {
                return Stop.NO_CROSS;
            }
            ArrayDeque<Order> level = best.getValue();
            while (incoming.remaining() > 0 && !level.isEmpty()) {
                Order resting = level.peekFirst();
                if (resting.ownerId().equals(incoming.ownerId())) {
                    return Stop.SELF_TRADE;
                }
                long qty = Math.min(incoming.remaining(), resting.remaining());
                incoming.fill(qty);
                resting.fill(qty);
                events.add(trade(incoming, resting, levelPrice, qty));
                if (resting.isFilled()) {
                    level.pollFirst();
                    active.remove(resting.orderId());
                }
            }
            if (level.isEmpty()) {
                opposite.remove(levelPrice);
            }
        }
        return incoming.remaining() == 0 ? Stop.FILLED : Stop.BOOK_EXHAUSTED;
    }

    private OrderRejected.Reason validate(PlaceOrder command) {
        if (command.orderId() == null || command.ownerId() == null
                || command.side() == null || command.type() == null) {
            return OrderRejected.Reason.INVALID_ORDER;
        }
        if (command.quantity() <= 0) {
            return OrderRejected.Reason.INVALID_QUANTITY;
        }
        if (command.type() == OrderType.LIMIT && command.priceMinor() <= 0) {
            return OrderRejected.Reason.INVALID_PRICE;
        }
        if (ownersOfKnownOrders.containsKey(command.orderId())) {
            return OrderRejected.Reason.DUPLICATE_ORDER_ID;
        }
        return null;
    }

    private void rest(Order order) {
        levels(order.side()).computeIfAbsent(order.priceMinor(), price -> new ArrayDeque<>()).addLast(order);
        active.put(order.orderId(), order);
    }

    private TradeExecuted trade(Order incoming, Order resting, long priceMinor, long qty) {
        Order buy = incoming.side() == Side.BUY ? incoming : resting;
        Order sell = incoming.side() == Side.BUY ? resting : incoming;
        long sequence = ++lastSequence;
        return new TradeExecuted(instrumentId, UuidV5.from(instrumentId, "trade:" + sequence),
                buy.orderId(), sell.orderId(), buy.ownerId(), sell.ownerId(), priceMinor, qty, sequence);
    }

    private MatchResult rejected(UUID orderId, UUID ownerId, OrderRejected.Reason reason) {
        return new MatchResult(orderId, OrderStatus.REJECTED, 0, 0,
                List.of(new OrderRejected(instrumentId, orderId, ownerId, reason)));
    }

    private static boolean crosses(Order incoming, long levelPrice) {
        return incoming.side() == Side.BUY
                ? incoming.priceMinor() >= levelPrice
                : incoming.priceMinor() <= levelPrice;
    }

    private NavigableMap<Long, ArrayDeque<Order>> levels(Side side) {
        return side == Side.BUY ? bids : asks;
    }
}
