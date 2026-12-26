package chnu.edu.common.event;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import chnu.edu.common.id.UuidV7Generator;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Random;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class DomainEventTest {

    private static final Instant NOW = Instant.parse("2027-01-15T10:00:00Z");

    private record SampleHappened(EventMetadata metadata, UUID aggregateId) implements DomainEvent {
        @Override
        public UUID eventId() {
            return metadata.eventId();
        }

        @Override
        public Instant occurredAt() {
            return metadata.occurredAt();
        }

        @Override
        public int schemaVersion() {
            return metadata.schemaVersion();
        }
    }

    @Test
    void createsMetadataFromGeneratorAndClock() {
        Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);
        EventMetadata metadata = EventMetadata.create(new UuidV7Generator(clock, new Random(1)), clock, 1);

        assertThat(metadata.eventId().version()).isEqualTo(7);
        assertThat(metadata.occurredAt()).isEqualTo(NOW);
        assertThat(metadata.schemaVersion()).isEqualTo(1);
    }

    @Test
    void exposesMetadataAndDefaultEventType() {
        EventMetadata metadata = new EventMetadata(UUID.randomUUID(), NOW, 2);
        DomainEvent event = new SampleHappened(metadata, UUID.randomUUID());

        assertThat(event.eventId()).isEqualTo(metadata.eventId());
        assertThat(event.occurredAt()).isEqualTo(NOW);
        assertThat(event.schemaVersion()).isEqualTo(2);
        assertThat(event.eventType()).isEqualTo("SampleHappened");
    }

    @Test
    void rejectsInvalidMetadata() {
        UUID id = UUID.randomUUID();

        assertThatThrownBy(() -> new EventMetadata(null, NOW, 1)).isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new EventMetadata(id, null, 1)).isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new EventMetadata(id, NOW, 0)).isInstanceOf(IllegalArgumentException.class);
    }
}
