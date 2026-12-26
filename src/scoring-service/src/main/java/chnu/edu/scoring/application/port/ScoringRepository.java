package chnu.edu.scoring.application.port;

import chnu.edu.scoring.domain.Assessment;
import chnu.edu.scoring.domain.ScoringInput;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface ScoringRepository {

    record StoredProfile(UUID campaignId, ScoringInput input, Instant updatedAt) {
    }

    record CampaignListing(UUID campaignId, String title, long sharePriceMinor) {
    }

    StoredProfile saveProfile(UUID campaignId, ScoringInput input, Instant now);

    Optional<StoredProfile> findProfile(UUID campaignId);

    Optional<Assessment> findAssessment(UUID campaignId);

    void saveAssessment(Assessment assessment);

    void deleteAssessment(UUID campaignId);

    boolean markProcessed(String consumerGroup, UUID messageId, Instant now);

    void saveCampaign(UUID campaignId, String status, String title, Long sharePriceMinor, Instant now);

    List<CampaignListing> fundraisingCampaigns();
}
