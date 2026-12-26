package chnu.edu.scoring.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class ReturnSimulationTest {

    private static ReturnSimulation.Parameters params(int volatility, int defaultBp) {
        return new ReturnSimulation.Parameters(1_500, 20_000, volatility, volatility, defaultBp, 3_000);
    }

    @Test
    @DisplayName("SRS-FUN-07: the same seed gives the same expected return, loss probability and VaR 95 %")
    void reproducibleWithFixedSeed() {
        ReturnSimulation.Result first = ReturnSimulation.simulate(params(2_000, 500), 10_000, 42);
        ReturnSimulation.Result second = ReturnSimulation.simulate(params(2_000, 500), 10_000, 42);

        assertThat(first).isEqualTo(second);
        assertThat(first.scenarios()).isEqualTo(10_000);
        assertThat(first.lossProbabilityBp()).isBetween(1, 10_000);
        assertThat(first.valueAtRisk95Bp()).isPositive();
    }

    @Test
    @DisplayName("SRS-FUN-07: without volatility and default the return equals the contract target")
    void deterministicCase() {
        ReturnSimulation.Result result = ReturnSimulation.simulate(params(0, 0), 1_000, 1);

        assertThat(result.expectedReturnBp()).isEqualTo(1_500);
        assertThat(result.lossProbabilityBp()).isZero();
        assertThat(result.valueAtRisk95Bp()).isZero();
    }

    @Test
    @DisplayName("SRS-FUN-07: certain default loses 1 − recovery; return is capped by the contract multiple")
    void defaultAndCap() {
        ReturnSimulation.Result defaulted = ReturnSimulation.simulate(params(2_000, 10_000), 1_000, 7);
        assertThat(defaulted.expectedReturnBp()).isEqualTo(-7_000);
        assertThat(defaulted.lossProbabilityBp()).isEqualTo(10_000);
        assertThat(defaulted.valueAtRisk95Bp()).isEqualTo(7_000);

        ReturnSimulation.Result capped = ReturnSimulation.simulate(
                new ReturnSimulation.Parameters(9_000, 11_000, 0, 0, 0, 0), 100, 1);
        assertThat(capped.expectedReturnBp()).isEqualTo(1_000);
    }

    @Test
    @DisplayName("SRS-FUN-07: higher volatility and default probability increase loss probability and VaR")
    void riskIncreasesLoss() {
        ReturnSimulation.Result calm = ReturnSimulation.simulate(params(500, 100), 10_000, 3);
        ReturnSimulation.Result risky = ReturnSimulation.simulate(params(3_000, 1_500), 10_000, 3);

        assertThat(risky.lossProbabilityBp()).isGreaterThan(calm.lossProbabilityBp());
        assertThat(risky.valueAtRisk95Bp()).isGreaterThan(calm.valueAtRisk95Bp());
        assertThat(risky.expectedReturnBp()).isLessThan(calm.expectedReturnBp());
    }

    @Test
    void rejectsInvalidParameters() {
        assertThatThrownBy(() -> new ReturnSimulation.Parameters(0, 9_999, 0, 0, 0, 0))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new ReturnSimulation.Parameters(0, 10_000, 0, 0, 10_001, 0))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> ReturnSimulation.simulate(params(0, 0), 0, 1))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
