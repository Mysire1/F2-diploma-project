package chnu.edu.distribution.adapter.out.persistence;

import chnu.edu.distribution.application.port.EventPublisher;
import chnu.edu.common.id.UuidV7Generator;
import chnu.edu.observability.OutboxTracing;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;
import java.sql.Timestamp;
import java.time.Clock;
import java.util.Map;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

@Component
class OutboxAdapter implements EventPublisher {

    private final JdbcClient jdbc;
    private final ObjectMapper objectMapper;
    private final UuidV7Generator ids;
    private final Clock clock;
    private final ObjectProvider<OutboxTracing> tracing;

    OutboxAdapter(JdbcClient jdbc, ObjectMapper objectMapper, UuidV7Generator ids, Clock clock,
                  ObjectProvider<OutboxTracing> tracing) {
        this.tracing = tracing;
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
        } catch (JacksonException e) {
            throw new IllegalStateException("Cannot serialize event " + eventType, e);
        }
        jdbc.sql("""
                INSERT INTO distribution_outbox (id, aggregate_type, aggregate_id, event_type, payload, traceparent, created_at)
                VALUES (?, ?, ?, ?, CAST(? AS jsonb), ?, ?)
                """)
                .params(ids.next(), aggregateType, aggregateId, eventType, json, traceparent(), Timestamp.from(clock.instant()))
                .update();
    }

    private String traceparent() {
        OutboxTracing outboxTracing = tracing.getIfAvailable();
        return outboxTracing == null ? null : outboxTracing.currentTraceparent();
    }
}
