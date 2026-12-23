package chnu.edu.matching.service.config;

import chnu.edu.common.id.UuidV7Generator;
import chnu.edu.matching.MatchingEngine;
import chnu.edu.matching.service.application.CommandProcessor;
import chnu.edu.matching.service.application.port.EventPublisher;
import chnu.edu.matching.service.application.port.SnapshotStore;
import java.time.Clock;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.common.config.TopicConfig;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.config.TopicBuilder;

@Configuration
@EnableConfigurationProperties(MatchingProperties.class)
public class MatchingConfiguration {

    @Bean
    Clock clock() {
        return Clock.systemUTC();
    }

    @Bean
    UuidV7Generator uuidV7Generator(Clock clock) {
        return new UuidV7Generator(clock);
    }

    @Bean
    MatchingEngine matchingEngine() {
        return new MatchingEngine();
    }

    @Bean
    CommandProcessor commandProcessor(MatchingEngine engine, SnapshotStore snapshots, EventPublisher publisher,
                                      Clock clock, MatchingProperties properties) {
        return new CommandProcessor(engine, snapshots, publisher, clock, properties.snapshot().everyCommands(),
                properties.snapshot().interval(), properties.deduplicationWindow());
    }

    /** Журнал команд зберігається без обмеження строку: відновлення дочитує його від знімка (ADR-002). */
    @Bean
    NewTopic ordersCommandsTopic(MatchingProperties properties) {
        return TopicBuilder.name(properties.topics().commands())
                .partitions(properties.topics().partitions())
                .replicas(properties.topics().replicationFactor())
                .config(TopicConfig.RETENTION_MS_CONFIG, "-1")
                .build();
    }

    @Bean
    NewTopic ordersCommandsDlqTopic(MatchingProperties properties) {
        return TopicBuilder.name(properties.topics().commandsDlq())
                .partitions(1)
                .replicas(properties.topics().replicationFactor())
                .build();
    }

    @Bean
    NewTopic matchingEventsTopic(MatchingProperties properties) {
        return TopicBuilder.name(properties.topics().events())
                .partitions(properties.topics().partitions())
                .replicas(properties.topics().replicationFactor())
                .build();
    }
}
