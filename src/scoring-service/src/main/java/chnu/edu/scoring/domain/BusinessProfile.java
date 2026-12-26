package chnu.edu.scoring.domain;

import java.time.LocalDate;
import java.util.Objects;

public record BusinessProfile(
        LocalDate foundedOn,
        long annualRevenueMinor,
        String industryCode,
        int adverseWeatherProbabilityBp,
        int minedAreaShareBp,
        int distanceToCombatZoneKm) {

    public BusinessProfile {
        Objects.requireNonNull(foundedOn, "foundedOn");
        Objects.requireNonNull(industryCode, "industryCode");
        if (annualRevenueMinor < 0 || distanceToCombatZoneKm < 0) {
            throw new IllegalArgumentException("Revenue and distance must not be negative");
        }
        if (outOfBp(adverseWeatherProbabilityBp) || outOfBp(minedAreaShareBp)) {
            throw new IllegalArgumentException("Probabilities and shares must be in [0..10000] bp");
        }
    }

    private static boolean outOfBp(int value) {
        return value < 0 || value > 10_000;
    }
}
