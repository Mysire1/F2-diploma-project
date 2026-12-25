package chnu.edu.ledger.adapter.out.persistence;

import chnu.edu.common.id.UuidV7Generator;
import chnu.edu.observability.OutboxTracing;
import chnu.edu.ledger.application.port.EventPublisher;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;
import java.time.Clock;
import java.util.Map;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

@Component
class OutboxAdapter implements EventPublisher {

    private final Repositories.Outbox outbox;
    private final ObjectMapper objectMapper;
    private final UuidV7Generator ids;
    private final Clock clock;
    private final ObjectProvider<OutboxTracing> tracing;

    OutboxAdapter(Repositories.Outbox outbox, ObjectMapper objectMapper, UuidV7Generator ids, Clock clock,
                  ObjectProvider<OutboxTracing> tracing) {
        this.tracing = tracing;
        this.outbox = outbox;
        this.objectMapper = objectMapper;
        this.ids = ids;
        this.clock = clock;
    }

    @Override
    public void publish(String aggregateType, UUID aggregateId, String eventType, Map<String, Object> payload) {
        OutboxEntity row = new OutboxEntity();
        row.id = ids.next();
        row.aggregateType = aggregateType;
        row.aggregateId = aggregateId;
        row.eventType = eventType;
        try {
            row.payload = objectMapper.writeValueAsString(payload);
        } catch (JacksonException e) {
            throw new IllegalStateException("Cannot serialize event " + eventType, e);
        }
        OutboxTracing outboxTracing = tracing.getIfAvailable();
        row.traceparent = outboxTracing == null ? null : outboxTracing.currentTraceparent();
        row.createdAt = clock.instant();
        outbox.save(row);
    }
}
