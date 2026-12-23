package chnu.edu.matching.service.application;

import chnu.edu.matching.BookSnapshot;
import java.util.List;

public record PartitionSnapshot(int partition, long journalOffset, List<BookSnapshot> books) {

    public PartitionSnapshot {
        if (partition < 0 || journalOffset < 0) {
            throw new IllegalArgumentException("partition and journalOffset must be non-negative");
        }
        books = List.copyOf(books);
    }
}
