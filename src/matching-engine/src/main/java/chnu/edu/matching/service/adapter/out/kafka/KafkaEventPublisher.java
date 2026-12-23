package chnu.edu.matching.service.adapter.out.kafka;

import chnu.edu.common.event.EventMetadata;
import chnu.edu.common.id.UuidV7Generator;
import chnu.edu.matching.event.EngineEvent;
import chnu.edu.matching.service.application.port.EventPublisher;
import chnu.edu.matching.service.config.MatchingProperties;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Clock;
import java.util.List;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Component;

/**
 * Публікує події рушія в топік {@code matching.events} (ключ — {@code instrumentId}). Відправлення
 * виконується в транзакції Kafka контейнера споживача, тому події й offset команди фіксуються атомарно
 * (ADR-002).
 */
@Component
public class KafkaEventPublisher implements EventPublisher {

    private final KafkaTemplate<String, String> kafka;
    private final ObjectMapper objectMapper;
    private final UuidV7Generator ids;
    private final Clock clock;
    private final String topic;

    public KafkaEventPublisher(KafkaTemplate<String, String> kafka, ObjectMapper objectMapper, UuidV7Generator ids,
                               Clock clock, MatchingProperties properties) {
        this.kafka = kafka;
        this.objectMapper = objectMapper;
        this.ids = ids;
        this.clock = clock;
        this.topic = properties.topics().events();
    }

    @Override
    public void publish(List<EngineEvent> events) {
        for (EngineEvent event : events) {
            EventEnvelope envelope = EventEnvelope.of(EventMetadata.create(ids, clock, EventEnvelope.SCHEMA_VERSION), event);
            kafka.send(topic, event.instrumentId().toString(), toJson(envelope));
        }
    }

    private String toJson(EventEnvelope envelope) {
        try {
            return objectMapper.writeValueAsString(envelope);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Cannot serialize event " + envelope.eventType(), e);
        }
    }
}
