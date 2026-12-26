package chnu.edu.scoring.domain;

import java.time.Instant;
import java.time.LocalDate;
import java.util.Objects;
import java.util.UUID;

public record Assessment(UUID campaignId, Rating rating, ReturnSimulation.Result simulation, RegionRisk regionRisk,
                         Instant computedAt) {

    public record SimulationSettings(int volumeVolatilityBp, int priceVolatilityBp, int maxDefaultProbabilityBp,
                                     int recoveryRateBp, int scenarios) {
    }

    public Assessment {
        Objects.requireNonNull(campaignId, "campaignId");
        Objects.requireNonNull(rating, "rating");
        Objects.requireNonNull(simulation, "simulation");
        Objects.requireNonNull(computedAt, "computedAt");
    }

    public static Assessment compute(UUID campaignId, ScoringInput input, RegionRisk risk, ScoringModel model,
                                     SimulationSettings settings, Instant now, LocalDate asOf) {
        Rating rating = model.rate(input.profile(risk), asOf);
        ReturnSimulation.Parameters parameters = new ReturnSimulation.Parameters(input.targetReturnBp(),
                input.returnCapBp(), settings.volumeVolatilityBp(), settings.priceVolatilityBp(),
                rating.defaultProbabilityBp(settings.maxDefaultProbabilityBp()), settings.recoveryRateBp());
        ReturnSimulation.Result result = ReturnSimulation.simulate(parameters, settings.scenarios(), seed(campaignId));
        return new Assessment(campaignId, rating, result, risk, now);
    }

    static long seed(UUID campaignId) {
        return campaignId.getMostSignificantBits() ^ campaignId.getLeastSignificantBits();
    }
}
