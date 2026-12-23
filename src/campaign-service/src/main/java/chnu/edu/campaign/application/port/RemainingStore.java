package chnu.edu.campaign.application.port;

import java.util.Map;
import java.util.UUID;

public interface RemainingStore {

    enum ReserveResult { RESERVED, INSUFFICIENT, MISSING }

    ReserveResult reserve(UUID campaignId, UUID investmentId, UUID investorId, long amountMinor);

    void release(UUID campaignId, long amountMinor);

    void clearReservation(UUID investmentId);

    void initialize(UUID campaignId, long remainingMinor);

    Long current(UUID campaignId);

    Map<UUID, Long> liveReservations(UUID campaignId);

    void adjust(UUID campaignId, long deltaMinor);
}
