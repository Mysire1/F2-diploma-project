package chnu.edu.ledger.adapter.out.persistence;

import chnu.edu.common.id.UuidV7Generator;
import chnu.edu.ledger.application.port.EventPublisher;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Clock;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Component;

/** Записує подію в {@code ledger_outbox} у транзакції бізнес-операції (2.3, {@code OutboxAdapter}). */
@Component
class OutboxAdapter implements EventPublisher {

    private final Repositories.Outbox outbox;
    private final ObjectMapper objectMapper;
    private final UuidV7Generator ids;
    private final Clock clock;

    OutboxAdapter(Repositories.Outbox outbox, ObjectMapper objectMapper, UuidV7Generator ids, Clock clock) {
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
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Cannot serialize event " + eventType, e);
        }
        row.createdAt = clock.instant();
        outbox.save(row);
    }
}
