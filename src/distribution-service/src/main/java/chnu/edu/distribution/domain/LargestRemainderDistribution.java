package chnu.edu.distribution.domain;

import java.math.BigInteger;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * Розподіл прибутку пропорційно часткам методом найбільшого залишку (алгоритм 2.6.6, SRS-FUN-18).
 *
 * <p>Кожна частка округлюється вниз, а залишок {@code R = D − Σ pay[i]} (завжди {@code 0 ≤ R < n})
 * розподіляється по одній копійці власникам з найбільшими залишками ділення; за рівності залишків —
 * у порядку зростання {@code holderId}. Тому сума виплат дорівнює сумі до розподілу, а повторне
 * обчислення після збою дає той самий результат. Добуток {@code D × s[i]} обчислюється без переповнення
 * (до {@code 10^12 × 10^7} і більше), через {@link BigInteger}; грошові суми лишаються {@code long}.
 */
public final class LargestRemainderDistribution {

    private LargestRemainderDistribution() {
    }

    public static List<Payout> distribute(UUID distributionId, long amountMinor, List<Holder> holders) {
        Objects.requireNonNull(distributionId, "distributionId");
        Objects.requireNonNull(holders, "holders");
        if (amountMinor < 0) {
            throw new IllegalArgumentException("Amount to distribute must not be negative");
        }
        if (holders.isEmpty()) {
            throw new IllegalArgumentException("Holder register is empty");
        }
        Set<UUID> unique = new HashSet<>();
        long totalShares = 0;
        for (Holder holder : holders) {
            if (!unique.add(holder.holderId())) {
                throw new IllegalArgumentException("Duplicate holder " + holder.holderId());
            }
            totalShares = Math.addExact(totalShares, holder.shares());
        }

        BigInteger amount = BigInteger.valueOf(amountMinor);
        BigInteger total = BigInteger.valueOf(totalShares);
        List<Share> shares = new ArrayList<>(holders.size());
        long allocated = 0;
        for (Holder holder : holders) {
            BigInteger[] division = amount.multiply(BigInteger.valueOf(holder.shares())).divideAndRemainder(total);
            long floor = division[0].longValueExact();
            shares.add(new Share(holder.holderId(), floor, division[1].longValueExact()));
            allocated = Math.addExact(allocated, floor);
        }

        long remainder = amountMinor - allocated;
        if (remainder < 0 || remainder >= holders.size()) {
            throw new IllegalStateException("Rounding remainder out of range: " + remainder);
        }
        List<Share> byRemainder = new ArrayList<>(shares);
        byRemainder.sort(Comparator.comparingLong(Share::remainder).reversed().thenComparing(Share::holderId));
        for (int t = 0; t < remainder; t++) {
            byRemainder.get(t).extra = 1;
        }

        List<Payout> payouts = new ArrayList<>(shares.size());
        long paid = 0;
        for (Share share : shares) {
            long pay = share.floor + share.extra;
            paid = Math.addExact(paid, pay);
            payouts.add(new Payout(share.holderId, pay, share.remainder, distributionId + ":" + share.holderId));
        }
        if (paid != amountMinor) {
            throw new IllegalStateException("Invariant violated: paid " + paid + " of " + amountMinor);
        }
        return payouts;
    }

    private static final class Share {
        private final UUID holderId;
        private final long floor;
        private final long remainder;
        private long extra;

        private Share(UUID holderId, long floor, long remainder) {
            this.holderId = holderId;
            this.floor = floor;
            this.remainder = remainder;
        }

        private UUID holderId() {
            return holderId;
        }

        private long remainder() {
            return remainder;
        }
    }
}
