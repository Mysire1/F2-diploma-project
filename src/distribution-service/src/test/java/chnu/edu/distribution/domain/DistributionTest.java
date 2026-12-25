package chnu.edu.distribution.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class DistributionTest {

    private static Distribution prepared() {
        return new Distribution(new UUID(1, 1), new UUID(2, 2), 10_000, 0, LocalDate.of(2027, 6, 30),
                DistributionStatus.PREPARED, new UUID(3, 3), "distribution-key-1", Instant.EPOCH);
    }

    @Test
    @DisplayName("SRS-FUN-17, 2.6.6 step 8: the register is fixed at the end of the record date; COMPLETED needs the full sum")
    void lifecycle() {
        Distribution distribution = prepared();

        assertThat(distribution.registerAsOf()).isEqualTo(Instant.parse("2027-07-01T00:00:00Z"));
        Distribution paying = distribution.paying(30);
        assertThat(paying.status()).isEqualTo(DistributionStatus.PAYING);
        assertThat(paying.totalShares()).isEqualTo(30);
        assertThatThrownBy(() -> paying.completed(9_999)).isInstanceOf(IllegalStateException.class);
        assertThat(paying.completed(10_000).status()).isEqualTo(DistributionStatus.COMPLETED);
        assertThat(distribution.failed().status()).isEqualTo(DistributionStatus.FAILED);
        assertThatThrownBy(() -> paying.paying(1)).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> new Distribution(new UUID(1, 1), new UUID(2, 2), -1, 0, LocalDate.of(2027, 6, 30),
                DistributionStatus.PREPARED, new UUID(3, 3), "k", Instant.EPOCH))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
