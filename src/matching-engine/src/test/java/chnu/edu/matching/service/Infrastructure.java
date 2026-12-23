package chnu.edu.matching.service;

import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.kafka.KafkaContainer;

/** Спільні контейнери інтеграційних тестів; образи збігаються з {@code deploy/docker-compose.yml}. */
final class Infrastructure {

    static final KafkaContainer KAFKA = new KafkaContainer("apache/kafka:4.4.0");
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16.16-alpine")
            .withDatabaseName("matching")
            .withUsername("matching")
            .withPassword("test-only");

    static {
        KAFKA.start();
        POSTGRES.start();
    }

    private Infrastructure() {
    }

    static String[] springProperties() {
        return new String[] {
            "spring.kafka.bootstrap-servers=" + KAFKA.getBootstrapServers(),
            "spring.datasource.url=" + POSTGRES.getJdbcUrl(),
            "spring.datasource.username=" + POSTGRES.getUsername(),
            "spring.datasource.password=" + POSTGRES.getPassword(),
        };
    }
}
