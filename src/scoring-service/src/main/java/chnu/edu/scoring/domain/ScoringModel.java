package chnu.edu.scoring.domain;

import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

public final class ScoringModel {

    public record Weighted(RiskFactor factor, int weightBp) {
    }

    private final List<Weighted> factors;

    public ScoringModel(List<Weighted> factors) {
        this.factors = List.copyOf(factors);
        int total = this.factors.stream().mapToInt(Weighted::weightBp).sum();
        if (total != 10_000 || this.factors.stream().anyMatch(w -> w.weightBp() <= 0)) {
            throw new IllegalArgumentException("Factor weights must be positive and sum to 10000 bp, was " + total);
        }
    }

    public static ScoringModel defaults() {
        return new ScoringModel(List.of(
                new Weighted(new Factors.History(5), 1_500),
                new Weighted(new Factors.Size(100_000_000L, 1_000_000_000L), 1_500),
                new Weighted(new Factors.Industry(Map.of("01", 5_000, "10", 7_000, "46", 6_500), 6_000), 1_500),
                new Weighted(new Factors.Weather(), 2_000),
                new Weighted(new Factors.War(200), 3_500)));
    }

    public Map<String, Integer> weights() {
        Map<String, Integer> weights = new LinkedHashMap<>();
        for (Weighted entry : factors) {
            weights.put(entry.factor().name(), entry.weightBp());
        }
        return weights;
    }

    public Rating rate(BusinessProfile profile, LocalDate asOf) {
        Objects.requireNonNull(profile, "profile");
        Objects.requireNonNull(asOf, "asOf");
        Map<String, Integer> breakdown = new LinkedHashMap<>();
        long weighted = 0;
        for (Weighted entry : factors) {
            int score = entry.factor().score(profile, asOf);
            breakdown.put(entry.factor().name(), score);
            weighted += (long) score * entry.weightBp();
        }
        return Rating.of((int) (weighted / 10_000), breakdown);
    }
}
