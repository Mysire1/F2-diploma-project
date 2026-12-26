package chnu.edu.gateway;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.any;
import static com.github.tomakehurst.wiremock.client.WireMock.anyRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.anyUrl;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.matching;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static org.assertj.core.api.Assertions.assertThat;

import com.github.tomakehurst.wiremock.verification.LoggedRequest;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.WebSocket;
import java.net.http.WebSocketHandshakeException;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.micrometer.tracing.test.autoconfigure.AutoConfigureTracing;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.reactive.server.EntityExchangeResult;
import org.springframework.test.web.reactive.server.WebTestClient;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

@AutoConfigureTracing
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class GatewayIT {

    private static final String ID = "0195f0a0-0000-7000-8000-00000000000a";
    private static final String PROBLEM_JSON = "application/problem+json";

    @LocalServerPort
    private int port;

    private WebTestClient client;

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) throws IOException {
        TestSupport.registerBackends(registry);
        TestSupport.registerLocalKey(registry);
    }

    @BeforeEach
    void setUp() throws IOException, InterruptedException {
        TestSupport.REDIS.execInContainer("redis-cli", "FLUSHALL");
        client = WebTestClient.bindToServer().baseUrl("http://localhost:" + port)
                .responseTimeout(Duration.ofSeconds(30)).build();
        TestSupport.BACKEND.resetAll();
        TestSupport.BACKEND.stubFor(any(anyUrl()).willReturn(aResponse().withStatus(200)
                .withHeader("Content-Type", "application/json").withBody("{\"ok\": true}")));
    }

    static Stream<Arguments> externalRoutes() {
        return Stream.of(
                Arguments.of("API-REQ-01", HttpMethod.POST, "/api/v1/campaigns/" + ID + "/investments"),
                Arguments.of("API-REQ-02", HttpMethod.GET, "/api/v1/investments"),
                Arguments.of("API-REQ-03", HttpMethod.GET, "/api/v1/investments/" + ID),
                Arguments.of("API-REQ-04", HttpMethod.PUT, "/api/v1/campaigns/" + ID + "/stages/" + ID + "/decision"),
                Arguments.of("API-REQ-05", HttpMethod.POST, "/api/v1/instruments/" + ID + "/orders"),
                Arguments.of("API-REQ-06", HttpMethod.DELETE, "/api/v1/instruments/" + ID + "/orders/" + ID),
                Arguments.of("API-REQ-08", HttpMethod.PUT, "/api/v1/campaigns/" + ID + "/scoring-profile"),
                Arguments.of("API-REQ-09", HttpMethod.GET, "/api/v1/campaigns/" + ID + "/assessment"),
                Arguments.of("API-REQ-10", HttpMethod.GET, "/api/v1/risk-questionnaire"),
                Arguments.of("API-REQ-11", HttpMethod.GET, "/api/v1/risk-profile"),
                Arguments.of("API-REQ-11", HttpMethod.PUT, "/api/v1/risk-profile"),
                Arguments.of("API-REQ-12", HttpMethod.POST, "/api/v1/portfolio-proposals"),
                Arguments.of("API-REQ-13", HttpMethod.POST, "/api/v1/campaigns/" + ID + "/distributions"),
                Arguments.of("API-REQ-14", HttpMethod.GET, "/api/v1/distributions/" + ID),
                Arguments.of("API-REQ-15", HttpMethod.POST, "/api/v1/campaigns"),
                Arguments.of("API-REQ-16", HttpMethod.GET, "/api/v1/campaigns"),
                Arguments.of("API-REQ-17", HttpMethod.GET, "/api/v1/campaigns/" + ID),
                Arguments.of("API-REQ-18", HttpMethod.POST, "/api/v1/campaigns/" + ID + "/transitions"),
                Arguments.of("API-REQ-19", HttpMethod.PUT, "/api/v1/campaigns/" + ID + "/stages/" + ID + "/submission"));
    }

    private WebTestClient.RequestHeadersSpec<?> request(HttpMethod method, String path, String token) {
        WebTestClient.RequestBodySpec spec = client.method(method).uri(path);
        if (token != null) {
            spec.headers(headers -> headers.setBearerAuth(token));
        }
        if (method == HttpMethod.POST || method == HttpMethod.PUT) {
            return spec.contentType(MediaType.APPLICATION_JSON).bodyValue("{}");
        }
        return spec;
    }

    @ParameterizedTest(name = "{0} {1} {2}")
    @MethodSource("externalRoutes")
    @DisplayName("SRS-FUN-20: every external route of 2.5.1 reaches its service with the token and a traceparent")
    void routesExternalOperations(String id, HttpMethod method, String path) {
        String token = TestSupport.token(UUID.randomUUID().toString());

        request(method, path, token).exchange().expectStatus().isOk();

        List<LoggedRequest> received = TestSupport.BACKEND.findAll(anyRequestedFor(urlPathEqualTo(path)));
        assertThat(received).hasSize(1);
        assertThat(received.getFirst().getMethod().getName()).isEqualTo(method.name());
        assertThat(received.getFirst().getHeader("Authorization")).isEqualTo("Bearer " + token);
        assertThat(received.getFirst().getHeader("traceparent")).matches("00-[0-9a-f]{32}-[0-9a-f]{16}-[0-9a-f]{2}");
    }

    @ParameterizedTest(name = "{0} {1} {2}")
    @MethodSource("externalRoutes")
    @DisplayName("SRS-NFR-SEC-01: a request without a token is rejected with 401 before it reaches a service")
    void rejectsRequestsWithoutToken(String id, HttpMethod method, String path) {
        request(method, path, null).exchange()
                .expectStatus().isUnauthorized()
                .expectHeader().valueEquals("WWW-Authenticate", "Bearer")
                .expectHeader().contentType(PROBLEM_JSON)
                .expectBody().jsonPath("$.status").isEqualTo(401).jsonPath("$.traceId").exists();

        assertThat(TestSupport.BACKEND.getAllServeEvents()).isEmpty();
    }

    static Stream<Arguments> invalidTokens() {
        String subject = UUID.randomUUID().toString();
        Instant soon = Instant.now().plusSeconds(300);
        return Stream.of(
                Arguments.of("expired", TestSupport.token(subject, TestSupport.ISSUER, TestSupport.AUDIENCE,
                        Instant.now().minusSeconds(120))),
                Arguments.of("foreign issuer", TestSupport.token(subject, "https://evil.test/realms/x",
                        TestSupport.AUDIENCE, soon)),
                Arguments.of("foreign audience", TestSupport.token(subject, TestSupport.ISSUER, "account", soon)),
                Arguments.of("HS256", TestSupport.hs256Token(subject)),
                Arguments.of("malformed", "not-a-jwt"));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("invalidTokens")
    @DisplayName("SRS-NFR-SEC-01: tokens with a wrong signature algorithm, issuer, audience or expiry are rejected")
    void rejectsInvalidTokens(String reason, String token) {
        request(HttpMethod.GET, "/api/v1/investments", token).exchange().expectStatus().isUnauthorized();

        assertThat(TestSupport.BACKEND.getAllServeEvents()).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"/internal/v1/reservations", "/internal/v1/assessments",
            "/internal/v1/instruments/" + ID + "/holders", "/internal//v1/reservations", "/INTERNAL/v1/assessments"})
    @DisplayName("SRS-FUN-20: internal endpoints are not routed and answer 404 even with a valid token")
    void hidesInternalEndpoints(String path) {
        client.get().uri(path).headers(h -> h.setBearerAuth(TestSupport.token(UUID.randomUUID().toString())))
                .exchange()
                .expectStatus().isNotFound()
                .expectHeader().contentType(PROBLEM_JSON)
                .expectBody().jsonPath("$.status").isEqualTo(404);

        assertThat(TestSupport.BACKEND.getAllServeEvents()).isEmpty();
    }

    @Test
    @DisplayName("SRS-FUN-20: an unknown public path answers 404 in Problem Details format")
    void unknownPathIsNotFound() {
        client.get().uri("/api/v1/unknown")
                .headers(h -> h.setBearerAuth(TestSupport.token(UUID.randomUUID().toString())))
                .exchange()
                .expectStatus().isNotFound()
                .expectHeader().contentType(PROBLEM_JSON);
    }

    @Test
    @DisplayName("SRS-FUN-05: the payment webhook passes without a user token, HMAC is checked by Ledger")
    void passesWebhookWithoutToken() {
        client.post().uri("/api/v1/webhooks/payments")
                .header("X-Signature", "a".repeat(64)).header("X-Timestamp", "1")
                .contentType(MediaType.APPLICATION_JSON).bodyValue("{}")
                .exchange().expectStatus().isOk();

        TestSupport.BACKEND.verify(1, postRequestedFor(urlPathEqualTo("/api/v1/webhooks/payments"))
                .withHeader("X-Signature", equalTo("a".repeat(64))));
    }

    @Test
    @DisplayName("SRS-NFR-SEC-05: a body over 16 KiB is rejected with 413 Problem Details")
    void rejectsLargeBodies() {
        String body = "{\"comment\": \"" + "x".repeat(16 * 1024) + "\"}";

        client.put().uri("/api/v1/campaigns/" + ID + "/stages/" + ID + "/decision")
                .headers(h -> h.setBearerAuth(TestSupport.token(UUID.randomUUID().toString())))
                .contentType(MediaType.APPLICATION_JSON).bodyValue(body)
                .exchange()
                .expectStatus().isEqualTo(HttpStatus.CONTENT_TOO_LARGE)
                .expectHeader().contentType(PROBLEM_JSON)
                .expectHeader().doesNotExist("errorMessage")
                .expectBody().jsonPath("$.status").isEqualTo(413);

        assertThat(TestSupport.BACKEND.getAllServeEvents()).isEmpty();
    }

    private List<Integer> statuses(int requests, int concurrency, HttpMethod method, String path, String token) {
        return Flux.range(0, requests)
                .flatMap(i -> Mono.fromCallable(() ->
                                request(method, path, token).exchange().returnResult(String.class).getStatus().value())
                        .subscribeOn(Schedulers.boundedElastic()), concurrency)
                .collectList().block();
    }

    @Test
    @DisplayName("SRS-NFR-SEC-04: more than 20 orders per second from one user are answered 429 with Retry-After")
    void limitsOrderRate() {
        String token = TestSupport.token(UUID.randomUUID().toString());

        List<Integer> statuses = statuses(40, 40, HttpMethod.POST, "/api/v1/instruments/" + ID + "/orders", token);

        assertThat(statuses).contains(200, 429);
        assertThat(statuses.stream().filter(s -> s == 200).count()).isLessThanOrEqualTo(30);
        EntityExchangeResult<byte[]> rejected = request(HttpMethod.POST, "/api/v1/instruments/" + ID + "/orders",
                token).exchange().expectBody().returnResult();
        if (rejected.getStatus().value() == 429) {
            assertThat(rejected.getResponseHeaders().getFirst("Retry-After")).isEqualTo("1");
            assertThat(rejected.getResponseHeaders().getContentType()).hasToString(PROBLEM_JSON);
        }
    }

    @Test
    @DisplayName("SRS-NFR-SEC-04: the 100 req/s token bucket of one user does not affect another user")
    void limitsUserRateWithTokenBucket() {
        String heavy = TestSupport.token(UUID.randomUUID().toString());
        String quiet = TestSupport.token(UUID.randomUUID().toString());

        List<Integer> statuses = statuses(600, 64, HttpMethod.GET, "/api/v1/investments", heavy);

        assertThat(statuses).contains(429);
        assertThat(statuses.stream().filter(s -> s == 200).count()).isGreaterThanOrEqualTo(200);
        request(HttpMethod.GET, "/api/v1/investments", quiet).exchange().expectStatus().isOk();
    }

    @Test
    @DisplayName("SRS-NFR-SEC-04: unauthenticated webhook traffic is limited to 10 req/s per IP")
    void limitsUnauthenticatedRateByIp() {
        long started = System.nanoTime();
        List<Integer> statuses = statuses(100, 25, HttpMethod.POST, "/api/v1/webhooks/payments", null);
        long seconds = Duration.ofNanos(System.nanoTime() - started).toSeconds() + 2;

        assertThat(statuses).contains(200, 429);
        assertThat(statuses.stream().filter(s -> s == 200).count()).isLessThanOrEqualTo(10 + 10 * seconds);
    }

    @Test
    @DisplayName("SRS-FUN-20: CORS preflight is allowed only for the Web UI origin")
    void allowsCorsOnlyForWebUi() {
        client.options().uri("/api/v1/investments")
                .header("Origin", TestSupport.WEB_UI)
                .header("Access-Control-Request-Method", "POST")
                .header("Access-Control-Request-Headers", "Authorization, Idempotency-Key")
                .exchange()
                .expectStatus().isOk()
                .expectHeader().valueEquals("Access-Control-Allow-Origin", TestSupport.WEB_UI)
                .expectHeader().doesNotExist("Access-Control-Allow-Credentials");

        client.options().uri("/api/v1/investments")
                .header("Origin", "https://evil.example")
                .header("Access-Control-Request-Method", "POST")
                .exchange()
                .expectStatus().isForbidden();
    }

    @Test
    @DisplayName("SRS-FUN-20: the WebSocket handshake is accepted only from the Web UI origin")
    void allowsWebSocketOnlyForWebUi() {
        assertThat(openWebSocket(TestSupport.WEB_UI)).succeedsWithin(Duration.ofSeconds(10));
        assertThat(openWebSocket("https://evil.example")).failsWithin(Duration.ofSeconds(10))
                .withThrowableOfType(ExecutionException.class)
                .havingCause()
                .isInstanceOfSatisfying(WebSocketHandshakeException.class,
                        e -> assertThat(e.getResponse().statusCode()).isEqualTo(403));
    }

    private CompletableFuture<WebSocket> openWebSocket(String origin) {
        return HttpClient.newHttpClient().newWebSocketBuilder()
                .header("Origin", origin)
                .subprotocols("bearer", TestSupport.token(UUID.randomUUID().toString()))
                .buildAsync(URI.create("ws://localhost:" + port + "/ws/v1/instruments/" + ID + "/executions"),
                        new WebSocket.Listener() {
                        });
    }

    @Test
    @DisplayName("SRS-NFR-OBS-01: the trace of a valid incoming traceparent continues and is the traceId of errors")
    void continuesIncomingTrace() {
        String traceId = "4bf92f3577b34da6a3ce929d0e0e4736";
        String traceparent = "00-" + traceId + "-00f067aa0ba902b7-01";

        client.get().uri("/api/v1/investments").header("traceparent", traceparent)
                .headers(h -> h.setBearerAuth(TestSupport.token(UUID.randomUUID().toString())))
                .exchange().expectStatus().isOk();
        client.get().uri("/api/v1/investments").header("traceparent", traceparent).exchange()
                .expectStatus().isUnauthorized()
                .expectBody().jsonPath("$.traceId").isEqualTo(traceId);

        TestSupport.BACKEND.verify(getRequestedFor(urlPathEqualTo("/api/v1/investments"))
                .withHeader("traceparent", matching("00-" + traceId + "-(?!00f067aa0ba902b7)[0-9a-f]{16}-01")));
    }

    @Test
    @DisplayName("SRS-FUN-20: a malformed traceparent is replaced by a new one")
    void replacesMalformedTraceparent() {
        client.get().uri("/api/v1/investments").header("traceparent", "00-" + "0".repeat(32) + "-00f067aa0ba902b7-01")
                .headers(h -> h.setBearerAuth(TestSupport.token(UUID.randomUUID().toString())))
                .exchange().expectStatus().isOk();

        TestSupport.BACKEND.verify(getRequestedFor(urlPathEqualTo("/api/v1/investments"))
                .withHeader("traceparent", matching("00-(?!0{32})[0-9a-f]{32}-[0-9a-f]{16}-[0-9a-f]{2}")));
    }

    @Test
    @DisplayName("SRS-FUN-20: responses carry nosniff and no-referrer security headers")
    void addsSecurityHeaders() {
        client.get().uri("/api/v1/investments")
                .headers(h -> h.setBearerAuth(TestSupport.token(UUID.randomUUID().toString())))
                .exchange()
                .expectHeader().valueEquals("X-Content-Type-Options", "nosniff")
                .expectHeader().valueEquals("Referrer-Policy", "no-referrer");
    }
}
