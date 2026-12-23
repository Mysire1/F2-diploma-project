package chnu.edu.campaign.domain;

import java.util.EnumSet;
import java.util.Map;
import java.util.Set;

/**
 * Стани скінченного автомата кампанії (SRS-FUN-02): «збір коштів → ескроу → виконання етапів → продаж
 * продукції → розподіл прибутку → завершення»; скасування можливе до завершення збору коштів.
 */
public enum CampaignStatus {
    DRAFT,
    FUNDRAISING,
    ESCROW,
    STAGES_IN_PROGRESS,
    SALES,
    DISTRIBUTION,
    COMPLETED,
    CANCELLED;

    private static final Map<CampaignStatus, Set<CampaignStatus>> ALLOWED = Map.of(
            DRAFT, EnumSet.of(FUNDRAISING, CANCELLED),
            FUNDRAISING, EnumSet.of(ESCROW, CANCELLED),
            ESCROW, EnumSet.of(STAGES_IN_PROGRESS),
            STAGES_IN_PROGRESS, EnumSet.of(SALES),
            SALES, EnumSet.of(DISTRIBUTION),
            DISTRIBUTION, EnumSet.of(COMPLETED),
            COMPLETED, EnumSet.noneOf(CampaignStatus.class),
            CANCELLED, EnumSet.noneOf(CampaignStatus.class));

    public boolean canTransitionTo(CampaignStatus target) {
        return ALLOWED.get(this).contains(target);
    }
}
