package chnu.edu.portfolio.domain;

import java.util.Objects;
import java.util.UUID;

public record CampaignOffer(UUID campaignId, String title, long sharePriceMinor, int score, RatingClass ratingClass,
                            int expectedReturnBp, int lossProbabilityBp) {

    public CampaignOffer {
        Objects.requireNonNull(campaignId, "campaignId");
        Objects.requireNonNull(ratingClass, "ratingClass");
        if (sharePriceMinor <= 0 || score < 0 || score > 10_000) {
            throw new IllegalArgumentException("Invalid offer for campaign " + campaignId);
        }
    }
}
