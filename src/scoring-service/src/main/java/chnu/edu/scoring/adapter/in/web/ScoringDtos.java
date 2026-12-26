package chnu.edu.scoring.adapter.in.web;

import chnu.edu.scoring.application.ScoringService;
import chnu.edu.scoring.application.port.ScoringRepository;
import chnu.edu.scoring.domain.Assessment;
import chnu.edu.scoring.domain.RegionRisk;
import chnu.edu.scoring.domain.ReturnSimulation;
import chnu.edu.scoring.domain.ScoringInput;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

final class ScoringDtos {

    private ScoringDtos() {
    }

    record ScoringProfileRequest(
            @NotNull LocalDate foundedOn,
            @NotNull @Min(0) Long annualRevenueMinor,
            @NotNull @Pattern(regexp = "^[0-9]{2}(\\.[0-9]{1,2})?$") String industryCode,
            @NotNull @Pattern(regexp = "^UA-[0-9]{2}$") String regionCode,
            @NotNull @Min(0) @Max(10_000) Integer targetReturnBp,
            @NotNull @Min(10_000) @Max(50_000) Integer returnCapBp) {

        ScoringInput toInput() {
            return new ScoringInput(foundedOn, annualRevenueMinor, industryCode, regionCode, targetReturnBp,
                    returnCapBp);
        }
    }

    record ScoringProfile(UUID campaignId, LocalDate foundedOn, long annualRevenueMinor, String industryCode,
                          String regionCode, int targetReturnBp, int returnCapBp, Instant updatedAt) {

        static ScoringProfile of(ScoringRepository.StoredProfile stored) {
            ScoringInput input = stored.input();
            return new ScoringProfile(stored.campaignId(), input.foundedOn(), input.annualRevenueMinor(),
                    input.industryCode(), input.regionCode(), input.targetReturnBp(), input.returnCapBp(),
                    stored.updatedAt());
        }
    }

    record FactorScore(String name, int score, int weightBp) {
    }

    record Simulation(int scenarios, int expectedReturnBp, int lossProbabilityBp, int valueAtRisk95Bp) {

        static Simulation of(ReturnSimulation.Result result) {
            return new Simulation(result.scenarios(), result.expectedReturnBp(), result.lossProbabilityBp(),
                    result.valueAtRisk95Bp());
        }
    }

    record RegionRiskResponse(String regionCode, int adverseWeatherProbabilityBp, int minedAreaShareBp,
                              int distanceToCombatZoneKm) {

        static RegionRiskResponse of(String regionCode, RegionRisk risk) {
            return risk == null ? null : new RegionRiskResponse(regionCode, risk.adverseWeatherProbabilityBp(),
                    risk.minedAreaShareBp(), risk.distanceToCombatZoneKm());
        }
    }

    record CampaignAssessment(UUID campaignId, int score, String ratingClass, List<FactorScore> factors,
                              Simulation simulation, RegionRiskResponse regionRisk, Instant computedAt,
                              boolean stale) {

        static CampaignAssessment of(ScoringService.Evaluation evaluation, Map<String, Integer> weights) {
            Assessment assessment = evaluation.assessment();
            List<FactorScore> factors = weights.entrySet().stream()
                    .map(weight -> new FactorScore(weight.getKey(),
                            assessment.rating().factorScores().getOrDefault(weight.getKey(), 0), weight.getValue()))
                    .toList();
            return new CampaignAssessment(assessment.campaignId(), assessment.rating().score(),
                    assessment.rating().grade().name(), factors, Simulation.of(assessment.simulation()),
                    RegionRiskResponse.of(evaluation.regionCode(), assessment.regionRisk()), assessment.computedAt(),
                    evaluation.stale());
        }
    }

    record CampaignOffer(UUID campaignId, String title, long sharePriceMinor, int score, String ratingClass,
                         int expectedReturnBp, int lossProbabilityBp) {

        static CampaignOffer of(ScoringService.Offer offer) {
            Assessment assessment = offer.assessment();
            return new CampaignOffer(offer.campaignId(), offer.title(), offer.sharePriceMinor(),
                    assessment.rating().score(), assessment.rating().grade().name(),
                    assessment.simulation().expectedReturnBp(), assessment.simulation().lossProbabilityBp());
        }
    }

    record CampaignOfferList(List<CampaignOffer> items) {
    }
}
