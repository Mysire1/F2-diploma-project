package chnu.edu.common.id;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Random;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class UuidV7GeneratorTest {

    private static final Instant T0 = Instant.parse("2027-01-01T00:00:00Z");

    @Test
    void producesVersion7Rfc9562Variant() {
        UUID id = new UuidV7Generator().next();

        assertThat(id.version()).isEqualTo(7);
        assertThat(id.variant()).isEqualTo(2);
    }

    @Test
    void encodesClockTimestamp() {
        UuidV7Generator generator = new UuidV7Generator(Clock.fixed(T0, ZoneOffset.UTC), new Random(1));

        assertThat(UuidV7Generator.timestampMillis(generator.next())).isEqualTo(T0.toEpochMilli());
    }

    @Test
    void isStrictlyMonotonicWithinOneMillisecond() {
        UuidV7Generator generator = new UuidV7Generator(Clock.fixed(T0, ZoneOffset.UTC), new Random(7));

        List<UUID> ids = new ArrayList<>();
        for (int i = 0; i < 10_000; i++) {
            ids.add(generator.next());
        }

        for (int i = 1; i < ids.size(); i++) {
            assertThat(ids.get(i)).isGreaterThan(ids.get(i - 1));
        }
        assertThat(new HashSet<>(ids)).hasSize(ids.size());
    }

    @Test
    void staysMonotonicWhenClockMovesBackwards() {
        MutableClock clock = new MutableClock(T0);
        UuidV7Generator generator = new UuidV7Generator(clock, new Random(3));

        UUID first = generator.next();
        clock.set(T0.minusSeconds(5));
        UUID second = generator.next();

        assertThat(second).isGreaterThan(first);
    }

    @Test
    void ordersByTimeAcrossMilliseconds() {
        MutableClock clock = new MutableClock(T0);
        UuidV7Generator generator = new UuidV7Generator(clock, new Random(5));

        UUID earlier = generator.next();
        clock.set(T0.plusMillis(1));
        UUID later = generator.next();

        assertThat(later).isGreaterThan(earlier);
        assertThat(UuidV7Generator.timestampMillis(later)).isEqualTo(T0.toEpochMilli() + 1);
    }

    @Test
    void rejectsNonV7WhenExtractingTimestamp() {
        UUID v4 = UUID.randomUUID();

        assertThatThrownBy(() -> UuidV7Generator.timestampMillis(v4)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void rejectsTimestampsOutsideUuidV7Range() {
        Clock beforeEpoch = Clock.fixed(Instant.EPOCH.minusMillis(1), ZoneOffset.UTC);
        UuidV7Generator generator = new UuidV7Generator(beforeEpoch, new Random(9));

        assertThatThrownBy(generator::next).isInstanceOf(IllegalStateException.class);
    }

    private static final class MutableClock extends Clock {
        private Instant now;

        MutableClock(Instant now) {
            this.now = now;
        }

        void set(Instant now) {
            this.now = now;
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    }
}
