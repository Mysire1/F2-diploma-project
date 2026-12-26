package chnu.edu.campaign.adapter.in.web;

import chnu.edu.campaign.adapter.in.web.Responses.WorkStageResponse;
import chnu.edu.campaign.application.CampaignQueries;
import chnu.edu.campaign.application.port.CampaignRepository.CampaignView;
import chnu.edu.campaign.domain.Campaign;
import chnu.edu.campaign.domain.CampaignPlan;
import chnu.edu.campaign.domain.CampaignStatus;
import chnu.edu.campaign.domain.IssuerProfile;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Past;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

final class CampaignDtos {

    private CampaignDtos() {
    }

    record CreateCampaignRequest(
            @NotBlank @Size(max = 200) String title,
            @NotNull Campaign.ContractType contractType,
            @NotNull @Min(100_000) @Max(10_000_000_000L) Long targetAmountMinor,
            @NotNull @Min(1) @Max(100_000_000) Long sharePriceMinor,
            @NotNull Instant fundingDeadline,
            @NotNull @Valid Terms terms,
            @NotNull @Valid Issuer issuer,
            @NotNull @Size(min = 1, max = 10) List<@NotNull @Valid Stage> stages) {

        CampaignPlan plan() {
            return new CampaignPlan(title, contractType, targetAmountMinor, sharePriceMinor, fundingDeadline,
                    new CampaignPlan.ContractTerms(terms.productUnit(), terms.productQuantityMilli(),
                            terms.discountBp(), terms.revenueShareBp(), terms.returnCapBp()),
                    stages.stream().map(s -> new CampaignPlan.StagePlan(s.title(), s.trancheBp(), s.verifierId()))
                            .toList());
        }

        IssuerProfile issuerProfile() {
            return new IssuerProfile(issuer.legalName(), issuer.regionCode(), issuer.industryCode(),
                    issuer.foundedOn());
        }
    }

    record Terms(
            @Size(min = 1, max = 16) String productUnit,
            @Min(1) @Max(1_000_000_000_000L) Long productQuantityMilli,
            @Min(0) @Max(10_000) Integer discountBp,
            @Min(1) @Max(10_000) Integer revenueShareBp,
            @Min(10_000) @Max(50_000) Integer returnCapBp) {
    }

    record Issuer(
            @NotBlank @Size(max = 255) String legalName,
            @NotNull @Pattern(regexp = "^UA-[0-9]{2}$") String regionCode,
            @NotNull @Pattern(regexp = "^[0-9]{2}(\\.[0-9]{1,2})?$") String industryCode,
            @NotNull @Past LocalDate foundedOn) {
    }

    record Stage(
            @NotBlank @Size(max = 200) String title,
            @NotNull @Min(1) @Max(10_000) Integer trancheBp,
            @NotNull UUID verifierId) {
    }

    record TransitionRequest(@NotNull CampaignStatus targetStatus, @Size(max = 500) String reason) {
    }

    record TransitionResponse(UUID campaignId, CampaignStatus from, CampaignStatus to, Instant occurredAt) {
        static TransitionResponse of(Campaign.Transition t) {
            return new TransitionResponse(t.campaignId(), t.from(), t.to(), t.occurredAt());
        }
    }

    record IssuerResponse(String legalName, String regionCode, String industryCode, LocalDate foundedOn) {
        static IssuerResponse of(IssuerProfile issuer) {
            return new IssuerResponse(issuer.legalName(), issuer.regionCode(), issuer.industryCode(),
                    issuer.foundedOn());
        }
    }

    record CampaignSummary(UUID id, String title, Campaign.ContractType contractType, CampaignStatus status,
                           long targetAmountMinor, long sharePriceMinor, long raisedMinor, Instant fundingDeadline,
                           UUID issuerUserId, IssuerResponse issuer, Instant createdAt) {
        static CampaignSummary of(CampaignView view) {
            Campaign c = view.campaign();
            return new CampaignSummary(c.id(), c.title(), c.contractType(), c.status(), c.targetAmountMinor(),
                    c.sharePriceMinor(), view.raisedMinor(), c.fundingDeadline(), c.issuerUserId(),
                    IssuerResponse.of(view.issuer()), view.createdAt());
        }
    }

    record CampaignPage(List<CampaignSummary> items, String nextCursor) {
    }

    record TermsResponse(String productUnit, Long productQuantityMilli, Integer discountBp, Integer revenueShareBp,
                         Integer returnCapBp) {
    }

    record CampaignDetails(UUID id, String title, Campaign.ContractType contractType, CampaignStatus status,
                           long targetAmountMinor, long sharePriceMinor, long raisedMinor, Instant fundingDeadline,
                           UUID issuerUserId, IssuerResponse issuer, Instant createdAt, TermsResponse terms,
                           List<WorkStageResponse> stages) {
        static CampaignDetails of(CampaignQueries.Details details) {
            CampaignSummary s = CampaignSummary.of(details.view());
            CampaignPlan.ContractTerms t = details.view().terms();
            return new CampaignDetails(s.id(), s.title(), s.contractType(), s.status(), s.targetAmountMinor(),
                    s.sharePriceMinor(), s.raisedMinor(), s.fundingDeadline(), s.issuerUserId(), s.issuer(),
                    s.createdAt(),
                    new TermsResponse(t.productUnit(), t.productQuantityMilli(), t.discountBp(), t.revenueShareBp(),
                            t.returnCapBp()),
                    details.stages().stream().map(WorkStageResponse::of).toList());
        }
    }
}
