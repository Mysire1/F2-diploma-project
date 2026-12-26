package chnu.edu.ledger;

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
                new Endpoint("API-INT-01", HttpMethod.POST, "/internal/v1/reservations", Map.of(),
                        "{\"orderId\": \"0195f0a0-0000-7000-8000-00000000000a\", \"ownerId\": \"0195f0a0-0000-7000-8000-00000000000a\", \"instrumentId\": \"0195f0a0-0000-7000-8000-00000000000a\", \"side\": \"BUY\", \"amount\": 1000}", Set.of("service")),
                new Endpoint("API-INT-02", HttpMethod.DELETE, "/internal/v1/reservations/0195f0a0-0000-7000-8000-00000000000a", Map.of(),
                        null, Set.of("service")),
                new Endpoint("API-INT-04", HttpMethod.GET, "/internal/v1/instruments/0195f0a0-0000-7000-8000-00000000000a/holders?asOf=2027-01-01T00:00:00Z", Map.of(),
                        null, Set.of("service")));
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
