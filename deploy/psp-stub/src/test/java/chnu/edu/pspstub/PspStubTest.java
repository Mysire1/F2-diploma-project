package chnu.edu.pspstub;

import static org.assertj.core.api.Assertions.assertThat;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.resttestclient.TestRestTemplate;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureTestRestTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.ResponseEntity;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

@AutoConfigureTestRestTemplate
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class PspStubTest {

    private static final String API_KEY = "test-psp-key";
    private static final String SECRET = "test-webhook-secret";
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final List<Delivery> DELIVERIES = new CopyOnWriteArrayList<>();
    private static final AtomicInteger FAILURES_BEFORE_SUCCESS = new AtomicInteger();
    private static final HttpServer RECEIVER = receiver();

    private record Delivery(String timestamp, String signature, String body) {
    }

    @Autowired
    private TestRestTemplate rest;

    @Autowired
    private Faults faults;

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("psp.api-key", () -> API_KEY);
        registry.add("psp.webhook.secret", () -> SECRET);
        registry.add("psp.webhook.url", () -> "http://localhost:" + RECEIVER.getAddress().getPort() + "/hook");
        registry.add("psp.webhook.initial-delay", () -> "50ms");
        registry.add("psp.webhook.max-attempts", () -> "3");
    }

    @AfterAll
    static void stopReceiver() {
        RECEIVER.stop(0);
    }

    @BeforeEach
    void reset() {
        DELIVERIES.clear();
        FAILURES_BEFORE_SUCCESS.set(0);
        faults.set(new PspProperties.FaultSettings(Duration.ZERO, false, false, false));
    }

    @Test
    @DisplayName("POST /payments is idempotent by orderRef and requires the API key")
    void createIsIdempotent() throws Exception {
        UUID orderRef = UUID.randomUUID();

        ResponseEntity<String> first = create(orderRef, 250_000, API_KEY);
        ResponseEntity<String> second = create(orderRef, 250_000, API_KEY);

        assertThat(first.getStatusCode().value()).isEqualTo(201);
        assertThat(second.getStatusCode().value()).isEqualTo(200);
        JsonNode payment = JSON.readTree(first.getBody());
        assertThat(JSON.readTree(second.getBody()).path("paymentId")).isEqualTo(payment.path("paymentId"));
        assertThat(payment.path("status").asString()).isEqualTo("PENDING");
        assertThat(payment.path("paymentUrl").asString()).endsWith("/pay/" + payment.path("paymentId").asString());
        assertThat(create(orderRef, 300_000, API_KEY).getStatusCode().value()).isEqualTo(409);
        assertThat(create(UUID.randomUUID(), 250_000, "wrong").getStatusCode().value()).isEqualTo(401);
    }

    @Test
    @DisplayName("Paying on the provider page sends a webhook signed with HMAC-SHA256 of {X-Timestamp}.{body}")
    void confirmSendsSignedWebhook() throws Exception {
        UUID orderRef = UUID.randomUUID();
        JsonNode payment = JSON.readTree(create(orderRef, 250_000, API_KEY).getBody());
        String paymentId = payment.path("paymentId").asString();

        assertThat(rest.getForEntity("/pay/" + paymentId, String.class).getBody()).contains("Оплатити");
        assertThat(rest.postForEntity("/pay/" + paymentId + "/confirm", null, String.class).getStatusCode().value())
                .isEqualTo(200);

        Delivery delivery = awaitDeliveries(1).get(0);
        assertThat(delivery.signature()).isEqualTo(
                WebhookSigner.sign(SECRET, Long.parseLong(delivery.timestamp()), delivery.body()));
        JsonNode event = JSON.readTree(delivery.body());
        assertThat(event.path("investmentId").asString()).isEqualTo(orderRef.toString());
        assertThat(event.path("status").asString()).isEqualTo("SUCCEEDED");
        assertThat(event.path("amountMinor").asLong()).isEqualTo(250_000);
        assertThat(status(orderRef)).isEqualTo("SUCCEEDED");
        assertThat(rest.postForEntity("/pay/" + paymentId + "/decline", null, String.class).getStatusCode().value())
                .isEqualTo(409);
    }

    @Test
    @DisplayName("A webhook answered with 5xx is retried with the same eventId")
    void webhookIsRetried() throws Exception {
        FAILURES_BEFORE_SUCCESS.set(2);
        UUID orderRef = UUID.randomUUID();
        String paymentId = JSON.readTree(create(orderRef, 100_000, API_KEY).getBody()).path("paymentId").asString();

        rest.postForEntity("/pay/" + paymentId + "/decline", null, String.class);

        List<Delivery> deliveries = awaitDeliveries(3);
        assertThat(deliveries).extracting(d -> JSON.readTree(d.body()).path("eventId").asString()).containsOnly(
                JSON.readTree(deliveries.get(0).body()).path("eventId").asString());
        assertThat(JSON.readTree(deliveries.get(2).body()).path("status").asString()).isEqualTo("FAILED");
    }

    @Test
    @DisplayName("Fault modes: 503 on create, lost webhook, ignored cancel; cancel and refund transitions")
    void faultModesAndTransitions() throws Exception {
        faults.set(new PspProperties.FaultSettings(Duration.ZERO, true, false, false));
        assertThat(create(UUID.randomUUID(), 100_000, API_KEY).getStatusCode().value()).isEqualTo(503);

        faults.set(new PspProperties.FaultSettings(Duration.ZERO, false, true, false));
        UUID lost = UUID.randomUUID();
        String lostPayment = JSON.readTree(create(lost, 100_000, API_KEY).getBody()).path("paymentId").asString();
        rest.postForEntity("/pay/" + lostPayment + "/confirm", null, String.class);
        Thread.sleep(300);
        assertThat(DELIVERIES).isEmpty();
        assertThat(status(lost)).isEqualTo("SUCCEEDED");
        assertThat(post("/payments/" + lost + "/refund").getStatusCode().value()).isEqualTo(200);
        assertThat(status(lost)).isEqualTo("REFUNDED");

        UUID cancelled = UUID.randomUUID();
        create(cancelled, 100_000, API_KEY);
        assertThat(post("/payments/" + cancelled + "/cancel").getStatusCode().value()).isEqualTo(200);
        assertThat(status(cancelled)).isEqualTo("CANCELLED");
        assertThat(post("/payments/" + cancelled + "/refund").getStatusCode().value()).isEqualTo(409);

        faults.set(new PspProperties.FaultSettings(Duration.ZERO, false, false, true));
        UUID racing = UUID.randomUUID();
        create(racing, 100_000, API_KEY);
        assertThat(post("/payments/" + racing + "/cancel").getStatusCode().value()).isEqualTo(200);
        assertThat(status(racing)).isEqualTo("PENDING");
        assertThat(post("/payments/" + UUID.randomUUID() + "/cancel").getStatusCode().value()).isEqualTo(404);
        assertThat(rest.getForEntity("/admin/faults", String.class).getBody()).contains("\"ignoreCancel\":true");
    }

    private ResponseEntity<String> create(UUID orderRef, long amount, String apiKey) {
        HttpHeaders headers = new HttpHeaders();
        headers.set("X-Api-Key", apiKey);
        headers.set("Content-Type", "application/json");
        return rest.exchange("/payments", HttpMethod.POST,
                new HttpEntity<>(Map.of("orderRef", orderRef, "amountMinor", amount), headers), String.class);
    }

    private ResponseEntity<String> post(String path) {
        HttpHeaders headers = new HttpHeaders();
        headers.set("X-Api-Key", API_KEY);
        return rest.exchange(path, HttpMethod.POST, new HttpEntity<>(headers), String.class);
    }

    private String status(UUID orderRef) throws IOException {
        HttpHeaders headers = new HttpHeaders();
        headers.set("X-Api-Key", API_KEY);
        ResponseEntity<String> response = rest.exchange("/payments/" + orderRef, HttpMethod.GET,
                new HttpEntity<>(headers), String.class);
        return JSON.readTree(response.getBody()).path("status").asString();
    }

    private static List<Delivery> awaitDeliveries(int count) throws InterruptedException {
        long deadline = System.nanoTime() + Duration.ofSeconds(10).toNanos();
        while (DELIVERIES.size() < count && System.nanoTime() < deadline) {
            Thread.sleep(20);
        }
        assertThat(DELIVERIES).hasSizeGreaterThanOrEqualTo(count);
        return List.copyOf(DELIVERIES);
    }

    private static HttpServer receiver() {
        try {
            HttpServer server = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
            server.createContext("/hook", exchange -> {
                String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
                DELIVERIES.add(new Delivery(exchange.getRequestHeaders().getFirst("X-Timestamp"),
                        exchange.getRequestHeaders().getFirst("X-Signature"), body));
                int status = FAILURES_BEFORE_SUCCESS.getAndDecrement() > 0 ? 503 : 204;
                exchange.sendResponseHeaders(status, -1);
                exchange.close();
            });
            server.start();
            return server;
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    @Test
    @DisplayName("POST /payouts is idempotent by payoutRef and rejects a different amount for the same reference")
    void payouts() throws Exception {
        HttpHeaders headers = new HttpHeaders();
        headers.set("X-Api-Key", API_KEY);
        headers.set("Content-Type", "application/json");
        UUID beneficiary = UUID.randomUUID();
        Map<String, Object> body = Map.of("payoutRef", "dist-1:" + beneficiary, "beneficiaryId", beneficiary,
                "amountMinor", 3_334);

        ResponseEntity<String> first = rest.exchange("/payouts", HttpMethod.POST, new HttpEntity<>(body, headers),
                String.class);
        ResponseEntity<String> again = rest.exchange("/payouts", HttpMethod.POST, new HttpEntity<>(body, headers),
                String.class);
        ResponseEntity<String> mismatch = rest.exchange("/payouts", HttpMethod.POST, new HttpEntity<>(Map.of(
                "payoutRef", "dist-1:" + beneficiary, "beneficiaryId", beneficiary, "amountMinor", 1), headers),
                String.class);
        ResponseEntity<String> stored = rest.exchange("/payouts/dist-1:" + beneficiary, HttpMethod.GET,
                new HttpEntity<>(headers), String.class);

        assertThat(first.getStatusCode().value()).isEqualTo(201);
        assertThat(again.getStatusCode().value()).isEqualTo(200);
        assertThat(JSON.readTree(again.getBody()).path("payoutId")).isEqualTo(JSON.readTree(first.getBody())
                .path("payoutId"));
        assertThat(mismatch.getStatusCode().value()).isEqualTo(409);
        assertThat(JSON.readTree(stored.getBody()).path("status").asString()).isEqualTo("PAID");
        faults.set(new PspProperties.FaultSettings(Duration.ZERO, true, false, false));
        assertThat(rest.exchange("/payouts", HttpMethod.POST, new HttpEntity<>(Map.of("payoutRef", "x",
                "beneficiaryId", beneficiary, "amountMinor", 1), headers), String.class).getStatusCode().value())
                .isEqualTo(503);
    }
}
