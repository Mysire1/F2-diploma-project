package chnu.edu.distribution.adapter.out.ledger;

import io.micrometer.observation.ObservationRegistry;
import chnu.edu.distribution.application.DependencyUnavailableException;
import chnu.edu.distribution.application.port.HolderRegister;
import chnu.edu.distribution.domain.Holder;
import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import java.net.http.HttpClient;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

public class LedgerHoldersClient implements HolderRegister {

    static final Duration TIMEOUT = Duration.ofSeconds(2);

    private final RestClient http;
    private final ServiceTokenProvider tokens;
    private final CircuitBreaker circuitBreaker;

    public LedgerHoldersClient(String baseUrl, ServiceTokenProvider tokens, CircuitBreaker circuitBreaker,
                               ObservationRegistry observations) {
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(
                HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).connectTimeout(TIMEOUT).build());
        factory.setReadTimeout(TIMEOUT);
        this.http = RestClient.builder().observationRegistry(observations).baseUrl(baseUrl).requestFactory(factory).build();
        this.tokens = tokens;
        this.circuitBreaker = circuitBreaker;
    }

    record HolderDto(UUID holderId, long shares) {
    }

    record RegisterDto(UUID instrumentId, Instant asOf, List<HolderDto> holders) {
    }

    @Override
    public List<Holder> holders(UUID instrumentId, Instant asOf) {
        RegisterDto register;
        try {
            register = circuitBreaker.executeSupplier(() -> http.get()
                    .uri(uri -> uri.path("/internal/v1/instruments/{id}/holders").queryParam("asOf", asOf.toString())
                            .build(instrumentId))
                    .headers(h -> h.setBearerAuth(tokens.token()))
                    .retrieve()
                    .body(RegisterDto.class));
        } catch (CallNotPermittedException | RestClientException | IllegalStateException e) {
            throw new DependencyUnavailableException("Ledger holder register is unavailable", e);
        }
        if (register == null || register.holders() == null) {
            return List.of();
        }
        return register.holders().stream().map(h -> new Holder(h.holderId(), h.shares())).toList();
    }
}
