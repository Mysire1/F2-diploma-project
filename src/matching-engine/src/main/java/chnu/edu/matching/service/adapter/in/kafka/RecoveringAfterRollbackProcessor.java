package chnu.edu.matching.service.adapter.in.kafka;

import chnu.edu.matching.service.application.CommandProcessor;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import org.apache.kafka.clients.consumer.Consumer;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.OffsetAndMetadata;
import org.apache.kafka.common.TopicPartition;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.listener.AfterRollbackProcessor;
import org.springframework.kafka.listener.ContainerProperties;
import org.springframework.kafka.listener.MessageListenerContainer;
import org.springframework.stereotype.Component;

/**
 * Після відкату транзакції Kafka книги в пам'яті випереджають зафіксовану позицію журналу. Обробник
 * відновлює кожен задіяний розділ зі знімка й дочитує журнал до зафіксованої позиції, після чого
 * невідправлені події публікуються повторно в новій транзакції.
 */
@Component
public class RecoveringAfterRollbackProcessor implements AfterRollbackProcessor<Object, Object> {

    private static final Logger log = LoggerFactory.getLogger(RecoveringAfterRollbackProcessor.class);

    private final CommandProcessor processor;

    public RecoveringAfterRollbackProcessor(CommandProcessor processor) {
        this.processor = processor;
    }

    @Override
    public void process(List<ConsumerRecord<Object, Object>> records, Consumer<Object, Object> consumer,
                        MessageListenerContainer container, Exception exception, boolean recoverable,
                        ContainerProperties.EOSMode eosMode) {
        Set<TopicPartition> partitions = records.stream()
                .map(record -> new TopicPartition(record.topic(), record.partition()))
                .collect(Collectors.toSet());
        Map<TopicPartition, OffsetAndMetadata> committed = consumer.committed(partitions);
        for (TopicPartition partition : partitions) {
            OffsetAndMetadata position = committed.get(partition);
            long from = processor.recover(partition.partition(), position == null ? 0 : position.offset());
            log.warn("Transaction rolled back on partition {}: state recovered, replay from offset {}",
                    partition.partition(), from);
            consumer.seek(partition, from);
        }
    }
}
