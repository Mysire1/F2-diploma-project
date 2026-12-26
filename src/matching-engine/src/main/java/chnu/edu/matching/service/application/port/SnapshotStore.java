package chnu.edu.matching.service.application.port;

import chnu.edu.matching.service.application.PartitionSnapshot;
import java.util.Optional;

public interface SnapshotStore {

    void save(PartitionSnapshot snapshot);

    Optional<PartitionSnapshot> findLatest(int partition, long beforeOffset);
}
