package chnu.edu.scoring.adapter.out.riskdata;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import chnu.edu.scoring.application.RiskDataUnavailableException;
import chnu.edu.scoring.application.port.HazardRiskSource;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Duration;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;

class TimeLimitedRiskSourcesTest {

    private static final FixtureRiskData FIXTURES =
            new FixtureRiskData(new ClassPathResource("risk-data/regions.json"), new ObjectMapper());

    @Test
    @DisplayName("Risk data adapters read the local fixtures")
    void readsFixtures() {
        try (TimeLimitedRiskSources sources = new TimeLimitedRiskSources(FIXTURES, Duration.ofSeconds(2),
                Duration.ZERO)) {
            assertThat(sources.adverseWeatherProbabilityBp("UA-73")).isEqualTo(1_800);
            assertThat(sources.hazard("UA-65")).isEqualTo(new HazardRiskSource.Hazard(3_000, 10));
            assertThatThrownBy(() -> sources.hazard("UA-99")).isInstanceOf(RiskDataUnavailableException.class);
        }
    }

    @Test
    @DisplayName("SRS-NFR-REL-06: a source slower than the timeout is abandoned after the timeout")
    void timeout() {
        try (TimeLimitedRiskSources sources = new TimeLimitedRiskSources(FIXTURES, Duration.ofMillis(200),
                Duration.ofSeconds(5))) {
            long started = System.nanoTime();
            assertThatThrownBy(() -> sources.adverseWeatherProbabilityBp("UA-73"))
                    .isInstanceOf(RiskDataUnavailableException.class).hasMessageContaining("timed out");
            assertThat(Duration.ofNanos(System.nanoTime() - started)).isLessThan(Duration.ofSeconds(2));
        }
    }
}
