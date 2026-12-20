package chnu.edu.common.event;

import chnu.edu.common.id.UuidV7Generator;
import java.time.Clock;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Службові поля доменної події: ідентифікатор, час виникнення, версія схеми.
 * Використовується як компонент record-подій, щоб перевірка полів була в одному місці.
 */
public record EventMetadata(UUID eventId, Instant occurredAt, int schemaVersion) {

    public EventMetadata {
        Objects.requireNonNull(eventId, "eventId");
        Objects.requireNonNull(occurredAt, "occurredAt");
        if (schemaVersion < 1) {
            throw new IllegalArgumentException("schemaVersion must be >= 1, was " + schemaVersion);
        }
    }

    public static EventMetadata create(UuidV7Generator ids, Clock clock, int schemaVersion) {
        return new EventMetadata(ids.next(), clock.instant(), schemaVersion);
    }
}
