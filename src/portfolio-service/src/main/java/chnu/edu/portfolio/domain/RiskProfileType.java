package chnu.edu.portfolio.domain;

import java.util.EnumSet;
import java.util.Set;

public enum RiskProfileType {
    CONSERVATIVE(EnumSet.of(RatingClass.A)),
    MODERATE(EnumSet.of(RatingClass.A, RatingClass.B)),
    AGGRESSIVE(EnumSet.of(RatingClass.A, RatingClass.B, RatingClass.C));

    private final Set<RatingClass> allowed;

    RiskProfileType(Set<RatingClass> allowed) {
        this.allowed = allowed;
    }

    public boolean allows(RatingClass ratingClass) {
        return allowed.contains(ratingClass);
    }
}
