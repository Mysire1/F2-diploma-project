package chnu.edu.campaign.domain;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/** Кампанія з контрактом (SRS-FUN-01) і поточним станом автомата (SRS-FUN-02). */
public record Campaign(
        UUID id,
        UUID issuerId,
        UUID issuerUserId,
        String title,
        ContractType contractType,
        CampaignStatus status,
        long targetAmountMinor,
        long sharePriceMinor,
        Instant fundingDeadline,
        int version) {

    public enum ContractType { FORWARD, REVENUE_SHARE }

    public static final long MIN_INVESTMENT_MINOR = 100_000;
    public static final long MAX_INVESTMENT_MINOR = 100_000_000;

    public Campaign {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(status, "status");
        if (targetAmountMinor <= 0 || sharePriceMinor <= 0 || targetAmountMinor % sharePriceMinor != 0) {
            throw new IllegalArgumentException("Target must be a positive multiple of the share price");
        }
    }

    public long totalShares() {
        return targetAmountMinor / sharePriceMinor;
    }

    /** Перехід стану; недопустимий перехід — {@code 409} (SRS-FUN-02). */
    public Transition transitionTo(CampaignStatus target, UUID actorId, String reason, Instant now) {
        if (!status.canTransitionTo(target)) {
            throw new DomainException(DomainException.Kind.CONFLICT, "invalid-transition",
                    "Campaign " + id + " cannot move from " + status + " to " + target);
        }
        return new Transition(id, status, target, actorId, reason, now);
    }

    /**
     * Перевірки інвестиції до резервування (алгоритм 2.6.5, кроки 2–3; 2.4.3): кампанія збирає кошти,
     * строк не минув, інвестор не є емітентом, сума в межах [1000,00 грн..1 000 000,00 грн] і кратна ціні частки.
     */
    public long sharesFor(long amountMinor, UUID investorId, Instant now) {
        if (status != CampaignStatus.FUNDRAISING || !now.isBefore(fundingDeadline)) {
            throw new DomainException(DomainException.Kind.CONFLICT, "campaign-not-fundraising",
                    "Campaign " + id + " is not accepting investments");
        }
        if (investorId.equals(issuerUserId)) {
            throw new DomainException(DomainException.Kind.FORBIDDEN, "own-campaign",
                    "An issuer cannot invest in its own campaign");
        }
        if (amountMinor < MIN_INVESTMENT_MINOR || amountMinor > MAX_INVESTMENT_MINOR) {
            throw new DomainException(DomainException.Kind.UNPROCESSABLE, "amount-out-of-range",
                    "Amount must be between 100000 and 100000000");
        }
        if (amountMinor % sharePriceMinor != 0) {
            throw new DomainException(DomainException.Kind.UNPROCESSABLE, "amount-not-multiple",
                    "Amount must be a multiple of the share price " + sharePriceMinor);
        }
        return amountMinor / sharePriceMinor;
    }

    /** Запис аудиторського журналу переходів (SRS-FUN-03). */
    public record Transition(UUID campaignId, CampaignStatus from, CampaignStatus to, UUID actorId, String reason,
                             Instant occurredAt) {
    }
}
