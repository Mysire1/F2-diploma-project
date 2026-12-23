package chnu.edu.scoring.domain;

import java.util.Map;

/**
 * Рейтинг бізнесу: інтегральний бал від 0 до 10 000, клас і бали окремих факторів для пояснення
 * інвестору (інтерпретованість бальної моделі, 1.2).
 */
public record Rating(int score, Grade grade, Map<String, Integer> factorScores) {

    public enum Grade { A, B, C, D }

    public Rating {
        factorScores = Map.copyOf(factorScores);
    }

    static Rating of(int score, Map<String, Integer> factorScores) {
        Grade grade = score >= 8_000 ? Grade.A : score >= 6_000 ? Grade.B : score >= 4_000 ? Grade.C : Grade.D;
        return new Rating(score, grade, factorScores);
    }

    /** Імовірність невиконання контракту в базисних пунктах: лінійно від 0 (бал 10 000) до {@code maxBp} (бал 0). */
    public int defaultProbabilityBp(int maxBp) {
        return (int) ((long) maxBp * (10_000 - score) / 10_000);
    }
}
