package chnu.edu.matching.service;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.delete;
import static com.github.tomakehurst.wiremock.client.WireMock.deleteRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.equalToJson;
import static com.github.tomakehurst.wiremock.client.WireMock.matchingJsonPath;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathMatching;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static org.assertj.core.api.Assertions.assertThat;

import chnu.edu.common.id.UuidV5;
import chnu.edu.matching.service.application.CommandProcessor;
import com.atlassian.oai.validator.model.Request;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import com.github.tomakehurst.wiremock.WireMockServer;
import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.MACSigner;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import java.io.IOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.ParameterizedTest;
import java.util.stream.Stream;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.resttestclient.TestRestTemplate;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureTestRestTemplate;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketHttpHeaders;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.client.standard.StandardWebSocketClient;
import org.springframework.web.socket.handler.TextWebSocketHandler;

@AutoConfigureTestRestTemplate
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class EngineApiIT {

    private static final String ISSUER = "https://keycloak.test/realms/crowdinvest";
    private static final String AUDIENCE = "matching-engine";
    private static final UUID INSTRUMENT = UUID.fromString("0190a6f2-1111-7000-8000-00000000a001");
    private static final UUID ALICE = UUID.fromString("0190a6f2-aaaa-7000-8000-000000000001");
    private static final UUID BOB = UUID.fromString("0190a6f2-bbbb-7000-8000-000000000002");
    private static final Duration TIMEOUT = Duration.ofSeconds(30);
    private static final ObjectMapper JSON = JournalHarness.JSON;

    private static final KeyPair KEYS = rsaKeys();
    private static final WireMockServer LEDGER = new WireMockServer(wireMockConfig().dynamicPort());

    static {
        LEDGER.start();
    }

    @LocalServerPort
    private int port;

    @Autowired
    private TestRestTemplate rest;

    @Autowired
    private CommandProcessor processor;

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) throws IOException {
        for (String property : Infrastructure.springProperties()) {
            String[] kv = property.split("=", 2);
            registry.add(kv[0], () -> kv[1]);
        }
        Path pem = Files.createTempFile("jwt-public", ".pem");
        Files.writeString(pem, "-----BEGIN PUBLIC KEY-----\n"
                + Base64.getMimeEncoder(64, "\n".getBytes()).encodeToString(KEYS.getPublic().getEncoded())
                + "\n-----END PUBLIC KEY-----\n");
        registry.add("matching.security.public-key-location", () -> pem.toUri().toString());
        registry.add("matching.security.issuer", () -> ISSUER);
        registry.add("matching.security.audience", () -> AUDIENCE);
        registry.add("matching.ledger.base-url", LEDGER::baseUrl);
        registry.add("matching.ledger.retry-base-delay", () -> "100ms");
        registry.add("spring.security.oauth2.client.provider.keycloak.token-uri", () -> LEDGER.baseUrl() + "/token");
        registry.add("matching.topics.commands", () -> "orders.commands.api");
        registry.add("matching.topics.commands-dlq", () -> "orders.commands.dlq.api");
        registry.add("matching.topics.events", () -> "matching.events.api");
        registry.add("matching.release.group-id", () -> "matching-release-api");
        registry.add("spring.kafka.consumer.group-id", () -> "matching-engine-api");
        registry.add("spring.kafka.producer.transaction-id-prefix", () -> "matching-api-");
    }

    @AfterAll
    static void stopLedger() {
        LEDGER.stop();
    }

    @BeforeEach
    void stubLedger() {
        LEDGER.resetAll();
        LEDGER.stubFor(post("/token").willReturn(okJson(
                "{\"access_token\":\"service-token\",\"token_type\":\"Bearer\",\"expires_in\":300}")));
        LEDGER.stubFor(post("/internal/v1/reservations").willReturn(aResponse().withStatus(201)));
        LEDGER.stubFor(post("/internal/v1/reservations")
                .withRequestBody(matchingJsonPath("$.amount", equalTo("999999")))
                .willReturn(aResponse().withStatus(422)));
        LEDGER.stubFor(delete(urlPathMatching("/internal/v1/reservations/.*")).willReturn(aResponse().withStatus(200)));
        JournalHarness.await(Duration.ofSeconds(60), processor::isReady);
    }

    @Test
    @DisplayName("UC-02, SRS-FUN-14, SRS-FUN-15, SRS-FUN-16: order flow over REST, Kafka and WebSocket")
    void orderFlow() throws Exception {
        Client alice = connect(token(ALICE, "investor", Instant.now().plusSeconds(300)));
        Client bob = connect(token(BOB, "investor", Instant.now().plusSeconds(300)));
        assertThat(alice.next().path("type").asString()).isEqualTo("SNAPSHOT");
        assertThat(bob.next().path("type").asString()).isEqualTo("SNAPSHOT");

        UUID sellOrder = UuidV5.from(ALICE, "alice-sell-000001");
        ResponseEntity<String> sell = call(HttpMethod.POST, orders(), ALICE, "alice-sell-000001",
                "{\"side\":\"SELL\",\"type\":\"LIMIT\",\"priceMinor\":50000,\"quantity\":10}");
        assertThat(sell.getStatusCode().value()).isEqualTo(202);
        assertThat(JSON.readTree(sell.getBody()).path("id").asString()).isEqualTo(sellOrder.toString());

        ResponseEntity<String> buy = call(HttpMethod.POST, orders(), BOB, "bob-buy-000000001",
                "{\"side\":\"BUY\",\"type\":\"LIMIT\",\"priceMinor\":52000,\"quantity\":4}");
        assertThat(buy.getStatusCode().value()).isEqualTo(202);
        LEDGER.verify(postRequestedFor(urlEqualTo("/internal/v1/reservations"))
                .withHeader("Authorization", equalTo("Bearer service-token"))
                .withRequestBody(equalToJson("{\"side\":\"BUY\",\"amount\":208000,\"ownerId\":\"" + BOB + "\"}",
                        true, true)));

        JsonNode bobExecution = bob.nextOfType("EXECUTION");
        assertThat(bobExecution.path("filledQuantity").asLong()).isEqualTo(4);
        assertThat(bobExecution.path("priceMinor").asLong()).isEqualTo(50000);
        assertThat(bobExecution.path("status").asString()).isEqualTo("FILLED");
        JsonNode aliceExecution = alice.nextOfType("EXECUTION");
        assertThat(aliceExecution.path("orderId").asString()).isEqualTo(sellOrder.toString());
        assertThat(aliceExecution.path("status").asString()).isEqualTo("PARTIALLY_FILLED");
        assertThat(alice.nextOfType("DEPTH").path("depth").path("asks").get(0).path("quantity").asLong())
                .isEqualTo(6);

        ResponseEntity<String> foreign = call(HttpMethod.DELETE, orders() + "/" + sellOrder, BOB, null, null);
        assertThat(foreign.getStatusCode().value()).isEqualTo(404);

        ResponseEntity<String> cancelled = call(HttpMethod.DELETE, orders() + "/" + sellOrder, ALICE, null, null);
        assertThat(cancelled.getStatusCode().value()).isEqualTo(200);
        JsonNode order = JSON.readTree(cancelled.getBody());
        assertThat(order.path("status").asString()).isEqualTo("CANCELLED");
        assertThat(order.path("quantity").asLong()).isEqualTo(10);
        assertThat(order.path("remainingQuantity").asLong()).isZero();
        assertThat(alice.nextOfType("EXECUTION").path("status").asString()).isEqualTo("CANCELLED");

        ResponseEntity<String> again = call(HttpMethod.DELETE, orders() + "/" + sellOrder, ALICE, null, null);
        assertThat(again.getStatusCode().value()).isEqualTo(409);

        Thread.sleep(1_000);
        assertThat(LEDGER.findAll(deleteRequestedFor(urlEqualTo("/internal/v1/reservations/" + sellOrder))))
                .as("the remainder is released by Ledger from the event stream (IM-20)").isEmpty();
        alice.close();
        bob.close();
    }

    @Test
    @DisplayName("AF-02A: insufficient funds is reported as 422 and the order is not written")
    void insufficientFunds() throws Exception {
        ResponseEntity<String> response = call(HttpMethod.POST, orders(), ALICE, "alice-poor-0000001",
                "{\"side\":\"SELL\",\"type\":\"LIMIT\",\"priceMinor\":50000,\"quantity\":999999}");

        assertThat(response.getStatusCode().value()).isEqualTo(422);
        assertThat(processor.restingOrder(INSTRUMENT, UuidV5.from(ALICE, "alice-poor-0000001"))).isEmpty();
    }

    @Test
    @DisplayName("SRS-NFR-SEC-01: tokens with another issuer, HS256 or without investor role are rejected")
    void tokenValidation() throws Exception {
        String body = "{\"side\":\"SELL\",\"type\":\"LIMIT\",\"priceMinor\":50000,\"quantity\":1}";
        assertThat(callWithToken(token(ALICE, "investor", Instant.now().minusSeconds(60)), body).getStatusCode()
                .value()).isEqualTo(401);
        assertThat(callWithToken(hs256Token(), body).getStatusCode().value()).isEqualTo(401);
        assertThat(callWithToken(token(ALICE, "issuer", Instant.now().plusSeconds(300)), body).getStatusCode()
                .value()).isEqualTo(403);
    }

    @Test
    @DisplayName("API-WS-01: connection is closed with 4401 when the token expires; invalid tokens are refused")
    void webSocketTokenExpiry() throws Exception {
        Client client = connect(token(ALICE, "investor", Instant.now().plusSeconds(2)));
        assertThat(client.next().path("type").asString()).isEqualTo("SNAPSHOT");

        CloseStatus status = client.closed.get(10, TimeUnit.SECONDS);
        assertThat(status.getCode()).isEqualTo(4401);

        assertThat(connectFails(hs256Token())).isTrue();
        assertThat(connectFails(token(ALICE, "admin", Instant.now().plusSeconds(60)))).isTrue();
    }

    private String orders() {
        return "/api/v1/instruments/" + INSTRUMENT + "/orders";
    }

    private ResponseEntity<String> call(HttpMethod method, String path, UUID owner, String key, String body) {
        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(token(owner, "investor", Instant.now().plusSeconds(300)));
        if (key != null) {
            headers.set("Idempotency-Key", key);
        }
        if (body != null) {
            headers.setContentType(MediaType.APPLICATION_JSON);
        }
        ResponseEntity<String> response = rest.exchange(path, method, new HttpEntity<>(body, headers), String.class);
        Map<String, List<String>> responseHeaders = new HashMap<>();
        response.getHeaders().forEach(responseHeaders::put);
        OpenApiContract.assertResponseMatches(Request.Method.valueOf(method.name()), path,
                response.getStatusCode().value(),
                response.getHeaders().getContentType() == null ? null : response.getHeaders().getContentType().toString(),
                response.getBody(), responseHeaders);
        return response;
    }

    private ResponseEntity<String> callWithToken(String token, String body) {
        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(token);
        headers.set("Idempotency-Key", "token-check-000001");
        headers.setContentType(MediaType.APPLICATION_JSON);
        return rest.exchange(orders(), HttpMethod.POST, new HttpEntity<>(body, headers), String.class);
    }

    private Client connect(String token) throws Exception {
        Client client = new Client();
        WebSocketHttpHeaders headers = new WebSocketHttpHeaders();
        headers.setSecWebSocketProtocol(List.of("bearer", token));
        client.session = new StandardWebSocketClient().execute(client, headers,
                URI.create("ws://localhost:" + port + "/ws/v1/instruments/" + INSTRUMENT + "/executions"))
                .get(10, TimeUnit.SECONDS);
        return client;
    }

    private boolean connectFails(String token) {
        try {
            connect(token).close();
            return false;
        } catch (Exception e) {
            return true;
        }
    }

    private static String token(UUID subject, String role, Instant expiresAt) {
        try {
            JWTClaimsSet claims = new JWTClaimsSet.Builder()
                    .subject(subject.toString())
                    .issuer(ISSUER)
                    .audience(AUDIENCE)
                    .issueTime(Date.from(Instant.now().minusSeconds(5)))
                    .expirationTime(Date.from(expiresAt))
                    .claim("realm_access", Map.of("roles", List.of(role)))
                    .build();
            SignedJWT jwt = new SignedJWT(new JWSHeader(JWSAlgorithm.RS256), claims);
            jwt.sign(new RSASSASigner(KEYS.getPrivate()));
            return jwt.serialize();
        } catch (JOSEException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String hs256Token() {
        try {
            JWTClaimsSet claims = new JWTClaimsSet.Builder().subject(ALICE.toString()).issuer(ISSUER)
                    .audience(AUDIENCE).expirationTime(Date.from(Instant.now().plusSeconds(300)))
                    .claim("realm_access", Map.of("roles", List.of("investor"))).build();
            SignedJWT jwt = new SignedJWT(new JWSHeader(JWSAlgorithm.HS256), claims);
            jwt.sign(new MACSigner(new byte[32]));
            return jwt.serialize();
        } catch (JOSEException e) {
            throw new IllegalStateException(e);
        }
    }

    private static KeyPair rsaKeys() {
        try {
            KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
            generator.initialize(2048);
            return generator.generateKeyPair();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static final class Client extends TextWebSocketHandler {
        private final BlockingQueue<JsonNode> messages = new LinkedBlockingQueue<>();
        private final CompletableFuture<CloseStatus> closed = new CompletableFuture<>();
        private WebSocketSession session;

        @Override
        protected void handleTextMessage(WebSocketSession session, TextMessage message) throws IOException {
            messages.add(JSON.readTree(message.getPayload()));
        }

        @Override
        public void afterConnectionClosed(WebSocketSession session, CloseStatus status) {
            closed.complete(status);
        }

        JsonNode next() throws InterruptedException {
            JsonNode message = messages.poll(TIMEOUT.toSeconds(), TimeUnit.SECONDS);
            assertThat(message).as("WebSocket message").isNotNull();
            return message;
        }

        JsonNode nextOfType(String type) throws InterruptedException {
            while (true) {
                JsonNode message = next();
                if (type.equals(message.path("type").asString())) {
                    return message;
                }
            }
        }

        void close() throws IOException {
            if (session != null && session.isOpen()) {
                session.close();
            }
        }
    }

    static final List<String> ROLES = List.of("investor", "issuer", "verifier", "admin", "service");

    record Endpoint(String id, HttpMethod method, String path, Map<String, String> headers, String body,
                    Set<String> allowed) {

        @Override
        public String toString() {
            return id + " " + method + " " + path;
        }
    }

    static Stream<Endpoint> endpoints() {
        return Stream.of(
                new Endpoint("API-REQ-05", HttpMethod.POST, "/api/v1/instruments/0195f0a0-0000-7000-8000-00000000000a/orders", Map.of("Idempotency-Key", "matrix-key-0000000001"),
                        "{\"side\": \"BUY\", \"type\": \"LIMIT\", \"priceMinor\": 10000, \"quantity\": 1}", Set.of("investor")),
                new Endpoint("API-REQ-06", HttpMethod.DELETE, "/api/v1/instruments/0195f0a0-0000-7000-8000-00000000000a/orders/0195f0a0-0000-7000-8000-00000000000a", Map.of(),
                        null, Set.of("investor")));
    }

    static Stream<Arguments> forbiddenRoles() {
        return endpoints().flatMap(endpoint -> ROLES.stream()
                .filter(role -> !endpoint.allowed().contains(role))
                .map(role -> Arguments.of(endpoint, role)));
    }

    private ResponseEntity<String> send(Endpoint endpoint, String token) {
        HttpHeaders headers = new HttpHeaders();
        endpoint.headers().forEach(headers::set);
        if (token != null) {
            headers.setBearerAuth(token);
        }
        if (endpoint.body() != null) {
            headers.setContentType(MediaType.APPLICATION_JSON);
        }
        return rest.exchange(endpoint.path(), endpoint.method(), new HttpEntity<>(endpoint.body(), headers), String.class);
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("endpoints")
    @DisplayName("SRS-NFR-SEC-01: every endpoint answers 401 without a token")
    void matrixRejectsAnonymous(Endpoint endpoint) {
        ResponseEntity<String> response = send(endpoint, null);

        assertThat(response.getStatusCode().value()).isEqualTo(401);
        assertThat(response.getHeaders().getFirst("WWW-Authenticate")).startsWith("Bearer");
    }

    @ParameterizedTest(name = "{0} as {1}")
    @MethodSource("forbiddenRoles")
    @DisplayName("SRS-NFR-SEC-02: every endpoint answers 403 to a role that 2.5.1 does not allow")
    void matrixRejectsForeignRoles(Endpoint endpoint, String role) {
        ResponseEntity<String> response = send(endpoint, token(UUID.randomUUID(), role, Instant.now().plusSeconds(300)));

        assertThat(response.getStatusCode().value()).isEqualTo(403);
        assertThat(response.getHeaders().getContentType()).hasToString("application/problem+json");
    }
}
