package chnu.edu.matching.service.adapter.out.persistence;

import chnu.edu.common.id.UuidV7Generator;
import chnu.edu.matching.BookSnapshot;
import chnu.edu.matching.KnownOrder;
import chnu.edu.matching.RestingOrder;
import chnu.edu.matching.Side;
import chnu.edu.matching.service.application.PartitionSnapshot;
import chnu.edu.matching.service.application.port.SnapshotStore;
import chnu.edu.matching.service.config.MatchingProperties;
import java.sql.Timestamp;
import java.time.Clock;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Зберігає знімки книг у Matching Snapshot DB (таблиці 2.7.3 з доповненнями IM-11). Знімок розділу
 * записується однією транзакцією; зберігаються {@code keep} останніх знімків кожного розділу. Знімки
 * прив'язано до топіка журналу, тому книги іншого журналу не можуть бути відновлені помилково.
 */
@Component
public class JdbcSnapshotStore implements SnapshotStore {

    private final JdbcClient jdbc;
    private final JdbcTemplate batch;
    private final UuidV7Generator ids;
    private final Clock clock;
    private final int keep;
    private final String journalTopic;

    public JdbcSnapshotStore(JdbcClient jdbc, JdbcTemplate batch, UuidV7Generator ids, Clock clock,
                             MatchingProperties properties) {
        this.jdbc = jdbc;
        this.batch = batch;
        this.ids = ids;
        this.clock = clock;
        this.keep = properties.snapshot().keep();
        this.journalTopic = properties.topics().commands();
    }

    @Override
    @Transactional
    public void save(PartitionSnapshot snapshot) {
        Timestamp now = Timestamp.from(clock.instant());
        List<Object[]> orders = new ArrayList<>();
        List<Object[]> known = new ArrayList<>();
        for (BookSnapshot book : snapshot.books()) {
            UUID snapshotId = ids.next();
            jdbc.sql("""
                    INSERT INTO order_book_snapshots
                        (id, instrument_id, journal_topic, journal_partition, journal_offset, last_sequence,
                         created_at)
                    VALUES (?, ?, ?, ?, ?, ?, ?)
                    """)
                    .params(snapshotId, book.instrumentId(), journalTopic, snapshot.partition(), snapshot.journalOffset(),
                            book.lastSequence(), now)
                    .update();
            for (RestingOrder order : book.orders()) {
                orders.add(new Object[] {snapshotId, order.orderId(), order.ownerId(), order.side().name(),
                    order.priceMinor(), order.quantity(), order.remainingQuantity(), order.sequence()});
            }
            for (KnownOrder order : book.knownOrders()) {
                known.add(new Object[] {snapshotId, order.orderId(), order.ownerId(),
                    Timestamp.from(order.submittedAt())});
            }
        }
        batch.batchUpdate("""
                INSERT INTO snapshot_orders
                    (snapshot_id, order_id, owner_id, side, price_minor, quantity, remaining_quantity, sequence)
                VALUES (?, ?, ?, ?::side, ?, ?, ?, ?)
                """, orders);
        batch.batchUpdate("""
                INSERT INTO snapshot_known_orders (snapshot_id, order_id, owner_id, submitted_at)
                VALUES (?, ?, ?, ?)
                """, known);
        jdbc.sql("""
                DELETE FROM order_book_snapshots
                WHERE journal_topic = :topic AND journal_partition = :partition
                  AND journal_offset < (
                      SELECT MIN(journal_offset) FROM (
                          SELECT DISTINCT journal_offset FROM order_book_snapshots
                          WHERE journal_topic = :topic AND journal_partition = :partition
                          ORDER BY journal_offset DESC
                          LIMIT :keep) AS latest)
                """)
                .param("topic", journalTopic)
                .param("partition", snapshot.partition())
                .param("keep", keep)
                .update();
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<PartitionSnapshot> findLatest(int partition, long beforeOffset) {
        Optional<Long> offset = jdbc.sql("""
                SELECT MAX(journal_offset) FROM order_book_snapshots
                WHERE journal_topic = ? AND journal_partition = ? AND journal_offset < ?
                """)
                .params(journalTopic, partition, beforeOffset)
                .query(Long.class)
                .optional();
        return offset.map(found -> new PartitionSnapshot(partition, found, loadBooks(partition, found)));
    }

    private List<BookSnapshot> loadBooks(int partition, long journalOffset) {
        record Header(UUID id, UUID instrumentId, long lastSequence) {
        }
        List<Header> headers = jdbc.sql("""
                SELECT id, instrument_id, last_sequence FROM order_book_snapshots
                WHERE journal_topic = ? AND journal_partition = ? AND journal_offset = ?
                ORDER BY instrument_id
                """)
                .params(journalTopic, partition, journalOffset)
                .query((rs, n) -> new Header(rs.getObject("id", UUID.class), rs.getObject("instrument_id", UUID.class),
                        rs.getLong("last_sequence")))
                .list();
        Map<UUID, List<RestingOrder>> orders = new HashMap<>();
        Map<UUID, List<KnownOrder>> known = new HashMap<>();
        for (Header header : headers) {
            orders.put(header.id(), jdbc.sql("""
                    SELECT order_id, owner_id, side, price_minor, quantity, remaining_quantity, sequence
                    FROM snapshot_orders WHERE snapshot_id = ? ORDER BY sequence
                    """)
                    .param(header.id())
                    .query((rs, n) -> new RestingOrder(rs.getObject("order_id", UUID.class),
                            rs.getObject("owner_id", UUID.class), Side.valueOf(rs.getString("side")),
                            rs.getLong("price_minor"), rs.getLong("quantity"), rs.getLong("remaining_quantity"),
                            rs.getLong("sequence")))
                    .list());
            known.put(header.id(), jdbc.sql("""
                    SELECT order_id, owner_id, submitted_at FROM snapshot_known_orders
                    WHERE snapshot_id = ? ORDER BY submitted_at, order_id
                    """)
                    .param(header.id())
                    .query((rs, n) -> new KnownOrder(rs.getObject("order_id", UUID.class),
                            rs.getObject("owner_id", UUID.class), rs.getTimestamp("submitted_at").toInstant()))
                    .list());
        }
        return headers.stream()
                .map(h -> new BookSnapshot(h.instrumentId(), h.lastSequence(), orders.get(h.id()), known.get(h.id())))
                .toList();
    }
}
