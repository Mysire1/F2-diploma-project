package chnu.edu.scoring.domain;

import java.util.Map;

public record Rating(int score, Grade grade, Map<String, Integer> factorScores) {

    public enum Grade { A, B, C, D }

    public Rating {
        factorScores = Map.copyOf(factorScores);
    }

    static Rating of(int score, Map<String, Integer> factorScores) {
        Grade grade = score >= 8_000 ? Grade.A : score >= 6_000 ? Grade.B : score >= 4_000 ? Grade.C : Grade.D;
        return new Rating(score, grade, factorScores);
    }

    public int defaultProbabilityBp(int maxBp) {
        return (int) ((long) maxBp * (10_000 - score) / 10_000);
    }
}
