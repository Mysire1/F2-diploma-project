package chnu.edu.gateway;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.core.WireMockConfiguration;
import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.JWSSigner;
import com.nimbusds.jose.crypto.MACSigner;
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
import org.springframework.test.context.DynamicPropertyRegistry;
import org.testcontainers.containers.GenericContainer;

final class TestSupport {

    static final String ISSUER = "https://keycloak.test/realms/crowdinvest";
    static final String AUDIENCE = "api-gateway";
    static final String WEB_UI = "https://app.crowdinvest.local";
    static final List<String> SERVICES = List.of("CAMPAIGN_SERVICE_URL", "MATCHING_ENGINE_URL", "SCORING_SERVICE_URL",
            "PORTFOLIO_SERVICE_URL", "DISTRIBUTION_SERVICE_URL", "LEDGER_SERVICE_URL");

    static final GenericContainer<?> REDIS = new GenericContainer<>("redis:7.4.12-alpine").withExposedPorts(6379);
    static final WireMockServer BACKEND = new WireMockServer(WireMockConfiguration.options().dynamicPort());
    static final KeyPair KEYS = rsaKeys();

    static {
        REDIS.start();
        BACKEND.start();
    }

    private TestSupport() {
    }

    static void registerBackends(DynamicPropertyRegistry registry) {
        registry.add("spring.data.redis.host", REDIS::getHost);
        registry.add("spring.data.redis.port", () -> REDIS.getMappedPort(6379));
        for (String service : SERVICES) {
            registry.add(service, BACKEND::baseUrl);
        }
        registry.add("MATCHING_ENGINE_WS_URL", () -> BACKEND.baseUrl().replace("http", "ws"));
        registry.add("gateway.allowed-origins", () -> WEB_UI);
    }

    static void registerLocalKey(DynamicPropertyRegistry registry) throws IOException {
        String pem = publicKeyPem().toUri().toString();
        registry.add("gateway.security.public-key-location", () -> pem);
        registry.add("gateway.security.issuer", () -> ISSUER);
        registry.add("gateway.security.audience", () -> AUDIENCE);
    }

    static String token(String subject) {
        return sign(new JWSHeader(JWSAlgorithm.RS256), new RSASSASigner(KEYS.getPrivate()),
                claims(subject, ISSUER, AUDIENCE, Instant.now().plusSeconds(300)));
    }

    static String token(String subject, String issuer, String audience, Instant expiresAt) {
        return sign(new JWSHeader(JWSAlgorithm.RS256), new RSASSASigner(KEYS.getPrivate()),
                claims(subject, issuer, audience, expiresAt));
    }

    static String hs256Token(String subject) {
        try {
            return sign(new JWSHeader(JWSAlgorithm.HS256), new MACSigner("0123456789abcdef0123456789abcdef"),
                    claims(subject, ISSUER, AUDIENCE, Instant.now().plusSeconds(300)));
        } catch (JOSEException e) {
            throw new IllegalStateException(e);
        }
    }

    private static JWTClaimsSet claims(String subject, String issuer, String audience, Instant expiresAt) {
        return new JWTClaimsSet.Builder()
                .subject(subject).issuer(issuer).audience(audience)
                .issueTime(Date.from(expiresAt.minusSeconds(300)))
                .expirationTime(Date.from(expiresAt))
                .claim("realm_access", Map.of("roles", List.of("investor"))).build();
    }

    private static String sign(JWSHeader header, JWSSigner signer, JWTClaimsSet claims) {
        try {
            SignedJWT jwt = new SignedJWT(header, claims);
            jwt.sign(signer);
            return jwt.serialize();
        } catch (JOSEException e) {
            throw new IllegalStateException(e);
        }
    }

    private static Path publicKeyPem() throws IOException {
        Path pem = Files.createTempFile("jwt-public", ".pem");
        Files.writeString(pem, "-----BEGIN PUBLIC KEY-----\n"
                + Base64.getMimeEncoder(64, "\n".getBytes()).encodeToString(KEYS.getPublic().getEncoded())
                + "\n-----END PUBLIC KEY-----\n");
        return pem;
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
