package chnu.edu.scoring.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class AssessmentTest {

    private static final UUID CAMPAIGN = UUID.fromString("0190a1b2-0000-7000-8000-000000000001");
    private static final ScoringInput INPUT = new ScoringInput(LocalDate.of(2018, 3, 1), 2_500_000_000L, "01.11",
            "UA-73", 1_500, 20_000);
    private static final Assessment.SimulationSettings SETTINGS =
            new Assessment.SimulationSettings(2_000, 1_500, 3_000, 3_000, 10_000);
    private static final Instant NOW = Instant.parse("2027-03-01T10:00:00Z");

    @Test
    @DisplayName("SRS-FUN-06, SRS-FUN-07: the assessment combines the stored input with the region risk")
    void computeCombinesInputAndRegionRisk() {
        Assessment safe = Assessment.compute(CAMPAIGN, INPUT, new RegionRisk(1_800, 0, 600), ScoringModel.defaults(),
                SETTINGS, NOW, LocalDate.of(2027, 3, 1));
        Assessment frontline = Assessment.compute(CAMPAIGN, INPUT, new RegionRisk(2_500, 3_000, 10),
                ScoringModel.defaults(), SETTINGS, NOW, LocalDate.of(2027, 3, 1));

        assertThat(safe.rating().score()).isGreaterThan(frontline.rating().score());
        assertThat(safe.rating().factorScores()).containsKeys("history", "size", "industry", "weather", "war");
        assertThat(safe.simulation().scenarios()).isEqualTo(10_000);
        assertThat(frontline.simulation().lossProbabilityBp()).isGreaterThan(safe.simulation().lossProbabilityBp());
        assertThat(safe.computedAt()).isEqualTo(NOW);
    }

    @Test
    @DisplayName("SRS-FUN-07: the simulation seed is derived from the campaign, so results are reproducible")
    void reproducible() {
        RegionRisk risk = new RegionRisk(1_800, 0, 600);
        Assessment first = Assessment.compute(CAMPAIGN, INPUT, risk, ScoringModel.defaults(), SETTINGS, NOW,
                LocalDate.of(2027, 3, 1));
        Assessment second = Assessment.compute(CAMPAIGN, INPUT, risk, ScoringModel.defaults(), SETTINGS,
                NOW.plusSeconds(60), LocalDate.of(2027, 3, 1));

        assertThat(second.simulation()).isEqualTo(first.simulation());
        assertThat(Assessment.seed(CAMPAIGN)).isEqualTo(Assessment.seed(UUID.fromString(CAMPAIGN.toString())));
    }

    @Test
    @DisplayName("Invalid scoring input and region risk values are rejected")
    void validation() {
        assertThatThrownBy(() -> new ScoringInput(LocalDate.of(2018, 1, 1), -1, "01", "UA-73", 0, 10_000))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new ScoringInput(LocalDate.of(2018, 1, 1), 0, "farm", "UA-73", 0, 10_000))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new ScoringInput(LocalDate.of(2018, 1, 1), 0, "01", "Kyiv", 0, 10_000))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new ScoringInput(LocalDate.of(2018, 1, 1), 0, "01", "UA-73", 0, 9_999))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new ScoringInput(LocalDate.of(2018, 1, 1), 0, "01", "UA-73", 10_001, 10_000))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new RegionRisk(10_001, 0, 0)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new RegionRisk(0, -1, 0)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new RegionRisk(0, 0, -1)).isInstanceOf(IllegalArgumentException.class);
        assertThat(ScoringModel.defaults().weights()).containsExactly(
                java.util.Map.entry("history", 1_500), java.util.Map.entry("size", 1_500),
                java.util.Map.entry("industry", 1_500), java.util.Map.entry("weather", 2_000),
                java.util.Map.entry("war", 3_500));
    }
}
