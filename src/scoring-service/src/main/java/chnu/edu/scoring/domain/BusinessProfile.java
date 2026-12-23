package chnu.edu.scoring.domain;

import java.time.LocalDate;
import java.util.Objects;

/**
 * Вхідні дані бальної моделі (SRS-FUN-06): історія бізнесу ({@code foundedOn}), розмір (річна виручка),
 * галузь (КВЕД), погодний ризик регіону ({@code adverseWeatherProbabilityBp} — імовірність несприятливого
 * сезону в базисних пунктах), воєнний ризик регіону (частка замінованих угідь у базисних пунктах і відстань
 * до зони бойових дій у кілометрах).
 */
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
