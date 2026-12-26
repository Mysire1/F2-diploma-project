package chnu.edu.system;

import tools.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.Signature;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.testcontainers.DockerClientFactory;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.kafka.KafkaContainer;

final class Platform {

    static final String ISSUER = "https://keycloak.test/realms/crowdinvest";
    static final String PSP_API_KEY = "system-test-psp-key";
    static final String WEBHOOK_SECRET = "system-test-webhook-secret";
    static final String PAYMENT_DEADLINE = "10s";

    static final Platform INSTANCE = new Platform();

    final KafkaContainer kafka = new KafkaContainer("apache/kafka:4.4.0");
    final GenericContainer<?> redis = new GenericContainer<>("redis:7.4.12-alpine").withExposedPorts(6379);
    final PostgreSQLContainer ledgerDb = database("ledger");
    final PostgreSQLContainer campaignDb = database("campaign");
    final PostgreSQLContainer matchingDb = database("matching");
    final ServiceProcess psp;
    final ServiceProcess ledger;
    final ServiceProcess campaign;
    final ServiceProcess matching;
    private final HttpServer tokenServer;
    private final KeyPair keys = rsaKeys();
    private final ObjectMapper json = new ObjectMapper();

    private Platform() {
        kafka.start();
        redis.start();
        ledgerDb.start();
        campaignDb.start();
        matchingDb.start();
        Path publicKey = writePublicKey();
        tokenServer = tokenServer();
        List<Integer> ports = freePorts(4);
        int pspPort = ports.get(0);
        int ledgerPort = ports.get(1);
        int campaignPort = ports.get(2);
        int matchingPort = ports.get(3);
        psp = new ServiceProcess("psp-stub", pspPort, List.of(
                "--psp.public-url=http://localhost:" + pspPort,
                "--psp.api-key=" + PSP_API_KEY,
                "--psp.webhook.url=http://localhost:" + ledgerPort + "/api/v1/webhooks/payments",
                "--psp.webhook.secret=" + WEBHOOK_SECRET,
                "--psp.webhook.initial-delay=500ms",
                "--psp.webhook.max-delay=2s",
                "--psp.webhook.max-attempts=200"));
        ledger = new ServiceProcess("ledger-service", ledgerPort, List.of(
                "--spring.datasource.url=" + ledgerDb.getJdbcUrl() + "&socketTimeout=5",
                "--spring.datasource.hikari.connection-timeout=2000",
                "--spring.datasource.hikari.validation-timeout=1000",
                "--spring.flyway.user=" + ledgerDb.getUsername(),
                "--spring.flyway.password=" + ledgerDb.getPassword(),
                "--spring.kafka.bootstrap-servers=" + kafka.getBootstrapServers(),
                "--ledger.security.issuer=" + ISSUER,
                "--ledger.security.public-key-location=" + publicKey.toUri(),
                "--ledger.payment.base-url=" + psp.url(),
                "--ledger.payment.api-key=" + PSP_API_KEY,
                "--ledger.payment.webhook-secret=" + WEBHOOK_SECRET,
                "--ledger.saga.payment-deadline=" + PAYMENT_DEADLINE,
                "--ledger.saga.poll-interval=200ms",
                "--ledger.outbox.poll-interval=100ms"));
        campaign = new ServiceProcess("campaign-service", campaignPort, List.of(
                "--spring.datasource.url=" + campaignDb.getJdbcUrl() + "&socketTimeout=5",
                "--spring.datasource.hikari.connection-timeout=2000",
                "--spring.datasource.hikari.validation-timeout=1000",
                "--spring.flyway.user=" + campaignDb.getUsername(),
                "--spring.flyway.password=" + campaignDb.getPassword(),
                "--spring.kafka.bootstrap-servers=" + kafka.getBootstrapServers(),
                "--spring.data.redis.host=" + redis.getHost(),
                "--spring.data.redis.port=" + redis.getMappedPort(6379),
                "--campaign.security.issuer=" + ISSUER,
                "--campaign.security.public-key-location=" + publicKey.toUri(),
                "--campaign.outbox.poll-interval=100ms"));
        matching = new ServiceProcess("matching-engine", matchingPort, List.of(
                "--spring.datasource.url=" + matchingDb.getJdbcUrl(),
                "--spring.datasource.username=" + matchingDb.getUsername(),
                "--spring.datasource.password=" + matchingDb.getPassword(),
                "--spring.kafka.bootstrap-servers=" + kafka.getBootstrapServers(),
                "--spring.security.oauth2.client.provider.keycloak.token-uri=http://localhost:"
                        + tokenServer.getAddress().getPort() + "/token",
                "--matching.security.issuer=" + ISSUER,
                "--matching.security.public-key-location=" + publicKey.toUri(),
                "--matching.ledger.base-url=" + ledger.url()));
        psp.start();
        ledger.start();
        campaign.start();
        matching.start();
        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            matching.kill();
            campaign.kill();
            ledger.kill();
            psp.kill();
            tokenServer.stop(0);
        }));
    }

    private HttpServer tokenServer() {
        try {
            HttpServer server = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
            server.createContext("/token", exchange -> {
                exchange.getRequestBody().readAllBytes();
                byte[] body = json.writeValueAsBytes(Map.of("access_token",
                        token(UUID.nameUUIDFromBytes("matching-engine".getBytes(StandardCharsets.UTF_8)), "service",
                                "ledger-service"), "token_type", "Bearer", "expires_in", 300));
                exchange.getResponseHeaders().set("Content-Type", "application/json");
                exchange.sendResponseHeaders(200, body.length);
                exchange.getResponseBody().write(body);
                exchange.close();
            });
            server.start();
            return server;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    String token(UUID subject, String role, String audience) {
        Map<String, Object> header = Map.of("alg", "RS256", "typ", "JWT");
        long now = Instant.now().getEpochSecond();
        Map<String, Object> claims = Map.of("sub", subject.toString(), "iss", ISSUER, "aud", audience,
                "iat", now, "exp", now + 300, "realm_access", Map.of("roles", List.of(role)));
        try {
            String signingInput = base64(json.writeValueAsBytes(header)) + "." + base64(json.writeValueAsBytes(claims));
            Signature signature = Signature.getInstance("SHA256withRSA");
            signature.initSign(keys.getPrivate());
            signature.update(signingInput.getBytes(StandardCharsets.US_ASCII));
            return signingInput + "." + base64(signature.sign());
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    void pause(GenericContainer<?> container) {
        DockerClientFactory.instance().client().pauseContainerCmd(container.getContainerId()).exec();
    }

    void unpause(GenericContainer<?> container) {
        DockerClientFactory.instance().client().unpauseContainerCmd(container.getContainerId()).exec();
    }

    private static PostgreSQLContainer database(String name) {
        return new PostgreSQLContainer("postgres:16.16-alpine")
                .withDatabaseName(name).withUsername(name).withPassword("system-test-owner-only");
    }

    private Path writePublicKey() {
        try {
            Path pem = Files.createTempFile("system-jwt-public", ".pem");
            Files.writeString(pem, "-----BEGIN PUBLIC KEY-----\n"
                    + Base64.getMimeEncoder(64, "\n".getBytes(StandardCharsets.US_ASCII))
                    .encodeToString(keys.getPublic().getEncoded())
                    + "\n-----END PUBLIC KEY-----\n");
            return pem;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static String base64(byte[] bytes) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    private static List<Integer> freePorts(int count) {
        List<ServerSocket> sockets = new ArrayList<>();
        try {
            for (int i = 0; i < count; i++) {
                sockets.add(new ServerSocket(0));
            }
            List<Integer> ports = sockets.stream().map(ServerSocket::getLocalPort).toList();
            for (ServerSocket socket : sockets) {
                socket.close();
            }
            return ports;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static KeyPair rsaKeys() {
        try {
            KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
            generator.initialize(2048);
            return generator.generateKeyPair();
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }
}
