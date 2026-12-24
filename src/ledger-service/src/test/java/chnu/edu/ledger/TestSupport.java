package chnu.edu.ledger;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.core.WireMockConfiguration;
import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.kafka.KafkaContainer;

final class TestSupport {

    static final String ISSUER = "https://keycloak.test/realms/crowdinvest";
    static final String AUDIENCE = "ledger-service";
    static final String APP_USER = "ledger_app";
    static final String APP_PASSWORD = "test-app-only";

    static final KafkaContainer KAFKA = new KafkaContainer("apache/kafka:4.4.0");
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16.16-alpine")
            .withDatabaseName("ledger").withUsername("ledger").withPassword("test-owner-only");
    static final KeyPair KEYS = rsaKeys();
    static final String WEBHOOK_SECRET = "test-webhook-secret";
    static final String PSP_API_KEY = "test-psp-key";
    static final Duration PAYMENT_DEADLINE = Duration.ofSeconds(8);
    static final WireMockServer PSP = new WireMockServer(WireMockConfiguration.options().dynamicPort());

    static {
        KAFKA.start();
        POSTGRES.start();
        PSP.start();
    }

    private TestSupport() {
    }

    static void register(DynamicPropertyRegistry registry) throws IOException {
        registry.add("spring.kafka.bootstrap-servers", KAFKA::getBootstrapServers);
        registry.add("spring.datasource.url", () -> POSTGRES.getJdbcUrl() + "&socketTimeout=5");
        registry.add("spring.datasource.hikari.connection-timeout", () -> "2000");
        registry.add("spring.datasource.hikari.validation-timeout", () -> "1000");
        registry.add("spring.datasource.username", () -> APP_USER);
        registry.add("spring.datasource.password", () -> APP_PASSWORD);
        registry.add("spring.flyway.user", POSTGRES::getUsername);
        registry.add("spring.flyway.password", POSTGRES::getPassword);
        registry.add("spring.flyway.placeholders.app_user", () -> APP_USER);
        registry.add("spring.flyway.placeholders.app_password", () -> APP_PASSWORD);
        Path pem = Files.createTempFile("jwt-public", ".pem");
        Files.writeString(pem, "-----BEGIN PUBLIC KEY-----\n"
                + Base64.getMimeEncoder(64, "\n".getBytes()).encodeToString(KEYS.getPublic().getEncoded())
                + "\n-----END PUBLIC KEY-----\n");
        registry.add("ledger.security.public-key-location", () -> pem.toUri().toString());
        registry.add("ledger.security.issuer", () -> ISSUER);
        registry.add("ledger.security.audience", () -> AUDIENCE);
        registry.add("ledger.outbox.poll-interval", () -> "50ms");
        registry.add("ledger.payment.base-url", PSP::baseUrl);
        registry.add("ledger.payment.api-key", () -> PSP_API_KEY);
        registry.add("ledger.payment.webhook-secret", () -> WEBHOOK_SECRET);
        registry.add("ledger.saga.payment-deadline", PAYMENT_DEADLINE::toString);
        registry.add("ledger.saga.poll-interval", () -> "100ms");
    }

    static String token(String role) {
        try {
            JWTClaimsSet claims = new JWTClaimsSet.Builder()
                    .subject(UUID.randomUUID().toString()).issuer(ISSUER).audience(AUDIENCE)
                    .expirationTime(Date.from(Instant.now().plusSeconds(300)))
                    .claim("realm_access", Map.of("roles", List.of(role))).build();
            SignedJWT jwt = new SignedJWT(new JWSHeader(JWSAlgorithm.RS256), claims);
            jwt.sign(new RSASSASigner(KEYS.getPrivate()));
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
}
