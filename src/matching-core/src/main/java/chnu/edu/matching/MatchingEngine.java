package chnu.edu.matching;

import chnu.edu.matching.command.CancelOrder;
import chnu.edu.matching.command.EngineCommand;
import chnu.edu.matching.command.PlaceOrder;
import chnu.edu.matching.event.OrderRejected;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Рушій зведення заявок: маршрутизує команди до книг інструментів (SRS-FUN-15, SRS-FUN-16).
 *
 * <p>Екземпляр не потокобезпечний: усі команди книг, призначених екземпляру, обробляє один потік
 * у порядку журналу {@code orders.commands} (Single Writer, SRS-NFR-SCAL-02). Обробка детермінована:
 * однакова послідовність команд дає однакові результати й події.
 */
public final class MatchingEngine {

    private final Map<UUID, OrderBook> books = new HashMap<>();

    public MatchResult handle(UUID instrumentId, EngineCommand command) {
        Objects.requireNonNull(instrumentId, "instrumentId");
        Objects.requireNonNull(command, "command");
        return switch (command) {
            case PlaceOrder place -> books.computeIfAbsent(instrumentId, OrderBook::new).place(place);
            case CancelOrder cancel -> {
                OrderBook book = books.get(instrumentId);
                yield book != null ? book.cancel(cancel) : new MatchResult(cancel.orderId(), OrderStatus.REJECTED,
                        0, 0, List.of(new OrderRejected(instrumentId, cancel.orderId(), cancel.ownerId(),
                                OrderRejected.Reason.ORDER_NOT_FOUND)));
            }
        };
    }

    public Optional<BookSnapshot> snapshot(UUID instrumentId) {
        return book(instrumentId).map(OrderBook::snapshot);
    }

    /** Замінює книгу інструмента відновленою зі знімка (SRS-NFR-REL-04). */
    public void restore(BookSnapshot snapshot) {
        Objects.requireNonNull(snapshot, "snapshot");
        books.put(snapshot.instrumentId(), OrderBook.restore(snapshot));
    }

    /** Вилучає книгу інструмента, наприклад після передачі розділу журналу іншому екземпляру. */
    public void remove(UUID instrumentId) {
        books.remove(instrumentId);
    }

    public Set<UUID> instruments() {
        return Set.copyOf(books.keySet());
    }

    /** Застосовує вікно дедуплікації до всіх книг; повертає кількість забутих ідентифікаторів. */
    public int forgetInactiveOrdersSubmittedBefore(Instant cutoff) {
        Objects.requireNonNull(cutoff, "cutoff");
        int forgotten = 0;
        for (OrderBook book : books.values()) {
            forgotten += book.forgetInactiveOrdersSubmittedBefore(cutoff);
        }
        return forgotten;
    }

    public Optional<OrderBook> book(UUID instrumentId) {
        return Optional.ofNullable(books.get(instrumentId));
    }
}
