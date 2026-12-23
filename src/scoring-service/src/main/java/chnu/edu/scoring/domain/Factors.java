package chnu.edu.scoring.domain;

import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.Map;

/** Фактори бальної моделі 2.6.7; параметри шкал задаються конструкторами. */
public final class Factors {

    private Factors() {
    }

    /** Історія бізнесу: лінійно від 2 000 б. (новий бізнес) до 10 000 б. (не менше {@code fullScoreYears}). */
    public record History(int fullScoreYears) implements RiskFactor {
        @Override
        public String name() {
            return "history";
        }

        @Override
        public int score(BusinessProfile profile, LocalDate asOf) {
            long months = Math.max(0, ChronoUnit.MONTHS.between(profile.foundedOn(), asOf));
            long capped = Math.min(months, fullScoreYears * 12L);
            return (int) (2_000 + 8_000 * capped / (fullScoreYears * 12L));
        }
    }

    /** Розмір бізнесу за річною виручкою: пороги у копійках і бали для кожного інтервалу. */
    public record Size(long smallThresholdMinor, long mediumThresholdMinor) implements RiskFactor {
        @Override
        public String name() {
            return "size";
        }

        @Override
        public int score(BusinessProfile profile, LocalDate asOf) {
            if (profile.annualRevenueMinor() < smallThresholdMinor) {
                return 3_000;
            }
            return profile.annualRevenueMinor() < mediumThresholdMinor ? 6_000 : 9_000;
        }
    }

    /** Галузь: бал за розділом КВЕД (перші два символи коду); невідомий розділ — {@code defaultScore}. */
    public record Industry(Map<String, Integer> scoreBySection, int defaultScore) implements RiskFactor {
        public Industry {
            scoreBySection = Map.copyOf(scoreBySection);
        }

        @Override
        public String name() {
            return "industry";
        }

        @Override
        public int score(BusinessProfile profile, LocalDate asOf) {
            String code = profile.industryCode();
            String section = code.length() >= 2 ? code.substring(0, 2) : code;
            return scoreBySection.getOrDefault(section, defaultScore);
        }
    }

    /** Погодний ризик регіону: {@code 10 000 − імовірність несприятливого сезону}. */
    public record Weather() implements RiskFactor {
        @Override
        public String name() {
            return "weather";
        }

        @Override
        public int score(BusinessProfile profile, LocalDate asOf) {
            return 10_000 - profile.adverseWeatherProbabilityBp();
        }
    }

    /**
     * Воєнний ризик регіону: {@code (10 000 − частка замінованих угідь) × min(1, відстань / safeDistanceKm)}.
     * Бізнес у зоні бойових дій (відстань 0) отримує 0 балів.
     */
    public record War(int safeDistanceKm) implements RiskFactor {
        @Override
        public String name() {
            return "war";
        }

        @Override
        public int score(BusinessProfile profile, LocalDate asOf) {
            long clear = 10_000L - profile.minedAreaShareBp();
            long distance = Math.min(profile.distanceToCombatZoneKm(), safeDistanceKm);
            return (int) (clear * distance / safeDistanceKm);
        }
    }
}
