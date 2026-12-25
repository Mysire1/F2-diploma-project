package chnu.edu.distribution;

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
    static final String AUDIENCE = "distribution-service";

    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16.16-alpine")
            .withDatabaseName("distribution").withUsername("distribution").withPassword("test-owner-only");
    static final KeyPair KEYS = rsaKeys();

    static final KafkaContainer KAFKA = new KafkaContainer("apache/kafka:4.4.0");
    static final WireMockServer STUBS = new WireMockServer(WireMockConfiguration.options().dynamicPort());

    static {
        KAFKA.start();
        POSTGRES.start();
        STUBS.start();
    }

    private TestSupport() {
    }

    static void register(DynamicPropertyRegistry registry) throws IOException {
        registry.add("spring.kafka.bootstrap-servers", KAFKA::getBootstrapServers);
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
        String pem = publicKeyPem().toUri().toString();
        registry.add("distribution.security.public-key-location", () -> pem);
        registry.add("distribution.security.issuer", () -> ISSUER);
        registry.add("distribution.security.audience", () -> AUDIENCE);
        registry.add("distribution.ledger.base-url", STUBS::baseUrl);
        registry.add("distribution.psp.base-url", STUBS::baseUrl);
        registry.add("distribution.psp.api-key", () -> "test-psp-key");
        registry.add("distribution.poll-interval", () -> "200ms");
        registry.add("spring.security.oauth2.client.provider.keycloak.token-uri", () -> STUBS.baseUrl() + "/token");
    }

    static Path publicKeyPem() throws IOException {
        Path pem = Files.createTempFile("jwt-public", ".pem");
        Files.writeString(pem, "-----BEGIN PUBLIC KEY-----\n"
                + Base64.getMimeEncoder(64, "\n".getBytes()).encodeToString(KEYS.getPublic().getEncoded())
                + "\n-----END PUBLIC KEY-----\n");
        return pem;
    }

    static String token(String role) {
        return token(role, UUID.randomUUID(), AUDIENCE);
    }

    static String token(String role, UUID subject, String audience) {
        try {
            JWTClaimsSet claims = new JWTClaimsSet.Builder()
                    .subject(subject.toString()).issuer(ISSUER).audience(audience)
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
