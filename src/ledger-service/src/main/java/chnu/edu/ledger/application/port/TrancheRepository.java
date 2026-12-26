package chnu.edu.ledger.application.port;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public interface TrancheRepository {

    record Holding(UUID holderId, long shares) {
    }

    boolean exists(UUID stageId);

    long releasedAmount(UUID escrowAccountId);

    void insertReleased(UUID id, UUID campaignId, UUID stageId, UUID escrowAccountId, long amountMinor, UUID entryId,
                        Instant releasedAt);

    List<Holding> holders(UUID instrumentId, Instant asOf);
}
