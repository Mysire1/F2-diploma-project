package chnu.edu.matching;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MatchingEngineTest {
    private static final String INSTRUMENT = "UAH/USD";

    private MatchingEngine engine;
    private long nextId;

    @BeforeEach
    void setUp() {
        engine = new MatchingEngine();
        nextId = 1;
    }

    private ExecutionReport limit(String trader, Side side, long qty, long price) {
        return engine.submit(INSTRUMENT, new NewOrder(nextId++, trader, side, OrderType.LIMIT, price, qty));
    }

    private ExecutionReport market(String trader, Side side, long qty) {
        return engine.submit(INSTRUMENT, new NewOrder(nextId++, trader, side, OrderType.MARKET, 0, qty));
    }

    private OrderBook book() {
        return engine.book(INSTRUMENT);
    }

    @Test
    @DisplayName("Заявка без перетину лягає в книгу")
    void nonCrossingOrderRests() {
        ExecutionReport report = limit("A", Side.BUY, 10, 100);

        assertEquals(OrderStatus.NEW, report.status());
        assertTrue(report.trades().isEmpty());
        assertEquals(100, book().bestBid().getAsLong());
    }

    @Test
    @DisplayName("Пріоритет ціни: першою виконується найкраща ціна")
    void pricePriority() {
        limit("A", Side.SELL, 5, 105);
        limit("B", Side.SELL, 5, 103);

        ExecutionReport report = limit("C", Side.BUY, 5, 110);

        assertEquals(1, report.trades().size());
        assertEquals(103, report.trades().get(0).price());
    }

    @Test
    @DisplayName("Пріоритет часу: на одному рівні першою виконується раніша заявка")
    void timePriority() {
        ExecutionReport a = limit("A", Side.SELL, 5, 103);
        ExecutionReport b = limit("B", Side.SELL, 5, 103);

        ExecutionReport report = limit("C", Side.BUY, 5, 103);

        assertEquals(1, report.trades().size());
        assertEquals(a.orderId(), report.trades().get(0).sellOrderId());
        assertEquals("A", report.trades().get(0).sellerId());
        assertTrue(book().contains(b.orderId()));
        assertFalse(book().contains(a.orderId()));
    }

    @Test
    @DisplayName("Заявка проходить кілька рівнів цін")
    void sweepsMultipleLevels() {
        limit("A", Side.SELL, 5, 103);
        limit("B", Side.SELL, 8, 104);

        ExecutionReport report = limit("C", Side.BUY, 10, 105);

        assertEquals(2, report.trades().size());
        assertEquals(5, report.trades().get(0).quantity());
        assertEquals(103, report.trades().get(0).price());
        assertEquals(5, report.trades().get(1).quantity());
        assertEquals(104, report.trades().get(1).price());
        assertEquals(OrderStatus.FILLED, report.status());
        assertEquals(3, book().volumeAt(Side.SELL, 104));
    }

    @Test
    @DisplayName("Часткове виконання лімітної заявки: залишок лягає в книгу")
    void partialFillOfLimitOrder() {
        limit("A", Side.SELL, 4, 100);

        ExecutionReport report = limit("B", Side.BUY, 10, 100);

        assertEquals(OrderStatus.PARTIALLY_FILLED, report.status());
        assertEquals(100, book().bestBid().getAsLong());
        assertEquals(6, book().volumeAt(Side.BUY, 100));
    }

    @Test
    @DisplayName("Ціна угоди дорівнює ціні заявки, що стояла в книзі")
    void tradePriceIsRestingPrice() {
        limit("A", Side.SELL, 5, 100);

        ExecutionReport report = limit("B", Side.BUY, 5, 120);

        assertEquals(1, report.trades().size());
        assertEquals(100, report.trades().get(0).price());
    }

    @Test
    @DisplayName("Ринкова заявка: невиконаний залишок скасовується")
    void marketOrderRemainderCancelled() {
        limit("A", Side.SELL, 3, 100);
        limit("B", Side.SELL, 3, 101);

        ExecutionReport report = market("C", Side.BUY, 10);

        assertEquals(2, report.trades().size());
        assertEquals(OrderStatus.CANCELLED, report.status());
        assertEquals(6, report.filledQuantity());
        assertTrue(book().bestBid().isEmpty());
    }

    @Test
    @DisplayName("Скасування заявки прибирає її з книги, повторне скасування повертає false")
    void cancelOrder() {
        ExecutionReport report = limit("A", Side.BUY, 10, 100);

        assertTrue(engine.cancel(INSTRUMENT, report.orderId()));
        assertTrue(book().bestBid().isEmpty());
        assertFalse(engine.cancel(INSTRUMENT, report.orderId()));
    }

    @Test
    @DisplayName("Порожній рівень ціни видаляється після зведення")
    void emptyLevelRemoved() {
        limit("A", Side.SELL, 5, 100);

        limit("B", Side.BUY, 5, 100);

        assertTrue(book().bestAsk().isEmpty());
    }

    @Test
    @DisplayName("Некоректні заявки відхиляються з причиною")
    void invalidOrdersRejected() {
        ExecutionReport zeroQty = limit("A", Side.BUY, 0, 100);
        ExecutionReport zeroPrice = limit("A", Side.BUY, 10, 0);
        limit("A", Side.BUY, 10, 100);
        ExecutionReport duplicate = engine.submit(INSTRUMENT,
                new NewOrder(nextId - 1, "A", Side.BUY, OrderType.LIMIT, 100, 10));

        for (ExecutionReport report : new ExecutionReport[]{zeroQty, zeroPrice, duplicate}) {
            assertEquals(OrderStatus.REJECTED, report.status());
            assertFalse(report.rejectReason() == null || report.rejectReason().isBlank());
        }
    }

    @Test
    @DisplayName("Order.fill кидає виняток, якщо кількість перевищує залишок")
    void fillRejectsExcessQuantity() {
        Order order = new Order(new NewOrder(1, "A", Side.BUY, OrderType.LIMIT, 100, 5), 1);

        assertThrows(IllegalArgumentException.class, () -> order.fill(6));
    }
}
