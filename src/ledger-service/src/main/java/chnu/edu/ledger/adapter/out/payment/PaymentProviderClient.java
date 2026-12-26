package chnu.edu.ledger.adapter.out.payment;

import io.micrometer.observation.ObservationRegistry;
import chnu.edu.ledger.application.PaymentUnavailableException;
import chnu.edu.ledger.application.port.PaymentGateway;
import chnu.edu.ledger.domain.saga.PaymentStatus;
import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.UUID;
import java.util.function.Supplier;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

public class PaymentProviderClient implements PaymentGateway {

    static final Duration TIMEOUT = Duration.ofSeconds(2);

    private final RestClient http;
    private final CircuitBreaker circuitBreaker;

    public PaymentProviderClient(String baseUrl, String apiKey, CircuitBreaker circuitBreaker,
                                 ObservationRegistry observations) {
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(
                HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).connectTimeout(TIMEOUT).build());
        factory.setReadTimeout(TIMEOUT);
        this.http = RestClient.builder().observationRegistry(observations).baseUrl(baseUrl).requestFactory(factory)
                .defaultHeader("X-Api-Key", apiKey).build();
        this.circuitBreaker = circuitBreaker;
    }

    record CreatePaymentRequest(UUID orderRef, long amountMinor) {
    }

    record PaymentResponse(String paymentId, UUID orderRef, long amountMinor, String status, String paymentUrl) {
    }

    @Override
    public Accepted create(UUID investmentId, long amountMinor) {
        PaymentResponse response = call(() -> http.post()
                .uri("/payments")
                .contentType(MediaType.APPLICATION_JSON)
                .header("Idempotency-Key", investmentId.toString())
                .body(new CreatePaymentRequest(investmentId, amountMinor))
                .retrieve()
                .body(PaymentResponse.class));
        if (response == null || response.paymentUrl() == null) {
            throw new PaymentUnavailableException("Payment provider returned no payment URL", null);
        }
        return new Accepted(response.paymentId(), response.paymentUrl());
    }

    @Override
    public PaymentStatus status(UUID investmentId) {
        PaymentResponse response = call(() -> {
            try {
                return http.get().uri("/payments/{orderRef}", investmentId).retrieve().body(PaymentResponse.class);
            } catch (HttpClientErrorException.NotFound e) {
                return null;
            }
        });
        if (response == null) {
            return PaymentStatus.FAILED;
        }
        return switch (response.status()) {
            case "SUCCEEDED" -> PaymentStatus.SUCCEEDED;
            case "PENDING" -> PaymentStatus.PENDING;
            default -> PaymentStatus.FAILED;
        };
    }

    @Override
    public void cancel(UUID investmentId) {
        post("/payments/{orderRef}/cancel", investmentId);
    }

    @Override
    public void refund(UUID investmentId, long amountMinor) {
        post("/payments/{orderRef}/refund", investmentId);
    }

    private void post(String path, UUID investmentId) {
        call(() -> {
            try {
                http.post().uri(path, investmentId).retrieve().toBodilessEntity();
            } catch (HttpClientErrorException e) {
                if (!e.getStatusCode().isSameCodeAs(HttpStatus.NOT_FOUND)
                        && !e.getStatusCode().isSameCodeAs(HttpStatus.CONFLICT)) {
                    throw e;
                }
            }
            return null;
        });
    }

    private <T> T call(Supplier<T> request) {
        try {
            return circuitBreaker.executeSupplier(request);
        } catch (CallNotPermittedException e) {
            throw new PaymentUnavailableException("Payment provider circuit breaker is open", e);
        } catch (RestClientException e) {
            throw new PaymentUnavailableException("Payment provider call failed", e);
        }
    }
}
