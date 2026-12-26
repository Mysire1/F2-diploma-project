package chnu.edu.campaign.domain;

import java.time.Duration;
import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

public record CampaignPlan(
        String title,
        Campaign.ContractType contractType,
        long targetAmountMinor,
        long sharePriceMinor,
        Instant fundingDeadline,
        ContractTerms terms,
        List<StagePlan> stages) {

    public static final int MAX_STAGES = 10;
    public static final int FULL_TRANCHE_BP = 10_000;
    public static final Duration MAX_FUNDING_PERIOD = Duration.ofDays(365);

    public CampaignPlan {
        Objects.requireNonNull(title, "title");
        Objects.requireNonNull(contractType, "contractType");
        Objects.requireNonNull(fundingDeadline, "fundingDeadline");
        Objects.requireNonNull(terms, "terms");
        stages = stages == null ? List.of() : List.copyOf(stages);
    }

    public record ContractTerms(String productUnit, Long productQuantityMilli, Integer discountBp,
                                Integer revenueShareBp, Integer returnCapBp) {
    }

    public record StagePlan(String title, int trancheBp, UUID verifierId) {
    }

    public void validate(UUID issuerUserId, Instant now) {
        if (targetAmountMinor % sharePriceMinor != 0) {
            throw unprocessable("target-not-multiple", "targetAmountMinor must be a multiple of sharePriceMinor");
        }
        if (!fundingDeadline.isAfter(now) || fundingDeadline.isAfter(now.plus(MAX_FUNDING_PERIOD))) {
            throw unprocessable("invalid-deadline", "fundingDeadline must be within the next 365 days");
        }
        validateTerms();
        if (stages.isEmpty() || stages.size() > MAX_STAGES) {
            throw unprocessable("invalid-stages", "A campaign needs from 1 to 10 work stages");
        }
        long total = 0;
        Set<UUID> verifiers = new HashSet<>();
        for (StagePlan stage : stages) {
            total += stage.trancheBp();
            verifiers.add(stage.verifierId());
        }
        if (total != FULL_TRANCHE_BP) {
            throw unprocessable("tranches-not-full", "Stage tranches must sum to 10000 basis points");
        }
        if (verifiers.contains(issuerUserId)) {
            throw unprocessable("issuer-as-verifier", "An issuer cannot verify stages of its own campaign");
        }
    }

    private void validateTerms() {
        boolean anyForward = terms.productUnit() != null || terms.productQuantityMilli() != null
                || terms.discountBp() != null;
        boolean anyRevenueShare = terms.revenueShareBp() != null || terms.returnCapBp() != null;
        boolean forward = terms.productUnit() != null && terms.productQuantityMilli() != null
                && terms.discountBp() != null;
        boolean revenueShare = terms.revenueShareBp() != null && terms.returnCapBp() != null;
        boolean valid = contractType == Campaign.ContractType.FORWARD
                ? forward && !anyRevenueShare
                : revenueShare && !anyForward;
        if (!valid) {
            throw unprocessable("invalid-terms", contractType == Campaign.ContractType.FORWARD
                    ? "A forward contract needs productUnit, productQuantityMilli and discountBp only"
                    : "A revenue share contract needs revenueShareBp and returnCapBp only");
        }
    }

    private static DomainException unprocessable(String slug, String message) {
        return new DomainException(DomainException.Kind.UNPROCESSABLE, slug, message);
    }
}
