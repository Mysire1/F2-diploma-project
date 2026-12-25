package chnu.edu.distribution.adapter.out.persistence;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;
import java.sql.Timestamp;
import java.time.Clock;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import chnu.edu.observability.OutboxTracing;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

@Component
class OutboxRelay {

    private static final Logger log = LoggerFactory.getLogger(OutboxRelay.class);
    private static final int BATCH = 100;

    private record Pending(UUID id, String aggregateType, UUID aggregateId, String eventType, String payload,
                           Timestamp createdAt, String traceparent) {
    }

    private final JdbcClient jdbc;
    private final KafkaTemplate<String, String> kafka;
    private final ObjectMapper objectMapper;
    private final TransactionTemplate transactions;
    private final Clock clock;
    private final String topic;
    private final ObjectProvider<OutboxTracing> tracing;

    OutboxRelay(JdbcClient jdbc, KafkaTemplate<String, String> kafka, ObjectMapper objectMapper,
                TransactionTemplate transactions, Clock clock, @Value("${distribution.topics.events}") String topic,
                ObjectProvider<OutboxTracing> tracing) {
        this.tracing = tracing;
        this.jdbc = jdbc;
        this.kafka = kafka;
        this.objectMapper = objectMapper;
        this.transactions = transactions;
        this.clock = clock;
        this.topic = topic;
    }

    @Scheduled(fixedDelayString = "${distribution.outbox.poll-interval:200ms}")
    void publishPending() {
        try {
            Integer published;
            do {
                published = transactions.execute(status -> publishBatch());
            } while (published != null && published == BATCH);
        } catch (RuntimeException e) {
            log.warn("Outbox publication failed, will retry: {}", e.getClass().getSimpleName());
        }
    }

    private int publishBatch() {
        List<Pending> pending = jdbc.sql("""
                SELECT id, aggregate_type, aggregate_id, event_type, payload::text AS payload, created_at, traceparent
                FROM distribution_outbox WHERE published_at IS NULL ORDER BY created_at LIMIT ? FOR UPDATE SKIP LOCKED
                """)
                .param(BATCH)
                .query((rs, n) -> new Pending(rs.getObject("id", UUID.class), rs.getString("aggregate_type"),
                        rs.getObject("aggregate_id", UUID.class), rs.getString("event_type"), rs.getString("payload"),
                        rs.getTimestamp("created_at"), rs.getString("traceparent")))
                .list();
        List<CompletableFuture<?>> acknowledgements = new ArrayList<>();
        for (Pending event : pending) {
            acknowledgements.add(sendTraced(event));
        }
        for (int i = 0; i < pending.size(); i++) {
            await(acknowledgements.get(i), pending.get(i).id());
        }
        if (!pending.isEmpty()) {
            jdbc.sql("UPDATE distribution_outbox SET published_at = ? WHERE id = ANY(?)")
                    .params(Timestamp.from(clock.instant()),
                            pending.stream().map(Pending::id).toArray(UUID[]::new))
                    .update();
        }
        return pending.size();
    }

    private CompletableFuture<?> sendTraced(Pending event) {
        OutboxTracing outboxTracing = tracing.getIfAvailable();
        if (outboxTracing == null) {
            return send(event);
        }
        return outboxTracing.inSpan(event.traceparent(), "outbox " + event.eventType(), () -> send(event));
    }

    private static void await(CompletableFuture<?> acknowledgement, UUID eventId) {
        try {
            acknowledgement.get(2, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        } catch (ExecutionException | TimeoutException e) {
            throw new IllegalStateException("Kafka did not acknowledge outbox event " + eventId, e);
        }
    }

    private CompletableFuture<?> send(Pending event) {
        try {
            Map<String, Object> envelope = new LinkedHashMap<>();
            envelope.put("eventId", event.id());
            envelope.put("occurredAt", event.createdAt().toInstant());
            envelope.put("schemaVersion", 1);
            envelope.put("eventType", event.eventType());
            envelope.put("aggregateType", event.aggregateType());
            envelope.put("aggregateId", event.aggregateId());
            envelope.put("payload", objectMapper.readTree(event.payload()));
            String key = objectMapper.readTree(event.payload()).path("campaignId").asText(event.aggregateId().toString());
            return kafka.send(topic, key, objectMapper.writeValueAsString(envelope));
        } catch (JacksonException e) {
            throw new IllegalStateException("Corrupted outbox payload " + event.id(), e);
        }
    }
}
