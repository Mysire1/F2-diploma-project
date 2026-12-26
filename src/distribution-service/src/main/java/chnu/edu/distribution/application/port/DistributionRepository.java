package chnu.edu.distribution.application.port;

import chnu.edu.distribution.domain.Distribution;
import chnu.edu.distribution.domain.Holder;
import chnu.edu.distribution.domain.Payout;
import chnu.edu.distribution.domain.PayoutStatus;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface DistributionRepository {

    record CampaignInfo(UUID campaignId, UUID issuerUserId, String status) {
    }

    record StoredPayout(UUID distributionId, UUID holderId, long amountMinor, String idempotencyKey,
                        PayoutStatus status) {
    }

    record Summary(Distribution distribution, int holders, long paidMinor) {
    }

    Optional<CampaignInfo> campaign(UUID campaignId);

    void saveCampaign(UUID campaignId, UUID issuerUserId, String status, Instant now);

    boolean markProcessed(String consumerGroup, UUID messageId, Instant now);

    boolean insert(Distribution distribution);

    Optional<Distribution> findByKey(UUID campaignId, String idempotencyKey);

    Optional<Summary> summary(UUID distributionId);

    List<Distribution> lockByStatus(String status, int limit);

    void update(Distribution distribution);

    void insertRegister(UUID distributionId, List<Holder> holders, List<Payout> payouts);

    List<StoredPayout> lockPending(UUID distributionId, int limit);

    void markPaid(UUID distributionId, UUID holderId, Instant paidAt);

    long paidAmount(UUID distributionId);

    boolean hasUnpaid(UUID distributionId);
}
