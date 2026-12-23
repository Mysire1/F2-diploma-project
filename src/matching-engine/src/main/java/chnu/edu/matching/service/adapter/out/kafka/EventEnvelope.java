package chnu.edu.matching.service.adapter.out.kafka;

import chnu.edu.common.event.DomainEvent;
import chnu.edu.common.event.EventMetadata;
import chnu.edu.matching.event.EngineEvent;
import java.time.Instant;
import java.util.UUID;

public record EventEnvelope(
        UUID eventId,
        Instant occurredAt,
        int schemaVersion,
        String eventType,
        UUID instrumentId,
        EngineEvent payload) implements DomainEvent {

    public static final int SCHEMA_VERSION = 1;

    public static EventEnvelope of(EventMetadata metadata, EngineEvent event) {
        return new EventEnvelope(metadata.eventId(), metadata.occurredAt(), metadata.schemaVersion(),
                event.getClass().getSimpleName(), event.instrumentId(), event);
    }
}
