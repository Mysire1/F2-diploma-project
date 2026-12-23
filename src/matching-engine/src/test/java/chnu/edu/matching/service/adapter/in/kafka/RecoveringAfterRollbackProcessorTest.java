package chnu.edu.matching.service.adapter.in.kafka;

import static org.assertj.core.api.Assertions.assertThat;

import chnu.edu.matching.MatchingEngine;
import chnu.edu.matching.Side;
import chnu.edu.matching.command.PlaceOrder;
import chnu.edu.matching.event.EngineEvent;
import chnu.edu.matching.service.application.CommandProcessor;
import chnu.edu.matching.service.application.PartitionSnapshot;
import chnu.edu.matching.service.application.port.SnapshotStore;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.MockConsumer;
import org.apache.kafka.clients.consumer.OffsetAndMetadata;
import org.apache.kafka.clients.consumer.OffsetResetStrategy;
import org.apache.kafka.common.TopicPartition;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.kafka.listener.ContainerProperties;

class RecoveringAfterRollbackProcessorTest {

    private static final UUID INSTRUMENT = new UUID(1, 1);
    private static final Instant T0 = Instant.parse("2027-01-10T10:00:00Z");
    private static final TopicPartition PARTITION = new TopicPartition("orders.commands", 0);

    @Test
    @DisplayName("SRS-NFR-REL-04: after a rolled back transaction the uncommitted commands are applied and published again")
    void rollbackRestoresCommittedStateAndRepublishes() {
        List<EngineEvent> published = new ArrayList<>();
        SnapshotStore noSnapshots = new SnapshotStore() {
            @Override
            public void save(PartitionSnapshot snapshot) {
            }

            @Override
            public Optional<PartitionSnapshot> findLatest(int partition, long beforeOffset) {
                return Optional.empty();
            }
        };
        CommandProcessor processor = new CommandProcessor(new MatchingEngine(), noSnapshots, published::addAll,
                Clock.fixed(T0, ZoneOffset.UTC), 1000, Duration.ofHours(1), Duration.ofHours(24));
        PlaceOrder committed = PlaceOrder.limit(new UUID(9, 1), new UUID(7, 1), Side.SELL, 100, 5, T0);
        PlaceOrder rolledBack = PlaceOrder.limit(new UUID(9, 2), new UUID(7, 2), Side.BUY, 100, 2, T0);
        processor.process(0, 0, INSTRUMENT, committed);
        processor.process(0, 1, INSTRUMENT, rolledBack);
        int publishedBeforeRollback = published.size();

        MockConsumer<Object, Object> consumer = new MockConsumer<>(OffsetResetStrategy.EARLIEST);
        consumer.assign(List.of(PARTITION));
        consumer.commitSync(Map.of(PARTITION, new OffsetAndMetadata(1)));
        ConsumerRecord<Object, Object> record = new ConsumerRecord<>(PARTITION.topic(), 0, 1, null, null);

        new RecoveringAfterRollbackProcessor(processor, MatchingPropertiesFixture.properties()).process(List.of(record), consumer, null,
                new IllegalStateException("commit failed"), true, ContainerProperties.EOSMode.V2);

        assertThat(consumer.position(PARTITION)).isZero();
        processor.process(0, 0, INSTRUMENT, committed);
        assertThat(published).hasSize(publishedBeforeRollback);
        processor.process(0, 1, INSTRUMENT, rolledBack);
        assertThat(published.subList(publishedBeforeRollback, published.size()))
                .isEqualTo(published.subList(1, publishedBeforeRollback));
    }
}
