package chnu.edu.distribution.adapter.out.psp;

import io.micrometer.observation.ObservationRegistry;
import chnu.edu.distribution.application.DependencyUnavailableException;
import chnu.edu.distribution.application.port.PayoutGateway;
import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.UUID;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

public class PspPayoutClient implements PayoutGateway {

    static final Duration TIMEOUT = Duration.ofSeconds(2);

    private final RestClient http;
    private final CircuitBreaker circuitBreaker;

    public PspPayoutClient(String baseUrl, String apiKey, CircuitBreaker circuitBreaker,
                           ObservationRegistry observations) {
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(
                HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).connectTimeout(TIMEOUT).build());
        factory.setReadTimeout(TIMEOUT);
        this.http = RestClient.builder().observationRegistry(observations).baseUrl(baseUrl).requestFactory(factory)
                .defaultHeader("X-Api-Key", apiKey).build();
        this.circuitBreaker = circuitBreaker;
    }

    record PayoutRequest(String payoutRef, UUID beneficiaryId, long amountMinor) {
    }

    @Override
    public void pay(String payoutRef, UUID beneficiaryId, long amountMinor) {
        try {
            circuitBreaker.executeRunnable(() -> http.post()
                    .uri("/payouts")
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(new PayoutRequest(payoutRef, beneficiaryId, amountMinor))
                    .retrieve()
                    .toBodilessEntity());
        } catch (CallNotPermittedException | RestClientException e) {
            throw new DependencyUnavailableException("Payout " + payoutRef + " failed", e);
        }
    }
}
