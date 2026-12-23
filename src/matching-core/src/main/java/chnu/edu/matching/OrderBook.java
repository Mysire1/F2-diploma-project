package chnu.edu.matching;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.OptionalLong;
import java.util.TreeMap;
import java.util.function.LongSupplier;

/**
 * Книга заявок одного інструмента. Рівні цін зберігаються у {@link TreeMap},
 * заявки на рівні — у черзі FIFO ({@link ArrayDeque}), що реалізує пріоритет ціна-час.
 */
public final class OrderBook {
    private final TreeMap<Long, ArrayDeque<Order>> bids = new TreeMap<>(Comparator.reverseOrder());
    private final TreeMap<Long, ArrayDeque<Order>> asks = new TreeMap<>();
    private final Map<Long, Order> index = new HashMap<>();

    /** Найвища ціна купівлі, якщо є. */
    public OptionalLong bestBid() {
        return bids.isEmpty() ? OptionalLong.empty() : OptionalLong.of(bids.firstKey());
    }

    /** Найнижча ціна продажу, якщо є. */
    public OptionalLong bestAsk() {
        return asks.isEmpty() ? OptionalLong.empty() : OptionalLong.of(asks.firstKey());
    }

    /** Сумарний невиконаний обсяг на рівні ціни. */
    public long volumeAt(Side side, long price) {
        ArrayDeque<Order> level = sideOf(side).get(price);
        if (level == null) {
            return 0;
        }
        long volume = 0;
        for (Order order : level) {
            volume += order.getRemaining();
        }
        return volume;
    }

    /** Чи знаходиться заявка в книзі. */
    public boolean contains(long orderId) {
        return index.containsKey(orderId);
    }

    void rest(Order order) {
        sideOf(order.getSide())
                .computeIfAbsent(order.getPrice(), p -> new ArrayDeque<>())
                .addLast(order);
        index.put(order.getOrderId(), order);
    }

    boolean cancel(long orderId) {
        Order order = index.remove(orderId);
        if (order == null) {
            return false;
        }
        TreeMap<Long, ArrayDeque<Order>> levels = sideOf(order.getSide());
        ArrayDeque<Order> level = levels.get(order.getPrice());
        level.remove(order);
        if (level.isEmpty()) {
            levels.remove(order.getPrice());
        }
        return true;
    }

    List<Trade> match(Order incoming, LongSupplier tradeIds) {
        TreeMap<Long, ArrayDeque<Order>> opposite = sideOf(incoming.getSide().opposite());
        List<Trade> trades = new ArrayList<>();

        while (incoming.getRemaining() > 0 && !opposite.isEmpty()) {
            Map.Entry<Long, ArrayDeque<Order>> best = opposite.firstEntry();
            long levelPrice = best.getKey();
            if (incoming.getType() == OrderType.LIMIT && !crosses(incoming, levelPrice)) {
                break;
            }

            ArrayDeque<Order> level = best.getValue();
            while (incoming.getRemaining() > 0 && !level.isEmpty()) {
                Order resting = level.peekFirst();
                long qty = Math.min(incoming.getRemaining(), resting.getRemaining());
                incoming.fill(qty);
                resting.fill(qty);
                trades.add(trade(tradeIds.getAsLong(), incoming, resting, levelPrice, qty));
                if (resting.isFilled()) {
                    level.pollFirst();
                    index.remove(resting.getOrderId());
                }
            }
            if (level.isEmpty()) {
                opposite.remove(levelPrice);
            }
        }
        return trades;
    }

    private static boolean crosses(Order incoming, long levelPrice) {
        return incoming.getSide() == Side.BUY
                ? incoming.getPrice() >= levelPrice
                : incoming.getPrice() <= levelPrice;
    }

    private static Trade trade(long tradeId, Order incoming, Order resting, long price, long qty) {
        Order buy = incoming.getSide() == Side.BUY ? incoming : resting;
        Order sell = incoming.getSide() == Side.BUY ? resting : incoming;
        return new Trade(tradeId, buy.getOrderId(), sell.getOrderId(),
                buy.getTraderId(), sell.getTraderId(), price, qty);
    }

    private TreeMap<Long, ArrayDeque<Order>> sideOf(Side side) {
        return side == Side.BUY ? bids : asks;
    }
}
