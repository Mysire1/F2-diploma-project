package chnu.edu.common.id;

import java.security.SecureRandom;
import java.time.Clock;
import java.util.Objects;
import java.util.UUID;
import java.util.random.RandomGenerator;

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

        return new UUID((lastTimestamp << 16) | (0x7L << 12) | counter,
                (random.nextLong() & 0x3FFF_FFFF_FFFF_FFFFL) | 0x8000_0000_0000_0000L);
    }

    public static long timestampMillis(UUID uuid) {
        if (uuid.version() != 7) {
            throw new IllegalArgumentException("Not a UUIDv7: " + uuid);
        }
        return uuid.getMostSignificantBits() >>> 16;
    }
}
