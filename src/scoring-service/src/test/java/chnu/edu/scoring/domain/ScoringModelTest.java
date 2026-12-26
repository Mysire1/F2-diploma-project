package chnu.edu.scoring.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class ScoringModelTest {

    private static final LocalDate AS_OF = LocalDate.of(2027, 1, 15);

    private static BusinessProfile farm(int mined, int distanceKm) {
        return new BusinessProfile(LocalDate.of(2020, 1, 15), 500_000_000L, "01.11", 2_000, mined, distanceKm);
    }

    @Test
    @DisplayName("SRS-FUN-06: factors score history, size, industry, weather and war risk on a 0..10000 scale")
    void factorScores() {
        Rating rating = ScoringModel.defaults().rate(farm(500, 100), AS_OF);

        assertThat(rating.factorScores()).containsExactlyInAnyOrderEntriesOf(Map.of(
                "history", 10_000, "size", 6_000, "industry", 5_000, "weather", 8_000, "war", 4_750));
        assertThat(rating.score()).isEqualTo((10_000 * 1_500 + 6_000 * 1_500 + 5_000 * 1_500 + 8_000 * 2_000
                + 4_750 * 3_500) / 10_000);
        assertThat(rating.grade()).isEqualTo(Rating.Grade.B);
    }

    @Test
    @DisplayName("SRS-FUN-06: war risk dominates: the combat zone gives 0 war points and a lower grade")
    void warRisk() {
        Rating safe = ScoringModel.defaults().rate(farm(0, 300), AS_OF);
        Rating frontline = ScoringModel.defaults().rate(farm(3_000, 0), AS_OF);

        assertThat(safe.factorScores().get("war")).isEqualTo(10_000);
        assertThat(frontline.factorScores().get("war")).isZero();
        assertThat(safe.grade()).isEqualTo(Rating.Grade.A);
        assertThat(frontline.grade()).isEqualTo(Rating.Grade.C);
        assertThat(frontline.defaultProbabilityBp(2_000)).isGreaterThan(safe.defaultProbabilityBp(2_000));
    }

    @Test
    void scalesAndValidation() {
        Factors.History history = new Factors.History(5);
        BusinessProfile young = new BusinessProfile(AS_OF, 0, "9", 0, 0, 0);
        assertThat(history.score(young, AS_OF)).isEqualTo(2_000);
        assertThat(new Factors.Size(100, 1_000).score(young, AS_OF)).isEqualTo(3_000);
        assertThat(new Factors.Size(0, 0).score(young, AS_OF)).isEqualTo(9_000);
        assertThat(new Factors.Industry(Map.of(), 4_000).score(young, AS_OF)).isEqualTo(4_000);
        assertThat(Rating.of(1_000, Map.of()).grade()).isEqualTo(Rating.Grade.D);

        assertThatThrownBy(() -> new ScoringModel(List.of(new ScoringModel.Weighted(new Factors.Weather(), 9_999))))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new BusinessProfile(AS_OF, -1, "01", 0, 0, 0))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new BusinessProfile(AS_OF, 0, "01", 10_001, 0, 0))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
