package chnu.edu.matching.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.resttestclient.TestRestTemplate;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureTestRestTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

@AutoConfigureTestRestTemplate
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class MatchingEngineApplicationTest {

    @Autowired
    private TestRestTemplate rest;

    @DynamicPropertySource
    static void infrastructure(DynamicPropertyRegistry registry) {
        for (String property : Infrastructure.springProperties()) {
            String[] kv = property.split("=", 2);
            registry.add(kv[0], () -> kv[1]);
        }
        registry.add("spring.kafka.consumer.group-id", () -> "matching-engine-health");
        registry.add("matching.topics.commands", () -> "orders.commands.health");
        registry.add("matching.release.enabled", () -> "false");
    }

    @Test
    @DisplayName("Overall health includes engine readiness and becomes UP after the journal is replayed")
    void healthEndpointReportsUp() {
        JournalHarness.await(Duration.ofSeconds(60), () ->
                rest.getForEntity("/actuator/health", String.class).getStatusCode() == HttpStatus.OK);
        ResponseEntity<String> response = rest.getForEntity("/actuator/health", String.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody()).contains("\"status\":\"UP\"");
    }

    @Test
    @DisplayName("SRS-NFR-REL-04: readiness becomes UP once the journal partitions are assigned and replayed")
    void readinessProbeIsExposed() {
        JournalHarness.await(Duration.ofSeconds(60), () ->
                rest.getForEntity("/actuator/health/readiness", String.class).getStatusCode() == HttpStatus.OK);

        ResponseEntity<String> response = rest.getForEntity("/actuator/health/readiness", String.class);
        assertThat(response.getBody()).contains("\"status\":\"UP\"");
    }
}
