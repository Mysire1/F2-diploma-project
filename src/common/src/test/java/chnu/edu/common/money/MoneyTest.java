package chnu.edu.common.money;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class MoneyTest {

    @Test
    void addsAndSubtractsInMinorUnits() {
        Money a = Money.ofMinor(250_000);
        Money b = Money.ofMinor(20_000);

        assertThat(a.plus(b)).isEqualTo(Money.ofMinor(270_000));
        assertThat(a.minus(b)).isEqualTo(Money.ofMinor(230_000));
        assertThat(b.minus(a).isNegative()).isTrue();
    }

    @Test
    void multipliesPriceByQuantity() {
        assertThat(Money.ofMinor(52_000).times(10)).isEqualTo(Money.ofMinor(520_000));
    }

    @Test
    @DisplayName("SRS-NFR-DATA-01: overflow raises an exception instead of wrapping")
    void overflowIsDetected() {
        Money max = Money.ofMinor(Long.MAX_VALUE);

        assertThatThrownBy(() -> max.plus(Money.ofMinor(1))).isInstanceOf(ArithmeticException.class);
        assertThatThrownBy(() -> Money.ofMinor(Long.MIN_VALUE).minus(Money.ofMinor(1)))
                .isInstanceOf(ArithmeticException.class);
        assertThatThrownBy(() -> max.times(2)).isInstanceOf(ArithmeticException.class);
        assertThatThrownBy(() -> Money.ofMinor(Long.MIN_VALUE).negate()).isInstanceOf(ArithmeticException.class);
    }

    @Test
    void debitAndCreditOfSameAmountSumToZero() {
        Money debit = Money.ofMinor(250_000);
        Money credit = debit.negate();

        assertThat(debit.plus(credit)).isEqualTo(Money.ofMinor(0));
        assertThat(debit.plus(credit).isZero()).isTrue();
    }

    @Test
    void comparesAmounts() {
        Money small = Money.ofMinor(100);
        Money large = Money.ofMinor(200);

        assertThat(small).isLessThan(large);
        assertThat(large.isGreaterThanOrEqualTo(small)).isTrue();
        assertThat(small.isGreaterThanOrEqualTo(large)).isFalse();
        assertThat(large.isPositive()).isTrue();
        assertThat(Money.ofMinor(0).isPositive()).isFalse();
    }
}
