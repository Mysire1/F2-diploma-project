package chnu.edu.matching.service.adapter.out.journal;

import chnu.edu.matching.command.EngineCommand;
import chnu.edu.matching.service.adapter.kafka.CommandMessage;
import chnu.edu.matching.service.application.order.DependencyUnavailableException;
import chnu.edu.matching.service.application.port.CommandJournal;
import chnu.edu.matching.service.config.MatchingProperties;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.annotation.PreDestroy;
import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.apache.kafka.clients.producer.KafkaProducer;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.serialization.StringSerializer;
import org.springframework.boot.autoconfigure.kafka.KafkaProperties;
import org.springframework.stereotype.Component;

/**
 * Запис команд API в журнал {@code orders.commands} окремим нетранзакційним продюсером з
 * {@code acks = all}; запис, не підтверджений за 2 с, вважається невдалим (EF-02B).
 */
@Component
public class KafkaCommandJournal implements CommandJournal {

    private static final Duration ACK_TIMEOUT = Duration.ofSeconds(2);

    private final KafkaProducer<String, String> producer;
    private final ObjectMapper objectMapper;
    private final String topic;

    public KafkaCommandJournal(KafkaProperties kafka, ObjectMapper objectMapper, MatchingProperties properties) {
        Map<String, Object> config = new HashMap<>();
        config.put(ProducerConfig.BOOTSTRAP_SERVERS_CONFIG, kafka.getBootstrapServers());
        config.put(ProducerConfig.ACKS_CONFIG, "all");
        config.put(ProducerConfig.ENABLE_IDEMPOTENCE_CONFIG, true);
        config.put(ProducerConfig.LINGER_MS_CONFIG, 0);
        config.put(ProducerConfig.REQUEST_TIMEOUT_MS_CONFIG, (int) ACK_TIMEOUT.toMillis());
        config.put(ProducerConfig.DELIVERY_TIMEOUT_MS_CONFIG, (int) ACK_TIMEOUT.toMillis());
        config.put(ProducerConfig.MAX_BLOCK_MS_CONFIG, ACK_TIMEOUT.toMillis());
        this.producer = new KafkaProducer<>(config, new StringSerializer(), new StringSerializer());
        this.objectMapper = objectMapper;
        this.topic = properties.topics().commands();
    }

    @Override
    public void append(UUID instrumentId, EngineCommand command) {
        String value;
        try {
            value = objectMapper.writeValueAsString(CommandMessage.of(command));
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Cannot serialize command", e);
        }
        try {
            producer.send(new ProducerRecord<>(topic, instrumentId.toString(), value))
                    .get(ACK_TIMEOUT.toMillis(), TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new DependencyUnavailableException("Interrupted while writing to the journal", false, e);
        } catch (ExecutionException | TimeoutException | RuntimeException e) {
            throw new DependencyUnavailableException("Command journal did not acknowledge the write", false, e);
        }
    }

    @PreDestroy
    void close() {
        producer.close(Duration.ofSeconds(5));
    }
}
