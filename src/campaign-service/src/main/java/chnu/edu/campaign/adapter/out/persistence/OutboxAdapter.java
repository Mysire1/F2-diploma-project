package chnu.edu.campaign.adapter.out.persistence;

import chnu.edu.campaign.application.port.EventPublisher;
import chnu.edu.common.id.UuidV7Generator;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.sql.Timestamp;
import java.time.Clock;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** Запис події в {@code campaign_outbox} у транзакції бізнес-операції (Transactional Outbox). */
@Component
class OutboxAdapter implements EventPublisher {

    private final JdbcClient jdbc;
    private final ObjectMapper objectMapper;
    private final UuidV7Generator ids;
    private final Clock clock;

    OutboxAdapter(JdbcClient jdbc, ObjectMapper objectMapper, UuidV7Generator ids, Clock clock) {
        this.jdbc = jdbc;
        this.objectMapper = objectMapper;
        this.ids = ids;
        this.clock = clock;
    }

    @Override
    public void publish(String aggregateType, UUID aggregateId, String eventType, Map<String, Object> payload) {
        String json;
        try {
            json = objectMapper.writeValueAsString(payload);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Cannot serialize event " + eventType, e);
        }
        jdbc.sql("""
                INSERT INTO campaign_outbox (id, aggregate_type, aggregate_id, event_type, payload, created_at)
                VALUES (?, ?, ?, ?, CAST(? AS jsonb), ?)
                """)
                .params(ids.next(), aggregateType, aggregateId, eventType, json, Timestamp.from(clock.instant()))
                .update();
    }
}
