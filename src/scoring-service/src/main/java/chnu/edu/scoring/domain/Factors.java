package chnu.edu.scoring.domain;

import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.Map;

public final class Factors {

    private Factors() {
    }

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
