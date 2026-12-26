package chnu.edu.ledger.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class TranchePolicyTest {

    @Test
    @DisplayName("SRS-FUN-12: each tranche is its cumulative share of the raised amount minus what was released")
    void amounts() {
        assertThat(TranchePolicy.amount(1_000_001, 0, 3_000)).isEqualTo(300_000);
        assertThat(TranchePolicy.amount(700_001, 300_000, 10_000)).isEqualTo(700_001);
        assertThat(TranchePolicy.amount(700_001, 300_000, 3_000)).isZero();
        assertThatThrownBy(() -> TranchePolicy.amount(1, 0, 0)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> TranchePolicy.amount(1, 0, 10_001)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> TranchePolicy.amount(-1, 0, 5_000)).isInstanceOf(IllegalArgumentException.class);
    }
}
