package chnu.edu.common.event;

import java.time.Instant;
import java.util.UUID;

public interface DomainEvent {

    UUID eventId();

    Instant occurredAt();

    int schemaVersion();

    default String eventType() {
        return getClass().getSimpleName();
    }
}
