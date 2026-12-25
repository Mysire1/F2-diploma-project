package chnu.edu.notification;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Properties;
import java.util.UUID;
import org.apache.kafka.clients.producer.KafkaProducer;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.serialization.StringSerializer;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.kafka.KafkaContainer;

@SpringBootTest
class NotificationIT {

    private static final KafkaContainer KAFKA = new KafkaContainer("apache/kafka:4.4.0");
    private static final GenericContainer<?> MAILPIT = new GenericContainer<>("axllent/mailpit:v1.35.1")
            .withExposedPorts(1025, 8025);
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final HttpClient HTTP = HttpClient.newHttpClient();

    static {
        KAFKA.start();
        MAILPIT.start();
    }

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("spring.kafka.bootstrap-servers", KAFKA::getBootstrapServers);
        registry.add("spring.mail.host", MAILPIT::getHost);
        registry.add("spring.mail.port", () -> MAILPIT.getMappedPort(1025));
        registry.add("notification.directory.type", () -> "TEMPLATE");
        registry.add("notification.directory.recipient-template", () -> "{userId}@users.test");
    }

    private static void publish(String topic, UUID eventId, String type, Map<String, Object> payload)
            throws Exception {
        Properties props = new Properties();
        props.put(ProducerConfig.BOOTSTRAP_SERVERS_CONFIG, KAFKA.getBootstrapServers());
        props.put(ProducerConfig.KEY_SERIALIZER_CLASS_CONFIG, StringSerializer.class.getName());
        props.put(ProducerConfig.VALUE_SERIALIZER_CLASS_CONFIG, StringSerializer.class.getName());
        Map<String, Object> envelope = new LinkedHashMap<>();
        envelope.put("eventId", eventId);
        envelope.put("eventType", type);
        envelope.put("payload", payload);
        try (KafkaProducer<String, String> producer = new KafkaProducer<>(props)) {
            producer.send(new ProducerRecord<>(topic, eventId.toString(), JSON.writeValueAsString(envelope))).get();
        }
    }

    private static JsonNode messagesTo(UUID user) throws Exception {
        String query = "to:" + user + "@users.test";
        URI uri = URI.create("http://" + MAILPIT.getHost() + ":" + MAILPIT.getMappedPort(8025)
                + "/api/v1/search?query=" + java.net.URLEncoder.encode(query, java.nio.charset.StandardCharsets.UTF_8));
        return JSON.readTree(HTTP.send(HttpRequest.newBuilder(uri).build(), HttpResponse.BodyHandlers.ofString())
                .body()).path("messages");
    }

    private static JsonNode awaitMessages(UUID user, int count, Duration timeout) throws Exception {
        long deadline = System.nanoTime() + timeout.toNanos();
        JsonNode messages = messagesTo(user);
        while (messages.size() < count && System.nanoTime() < deadline) {
            Thread.sleep(200);
            messages = messagesTo(user);
        }
        assertThat(messages.size()).as("messages to %s", user).isGreaterThanOrEqualTo(count);
        return messages;
    }

    @Test
    @DisplayName("SRS-FUN-19: tranche, trade and payout events are delivered by e-mail within 60 s, once per event")
    void notifications() throws Exception {
        UUID issuer = UUID.randomUUID();
        UUID buyer = UUID.randomUUID();
        UUID seller = UUID.randomUUID();
        UUID holder = UUID.randomUUID();
        UUID trancheEvent = UUID.randomUUID();
        long started = System.nanoTime();

        publish("ledger.events", trancheEvent, "TrancheReleased", Map.of("campaignId", UUID.randomUUID(),
                "stageId", UUID.randomUUID(), "issuerUserId", issuer, "amountMinor", 75_000_000));
        publish("ledger.events", trancheEvent, "TrancheReleased", Map.of("campaignId", UUID.randomUUID(),
                "stageId", UUID.randomUUID(), "issuerUserId", issuer, "amountMinor", 75_000_000));
        publish("ledger.events", UUID.randomUUID(), "TradeSettled", Map.of("tradeId", UUID.randomUUID(),
                "instrumentId", UUID.randomUUID(), "buyerId", buyer, "sellerId", seller, "priceMinor", 50_000,
                "quantity", 10));
        publish("distribution.events", UUID.randomUUID(), "PayoutPaid", Map.of("distributionId",
                UUID.randomUUID(), "campaignId", UUID.randomUUID(), "holderId", holder, "amountMinor", 3_334));
        publish("ledger.events", UUID.randomUUID(), "ReservationCreated", Map.of("orderId", UUID.randomUUID()));

        JsonNode tranche = awaitMessages(issuer, 1, Duration.ofSeconds(60));
        awaitMessages(buyer, 1, Duration.ofSeconds(60));
        awaitMessages(seller, 1, Duration.ofSeconds(60));
        JsonNode payout = awaitMessages(holder, 1, Duration.ofSeconds(60));
        Duration elapsed = Duration.ofNanos(System.nanoTime() - started);
        Thread.sleep(1_000);

        assertThat(elapsed).isLessThan(Duration.ofSeconds(60));
        assertThat(messagesTo(issuer)).hasSize(1);
        assertThat(tranche.get(0).path("Subject").asText()).isEqualTo("Транш вивільнено");
        assertThat(payout.get(0).path("Subject").asText()).isEqualTo("Нараховано виплату");
        assertThat(payout.get(0).path("Snippet").asText()).contains("33,34 грн");
    }
}
