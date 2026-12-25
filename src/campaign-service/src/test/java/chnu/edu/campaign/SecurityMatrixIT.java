package chnu.edu.campaign;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.resttestclient.TestRestTemplate;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureTestRestTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

@AutoConfigureTestRestTemplate
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class SecurityMatrixIT {

    @Autowired
    private TestRestTemplate rest;

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) throws IOException {
        TestSupport.register(registry);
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
                new Endpoint("API-REQ-15", HttpMethod.POST, "/api/v1/campaigns", Map.of(),
                        "{\"title\": \"x\", \"contractType\": \"FORWARD\", \"targetAmountMinor\": 100000, \"sharePriceMinor\": 1000, \"fundingDeadline\": \"2027-06-01T00:00:00Z\", \"terms\": {}, \"issuer\": {\"legalName\": \"x\", \"regionCode\": \"UA-01\", \"industryCode\": \"01\", \"foundedOn\": \"2020-01-01\"}, \"stages\": [{\"title\": \"s\", \"trancheBp\": 10000, \"verifierId\": \"0195f0a0-0000-7000-8000-00000000000a\"}]}",
                        Set.of("issuer")),
                new Endpoint("API-REQ-16", HttpMethod.GET, "/api/v1/campaigns", Map.of(),
                        null, Set.of("investor", "issuer", "verifier", "admin")),
                new Endpoint("API-REQ-17", HttpMethod.GET, "/api/v1/campaigns/0195f0a0-0000-7000-8000-00000000000a", Map.of(),
                        null, Set.of("investor", "issuer", "verifier", "admin")),
                new Endpoint("API-REQ-18", HttpMethod.POST, "/api/v1/campaigns/0195f0a0-0000-7000-8000-00000000000a/transitions", Map.of(),
                        "{\"targetStatus\": \"FUNDRAISING\"}", Set.of("admin")),
                new Endpoint("API-REQ-19", HttpMethod.PUT, "/api/v1/campaigns/0195f0a0-0000-7000-8000-00000000000a/stages/0195f0a0-0000-7000-8000-00000000000a/submission", Map.of(),
                        null, Set.of("issuer")),
                new Endpoint("API-REQ-01", HttpMethod.POST, "/api/v1/campaigns/0195f0a0-0000-7000-8000-00000000000a/investments", Map.of("Idempotency-Key", "matrix-key-0000000001"),
                        "{\"amountMinor\": 100000}", Set.of("investor")),
                new Endpoint("API-REQ-02", HttpMethod.GET, "/api/v1/investments", Map.of(),
                        null, Set.of("investor")),
                new Endpoint("API-REQ-03", HttpMethod.GET, "/api/v1/investments/0195f0a0-0000-7000-8000-00000000000a", Map.of(),
                        null, Set.of("investor", "admin")),
                new Endpoint("API-REQ-04", HttpMethod.PUT, "/api/v1/campaigns/0195f0a0-0000-7000-8000-00000000000a/stages/0195f0a0-0000-7000-8000-00000000000a/decision", Map.of(),
                        "{\"decision\": \"APPROVED\"}", Set.of("verifier")));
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
        ResponseEntity<String> response = send(endpoint, TestSupport.token(role));

        assertThat(response.getStatusCode().value()).isEqualTo(403);
        assertThat(response.getHeaders().getContentType()).hasToString("application/problem+json");
    }
}
