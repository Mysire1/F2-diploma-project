package chnu.edu.matching.service.application;

import chnu.edu.matching.BookSnapshot;
import java.util.List;

/**
 * Узгоджений знімок усіх книг одного розділу журналу {@code orders.commands} після обробки команди
 * з offset {@code journalOffset}. Відновлення: завантаження книг і дочитування з {@code journalOffset + 1}.
 */
public record PartitionSnapshot(int partition, long journalOffset, List<BookSnapshot> books) {

    public PartitionSnapshot {
        if (partition < 0 || journalOffset < 0) {
            throw new IllegalArgumentException("partition and journalOffset must be non-negative");
        }
        books = List.copyOf(books);
    }
}
