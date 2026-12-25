package chnu.edu.ledger.adapter.out.persistence;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;
import java.time.Clock;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import chnu.edu.observability.OutboxTracing;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

@Component
class OutboxRelay {

    private static final Logger log = LoggerFactory.getLogger(OutboxRelay.class);
    private static final int BATCH = 100;

    private final Repositories.Outbox outbox;
    private final KafkaTemplate<String, String> kafka;
    private final ObjectMapper objectMapper;
    private final TransactionTemplate transactions;
    private final Clock clock;
    private final String topic;
    private final ObjectProvider<OutboxTracing> tracing;

    OutboxRelay(Repositories.Outbox outbox, KafkaTemplate<String, String> kafka, ObjectMapper objectMapper,
                TransactionTemplate transactions, Clock clock, @Value("${ledger.topics.events}") String topic,
                ObjectProvider<OutboxTracing> tracing) {
        this.tracing = tracing;
        this.outbox = outbox;
        this.kafka = kafka;
        this.objectMapper = objectMapper;
        this.transactions = transactions;
        this.clock = clock;
        this.topic = topic;
    }

    @Scheduled(fixedDelayString = "${ledger.outbox.poll-interval:200ms}")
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
        List<OutboxEntity> pending = outbox.lockUnpublished(BATCH);
        for (OutboxEntity event : pending) {
            sendTraced(event);
            event.publishedAt = clock.instant();
        }
        return pending.size();
    }

    private void sendTraced(OutboxEntity event) {
        OutboxTracing outboxTracing = tracing.getIfAvailable();
        if (outboxTracing == null) {
            send(event);
            return;
        }
        outboxTracing.inSpan(event.traceparent, "outbox " + event.eventType, () -> {
            send(event);
            return null;
        });
    }

    private void send(OutboxEntity event) {
        Map<String, Object> envelope = new LinkedHashMap<>();
        envelope.put("eventId", event.id);
        envelope.put("occurredAt", event.createdAt);
        envelope.put("schemaVersion", 1);
        envelope.put("eventType", event.eventType);
        envelope.put("aggregateType", event.aggregateType);
        envelope.put("aggregateId", event.aggregateId);
        try {
            envelope.put("payload", objectMapper.readTree(event.payload));
            kafka.send(topic, event.aggregateId.toString(), objectMapper.writeValueAsString(envelope))
                    .get(2, TimeUnit.SECONDS);
        } catch (JacksonException e) {
            throw new IllegalStateException("Corrupted outbox payload " + event.id, e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        } catch (ExecutionException | TimeoutException e) {
            throw new IllegalStateException("Kafka did not acknowledge outbox event " + event.id, e);
        }
    }
}
