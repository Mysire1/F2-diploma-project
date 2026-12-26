package chnu.edu.distribution.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigInteger;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.ForAll;
import net.jqwik.api.Label;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import net.jqwik.api.constraints.LongRange;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class LargestRemainderDistributionTest {

    private static final UUID DISTRIBUTION = new UUID(5, 5);

    private static UUID holder(long n) {
        return new UUID(1, n);
    }

    @Test
    @DisplayName("SRS-FUN-18: 100,00 грн among three equal holders gives 33,34 + 33,33 + 33,33")
    void equalSharesTieBreakByHolderId() {
        List<Payout> payouts = LargestRemainderDistribution.distribute(DISTRIBUTION, 10_000,
                List.of(new Holder(holder(3), 1), new Holder(holder(1), 1), new Holder(holder(2), 1)));

        assertThat(payouts).extracting(Payout::amountMinor).containsExactly(3_333L, 3_334L, 3_333L);
        assertThat(payouts.get(1).holderId()).isEqualTo(holder(1));
        assertThat(payouts).extracting(Payout::remainderNumerator).containsOnly(1L);
        assertThat(payouts.getFirst().idempotencyKey()).isEqualTo(DISTRIBUTION + ":" + holder(3));
    }

    @Test
    @DisplayName("SRS-FUN-18: the extra cent goes to the largest remainder")
    void largestRemainderWins() {
        List<Payout> payouts = LargestRemainderDistribution.distribute(DISTRIBUTION, 100,
                List.of(new Holder(holder(1), 1), new Holder(holder(2), 2), new Holder(holder(3), 4)));

        assertThat(payouts).extracting(Payout::amountMinor).containsExactly(14L, 29L, 57L);
        assertThat(payouts).extracting(Payout::remainderNumerator).containsExactly(2L, 4L, 1L);
    }

    @Test
    @DisplayName("SRS-FUN-18: zero amount pays nothing; huge amounts do not overflow")
    void zeroAndOverflow() {
        assertThat(LargestRemainderDistribution.distribute(DISTRIBUTION, 0, List.of(new Holder(holder(1), 5))))
                .extracting(Payout::amountMinor).containsExactly(0L);

        long amount = 1_000_000_000_000L;
        List<Payout> payouts = LargestRemainderDistribution.distribute(DISTRIBUTION, amount,
                List.of(new Holder(holder(1), 10_000_000L), new Holder(holder(2), 9_999_999L)));
        assertThat(payouts.stream().mapToLong(Payout::amountMinor).sum()).isEqualTo(amount);
    }

    @Test
    @DisplayName("2.6.6, step 2: negative amount, empty register, duplicates and non-positive shares are rejected")
    void invalidInput() {
        List<Holder> one = List.of(new Holder(holder(1), 1));
        assertThatThrownBy(() -> LargestRemainderDistribution.distribute(DISTRIBUTION, -1, one))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> LargestRemainderDistribution.distribute(DISTRIBUTION, 1, List.of()))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> LargestRemainderDistribution.distribute(DISTRIBUTION, 1,
                List.of(new Holder(holder(1), 1), new Holder(holder(1), 2))))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new Holder(holder(1), 0)).isInstanceOf(IllegalArgumentException.class);
    }

    @Provide
    Arbitrary<List<Holder>> registers() {
        return Arbitraries.longs().between(1, 10_000_000L).list().ofMinSize(1).ofMaxSize(300).map(shares -> {
            List<Holder> holders = new ArrayList<>();
            for (int i = 0; i < shares.size(); i++) {
                holders.add(new Holder(holder(i), shares.get(i)));
            }
            return holders;
        });
    }

    @Property(tries = 500)
    @Label("SRS-FUN-18: Σ payouts = amount; each payout differs from the exact share by less than 1 kopiyka")
    void sumIsExactAndSharesAreFair(@ForAll("registers") List<Holder> holders,
                                    @ForAll @LongRange(min = 0, max = 1_000_000_000_000L) long amount) {
        List<Payout> payouts = LargestRemainderDistribution.distribute(DISTRIBUTION, amount, holders);

        assertThat(payouts.stream().mapToLong(Payout::amountMinor).sum()).isEqualTo(amount);
        long total = holders.stream().mapToLong(Holder::shares).sum();
        for (int i = 0; i < holders.size(); i++) {
            BigInteger exactTimesTotal = BigInteger.valueOf(amount)
                    .multiply(BigInteger.valueOf(holders.get(i).shares()));
            BigInteger paidTimesTotal = BigInteger.valueOf(payouts.get(i).amountMinor())
                    .multiply(BigInteger.valueOf(total));
            assertThat(paidTimesTotal.subtract(exactTimesTotal).abs())
                    .isLessThan(BigInteger.valueOf(total));
        }
        assertThat(LargestRemainderDistribution.distribute(DISTRIBUTION, amount, holders)).isEqualTo(payouts);
    }
}
