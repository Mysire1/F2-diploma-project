package chnu.edu.matching.service.adapter.in.kafka;

import chnu.edu.matching.command.EngineCommand;
import chnu.edu.matching.service.adapter.kafka.CommandMessage;
import chnu.edu.matching.service.application.CommandProcessor;
import chnu.edu.matching.service.config.MatchingProperties;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.Collection;
import java.util.Map;
import java.util.UUID;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.common.TopicPartition;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.listener.ConsumerSeekAware;
import org.springframework.stereotype.Component;

/**
 * Вхідний адаптер журналу команд {@code orders.commands}. Один потік споживача обробляє всі розділи,
 * призначені екземпляру (Single Writer). Під час призначення розділу стан відновлюється зі знімка, а
 * споживач переводиться на offset після знімка. Повідомлення з некоректною схемою переносяться в DLQ (2.4.4).
 */
@Component
public class OrderCommandListener implements ConsumerSeekAware {

    private static final Logger log = LoggerFactory.getLogger(OrderCommandListener.class);

    private final CommandProcessor processor;
    private final ObjectMapper objectMapper;
    private final KafkaTemplate<String, String> kafka;
    private final MatchingProperties properties;

    public OrderCommandListener(CommandProcessor processor, ObjectMapper objectMapper,
                                KafkaTemplate<String, String> kafka, MatchingProperties properties) {
        this.processor = processor;
        this.objectMapper = objectMapper;
        this.kafka = kafka;
        this.properties = properties;
    }

    @KafkaListener(id = "matching-engine", idIsGroup = false, topics = "${matching.topics.commands}", concurrency = "1")
    public void onCommand(ConsumerRecord<String, String> record) {
        EngineCommand command;
        UUID instrumentId;
        try {
            instrumentId = UUID.fromString(record.key());
            command = objectMapper.readValue(record.value(), CommandMessage.class).toCommand();
        } catch (IllegalArgumentException | NullPointerException | JsonProcessingException e) {
            log.warn("Command at {}-{} moved to DLQ: {}", record.partition(), record.offset(), e.getClass().getSimpleName());
            kafka.send(properties.topics().commandsDlq(), record.key(), record.value());
            processor.skip(record.partition(), record.offset());
            return;
        }
        processor.process(record.partition(), record.offset(), instrumentId, command);
    }

    @Override
    public void onPartitionsAssigned(Map<TopicPartition, Long> assignments, ConsumerSeekCallback callback) {
        assignments.forEach((partition, position) -> {
            long from = processor.recover(partition.partition(), position);
            log.info("Partition {} recovered: replay from offset {} up to committed position {}",
                    partition.partition(), from, position);
            callback.seek(partition.topic(), partition.partition(), from);
        });
    }

    @Override
    public void onPartitionsRevoked(Collection<TopicPartition> partitions) {
        partitions.forEach(partition -> processor.release(partition.partition()));
    }
}
