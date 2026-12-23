package chnu.edu.matching.service.application.port;

import chnu.edu.matching.service.application.PartitionSnapshot;
import java.util.Optional;

/** Вихідний порт: збереження й читання знімків книг заявок (Matching Snapshot DB, 2.7.3). */
public interface SnapshotStore {

    void save(PartitionSnapshot snapshot);

    /**
     * Повертає найновіший знімок розділу з {@code journalOffset < beforeOffset}. Обмеження зверху
     * відкидає знімки, події яких могли не встигнути потрапити в зафіксовану транзакцію Kafka.
     */
    Optional<PartitionSnapshot> findLatest(int partition, long beforeOffset);
}
