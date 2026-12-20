package chnu.edu.common.id;

import java.security.SecureRandom;
import java.time.Clock;
import java.util.Objects;
import java.util.UUID;
import java.util.random.RandomGenerator;

/**
 * Генератор ідентифікаторів UUID версії 7 (RFC 9562, розділ 5.7).
 *
 * <p>Структура: 48 біт — Unix-час у мілісекундах, 4 біти — версія {@code 0111},
 * 12 біт {@code rand_a} — лічильник у межах однієї мілісекунди (метод 1 з RFC 9562, розділ 6.2),
 * 2 біти — варіант {@code 10}, 62 біти {@code rand_b} — випадкові.
 *
 * <p>Ідентифікатори, згенеровані одним екземпляром, строго зростають: у межах мілісекунди зростає
 * лічильник, а за його переповнення або відставання годинника використовується наступна мілісекунда.
 */
public final class UuidV7Generator {

    private static final int COUNTER_BITS = 12;
    private static final int COUNTER_MAX = (1 << COUNTER_BITS) - 1;
    private static final int COUNTER_SEED_BOUND = 1 << (COUNTER_BITS - 1);
    private static final long TIMESTAMP_MAX = (1L << 48) - 1;

    private final Clock clock;
    private final RandomGenerator random;

    private long lastTimestamp = -1;
    private int counter;

    public UuidV7Generator(Clock clock, RandomGenerator random) {
        this.clock = Objects.requireNonNull(clock, "clock");
        this.random = Objects.requireNonNull(random, "random");
    }

    public UuidV7Generator(Clock clock) {
        this(clock, new SecureRandom());
    }

    public UuidV7Generator() {
        this(Clock.systemUTC());
    }

    public synchronized UUID next() {
        long now = clock.millis();
        if (now > lastTimestamp) {
            lastTimestamp = now;
            counter = random.nextInt(COUNTER_SEED_BOUND);
        } else if (counter < COUNTER_MAX) {
            counter++;
        } else {
            lastTimestamp++;
            counter = random.nextInt(COUNTER_SEED_BOUND);
        }
        if (lastTimestamp > TIMESTAMP_MAX || lastTimestamp < 0) {
            throw new IllegalStateException("Timestamp out of UUIDv7 range: " + lastTimestamp);
        }

        long msb = (lastTimestamp << 16) | (0x7L << 12) | counter;
        long lsb = (random.nextLong() & 0x3FFF_FFFF_FFFF_FFFFL) | 0x8000_0000_0000_0000L;
        return new UUID(msb, lsb);
    }

    /** Повертає Unix-час у мілісекундах, закодований в UUIDv7. */
    public static long timestampMillis(UUID uuid) {
        if (uuid.version() != 7) {
            throw new IllegalArgumentException("Not a UUIDv7: " + uuid);
        }
        return uuid.getMostSignificantBits() >>> 16;
    }
}
